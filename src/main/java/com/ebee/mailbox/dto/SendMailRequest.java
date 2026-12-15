package com.ebee.mailbox.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code to} may hold several addresses separated by commas. {@code replyToUid} is an inbox mail this answers. */
public record SendMailRequest(
        @NotBlank(message = "Enter who the mail is for") @Size(max = 500) String to,
        @NotBlank(message = "Enter a subject") @Size(max = 200) String subject,
        @NotBlank(message = "Write the mail") @Size(max = 20000) String body,
        Long replyToUid) {
}
