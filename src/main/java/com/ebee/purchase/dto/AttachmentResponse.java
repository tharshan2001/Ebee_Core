package com.ebee.purchase.dto;

import com.ebee.common.json.PrivateFile;
import java.time.LocalDateTime;
import java.util.UUID;

public record AttachmentResponse(
        UUID id,
        @PrivateFile("purchases/") String fileUrl,
        String fileName,
        String fileType,
        Long fileSize,
        LocalDateTime createdAt
) {}
