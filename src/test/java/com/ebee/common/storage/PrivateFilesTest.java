package com.ebee.common.storage;

import com.ebee.common.config.MinioConfig;
import com.ebee.common.config.MinioProperties;
import com.ebee.support.RealDatabaseTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutBucketPolicyRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Uploaded documents are private; the responses that carry them hand out links that expire. */
class PrivateFilesTest extends RealDatabaseTest {

    @Autowired private ObjectMapper json;
    @Autowired private MinioProperties minio;

    private String stored(String key) {
        return "https://storage.example/" + minio.getBucketName() + "/" + key;
    }

    /** Reads the response class from stored values and writes it the way a controller would. */
    private String sent(String type, String field, String url) throws Exception {
        Class<?> response = Class.forName("com.ebee." + type);
        Object value = json.readValue(json.writeValueAsString(java.util.Map.of(field, url)), response);
        JsonNode node = json.readTree(json.writeValueAsString(value));
        return node.get(field).asText();
    }

    @Test
    void onlyProductAndProfilePicturesArePublic() throws Exception {
        S3Client s3 = mock(S3Client.class);
        ReflectionTestUtils.invokeMethod(new MinioConfig(minio), "ensureBucketExists", s3);

        ArgumentCaptor<PutBucketPolicyRequest> request = ArgumentCaptor.forClass(PutBucketPolicyRequest.class);
        verify(s3).putBucketPolicy(request.capture());
        JsonNode resources = json.readTree(request.getValue().policy()).at("/Statement/0/Resource");

        assertThat(resources).extracting(JsonNode::asText).containsExactlyInAnyOrder(
                "arn:aws:s3:::" + minio.getBucketName() + "/products/*",
                "arn:aws:s3:::" + minio.getBucketName() + "/profiles/*",
                "arn:aws:s3:::" + minio.getBucketName() + "/banners/*");
    }

    @ParameterizedTest
    @CsvSource({
            "order.dto.PaymentResponse, proofFileUrl, payment-proofs/a.webp",
            "expense.dto.ExpenseResponse, receiptUrl, expenses/a.webp",
            "order.dto.OrderResponse, deliveryPhotoUrl, deliveries/a.webp",
            "order.dto.OrderResponse, deliverySignatureUrl, deliveries/b.webp",
            "delivery.dto.DeliveryResponse, deliveryPhotoUrl, deliveries/a.webp",
            "delivery.dto.DeliveryResponse, deliverySignatureUrl, deliveries/b.webp",
            "driver.dto.DriverDeliveryResponse, deliveryPhotoUrl, deliveries/a.webp",
            "driver.dto.DriverDeliveryResponse, deliverySignatureUrl, deliveries/b.webp",
            "agent.dto.AgentResponse, nicDocumentUrl, agents/nic/a.pdf",
            "agent.dto.AgentResponse, bankPassbookDocumentUrl, agents/passbook/a.pdf",
            "purchase.dto.AttachmentResponse, fileUrl, purchases/1/a.pdf"
    })
    void privateFilesAreSentAsLinksThatExpire(String type, String field, String key) throws Exception {
        String link = sent(type, field, stored(key));

        assertThat(link).contains("/" + minio.getBucketName() + "/" + key + "?")
                .contains("X-Amz-Signature=")
                // An hour. The signer counts whole seconds, so one can pass before it does.
                .containsPattern("X-Amz-Expires=(3600|359\\d)(&|$)");
        // A link that was copied back into the record is signed afresh, not stacked.
        assertThat(sent(type, field, link)).containsOnlyOnce("X-Amz-Signature=");
    }

    @Test
    void aFieldOnlySignsItsOwnKindOfFile() throws Exception {
        // Payment proof links come from the client, so one naming someone's NIC scan must not be signed.
        String smuggled = stored("agents/nic/a.pdf");

        assertThat(sent("order.dto.PaymentResponse", "proofFileUrl", smuggled)).isEqualTo(smuggled);
        String climbing = stored("payment-proofs/../agents/nic/a.pdf");
        assertThat(sent("order.dto.PaymentResponse", "proofFileUrl", climbing)).isEqualTo(climbing);
    }

    @Test
    void linksToOtherSitesAreLeftAlone() throws Exception {
        String elsewhere = "https://example.com/receipt.jpg";

        assertThat(sent("expense.dto.ExpenseResponse", "receiptUrl", elsewhere)).isEqualTo(elsewhere);
    }
}
