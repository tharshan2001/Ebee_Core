package com.ebee.common.util;

import org.springframework.web.multipart.MultipartFile;

import java.util.Set;

public final class Pictures {

    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp", "image/gif");

    private Pictures() {
    }

    /** For places that show the file as a picture, where a document would only be a broken image. */
    public static void require(MultipartFile file) {
        if (file == null || file.isEmpty() || !TYPES.contains(String.valueOf(file.getContentType()))) {
            throw new IllegalArgumentException("Choose a picture: JPG, PNG, WebP or GIF");
        }
    }
}
