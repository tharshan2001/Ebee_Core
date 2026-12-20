package com.ebee.common.service;

import com.ebee.common.config.MinioProperties;
import com.ebee.common.port.StoragePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Slf4j
@Service
@RequiredArgsConstructor
public class MinioService implements StoragePort {

    private final S3Client s3Client;
    private final MinioProperties minioProperties;
    private final ImageConversionService imageConversionService;

    private static final java.util.Set<String> ALLOWED_CONTENT_TYPES = java.util.Set.of(
            "image/jpeg", "image/png", "image/webp", "image/gif",
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    );

    /**
     * Turns a file's base name into a lowercase, hyphenated slug, so every stored file is named the
     * same way (for example "ORD-1001_Photo" becomes "ord-1001-photo"). Falls back to "file".
     */
    static String slugify(String name) {
        String ascii = java.text.Normalizer.normalize(name == null ? "" : name, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        String slug = ascii.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.length() > 80) slug = slug.substring(0, 80).replaceAll("-+$", "");
        return slug.isEmpty() ? "file" : slug;
    }

    public String uploadFile(MultipartFile file, String folder, String objectName) {
        if (file == null || file.isEmpty()) {
            return null;
        }

        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("File type '" + contentType + "' is not allowed");
        }

        String safeObjectName = slugify(objectName);
        String ext;
        String uploadContentType;
        byte[] fileBytes;

        try {
            if (imageConversionService.isImage(contentType)) {
                byte[] original = file.getBytes();
                byte[] webpBytes = imageConversionService.convertToWebP(original, maxEdge(folder));
                if (webpBytes != null) {
                    ext = ".webp";
                    uploadContentType = "image/webp";
                    fileBytes = webpBytes;
                    log.debug("Converted {} to WebP: {} bytes", file.getOriginalFilename(), fileBytes.length);
                } else {
                    ext = getOriginalExtension(file.getOriginalFilename());
                    uploadContentType = contentType;
                    fileBytes = original;
                }
            } else {
                ext = getOriginalExtension(file.getOriginalFilename());
                uploadContentType = contentType;
                fileBytes = file.getBytes();
            }
        } catch (Exception e) {
            log.error("Failed to process file {}: {}", file.getOriginalFilename(), e.getMessage(), e);
            throw new RuntimeException("Failed to process file", e);
        }

        String fileName = folder + "/" + safeObjectName + "_" + java.util.UUID.randomUUID() + ext;

        try {
            PutObjectRequest putObjectRequest = PutObjectRequest.builder()
                    .bucket(minioProperties.getBucketName())
                    .key(fileName)
                    .contentType(uploadContentType)
                    .build();

            s3Client.putObject(putObjectRequest,
                    software.amazon.awssdk.core.sync.RequestBody.fromBytes(fileBytes));

            return buildFileUrl(fileName);

        } catch (S3Exception e) {
            log.error("Failed to upload file to MinIO: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to upload file to MinIO", e);
        } catch (Exception e) {
            log.error("Failed to upload file to MinIO: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to upload file to MinIO", e);
        }
    }

    // Product photos are only ever shown small; proofs and documents must stay readable.
    private static int maxEdge(String folder) {
        return folder.startsWith("products/") ? 1200 : 2000;
    }

    @Override
    public String optimizeImage(String fileUrl, String folder) {
        String key = extractKeyFromUrl(fileUrl);
        if (key.equals(fileUrl) || !key.matches("(?i).+\\.(png|jpe?g)")) {
            return null;
        }
        try {
            byte[] original = s3Client.getObjectAsBytes(b -> b.bucket(minioProperties.getBucketName()).key(key))
                    .asByteArray();
            byte[] webp = imageConversionService.convertToWebP(original, maxEdge(folder));
            if (webp == null) {
                return null;
            }
            String newKey = key.substring(0, key.lastIndexOf('.')) + ".webp";
            s3Client.putObject(PutObjectRequest.builder()
                            .bucket(minioProperties.getBucketName())
                            .key(newKey)
                            .contentType("image/webp")
                            .build(),
                    software.amazon.awssdk.core.sync.RequestBody.fromBytes(webp));
            return buildFileUrl(newKey);
        } catch (Exception e) {
            throw new RuntimeException("Failed to optimize " + key, e);
        }
    }

    private String getOriginalExtension(String originalFilename) {
        if (originalFilename != null && originalFilename.contains(".")) {
            return originalFilename.substring(originalFilename.lastIndexOf("."));
        }
        return "";
    }

    @Async
    public void deleteFile(String fileUrl) {
        if (fileUrl == null || fileUrl.isEmpty()) {
            return;
        }

        try {
            String key = extractKeyFromUrl(fileUrl);

            s3Client.deleteObject(b -> b
                    .bucket(minioProperties.getBucketName())
                    .key(key)
            );

        } catch (S3Exception e) {
            log.error("Failed to delete file from MinIO: {}", e.getMessage(), e);
        }
    }

    private String buildFileUrl(String fileName) {
        if (minioProperties.getPublicUrl() != null && !minioProperties.getPublicUrl().isBlank()) {
            return minioProperties.getPublicUrl() + "/" + minioProperties.getBucketName() + "/" + fileName;
        }
        if (minioProperties.getEndpoint() != null && !minioProperties.getEndpoint().isBlank()) {
            return minioProperties.getEndpoint() + "/" + minioProperties.getBucketName() + "/" + fileName;
        }
        return "https://s3." + minioProperties.getRegion() + ".amazonaws.com/" + minioProperties.getBucketName() + "/" + fileName;
    }

    private String extractKeyFromUrl(String fileUrl) {
        String baseUrl = buildFileUrl("");
        return fileUrl.replace(baseUrl, "");
    }
}
