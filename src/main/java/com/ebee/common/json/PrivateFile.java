package com.ebee.common.json;

import com.fasterxml.jackson.annotation.JacksonAnnotationsInside;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The address of an uploaded file that is not public. The response carries a link that expires.
 * The value is the storage folder the field may point into; an address anywhere else is left unsigned,
 * so a client that sends one in cannot use this field to open someone else's document.
 * Put it on every new response field holding a file outside {@code products/} and {@code profiles/}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.RECORD_COMPONENT})
@JacksonAnnotationsInside
@JsonSerialize(using = PrivateFileSerializer.class)
public @interface PrivateFile {
    String value();
}
