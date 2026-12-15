package com.ebee.mailbox.dto;

/** {@code copySaved} is false when the mail went out but could not be filed under Sent Mail. */
public record SendMailResult(boolean copySaved) {
}
