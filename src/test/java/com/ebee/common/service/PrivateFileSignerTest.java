package com.ebee.common.service;

import com.ebee.common.config.MinioConfig;
import com.ebee.common.config.MinioProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PrivateFileSignerTest {

    @Test
    void theLinkIsSignedForTheAddressClientsUseNotTheInternalOne() {
        MinioProperties minio = new MinioProperties("key", "secret", "eu-north-1", "ebee-store",
                "http://minio:9000", "https://storage.ebee.lk");
        PrivateFileSigner signer = new PrivateFileSigner(new MinioConfig(minio).s3Presigner(), minio);

        String link = signer.linkFor("https://storage.ebee.lk/ebee-store/expenses/a.webp", "expenses/");

        assertThat(link).startsWith("https://storage.ebee.lk/ebee-store/expenses/a.webp?")
                .contains("X-Amz-SignedHeaders=host");
    }
}
