package com.ebee.common.port;

import org.springframework.web.multipart.MultipartFile;

public interface StoragePort {

    String uploadFile(MultipartFile file, String folder, String objectName);

    void deleteFile(String fileUrl);

    /**
     * Writes a smaller WebP copy of a stored image beside it and returns the copy's URL, or null
     * when there is nothing to gain. The original is kept.
     */
    String optimizeImage(String fileUrl, String folder);
}
