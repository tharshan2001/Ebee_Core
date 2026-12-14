package com.ebee.common.service;

import com.ebee.common.config.MinioProperties;
import com.ebee.common.port.PrivateLinkPort;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.time.Duration;

/** Turns the stored address of a private file into a link that works for {@link #LIFETIME}. */
@Component
public class PrivateFileSigner implements PrivateLinkPort {

    static final Duration LIFETIME = Duration.ofHours(1);

    private final S3Presigner presigner;
    private final String bucket;

    public PrivateFileSigner(S3Presigner presigner, MinioProperties minio) {
        this.presigner = presigner;
        this.bucket = minio.getBucketName();
    }

    /**
     * The host of the stored address is not compared, so files saved before a change of storage
     * address still open.
     */
    @Override
    public String linkFor(String storedUrl, String folder) {
        if (storedUrl == null || bucket == null || bucket.isBlank()) {
            return storedUrl;
        }
        String marker = "/" + bucket + "/";
        int at = storedUrl.indexOf(marker);
        if (at < 0) {
            return storedUrl;
        }
        String key = storedUrl.substring(at + marker.length()).split("[?#]", 2)[0];
        if (!key.startsWith(folder) || key.contains("..")) {
            return storedUrl;
        }
        return presigner.presignGetObject(request -> request
                        .signatureDuration(LIFETIME)
                        .getObjectRequest(object -> object.bucket(bucket).key(key)))
                .url().toString();
    }
}
