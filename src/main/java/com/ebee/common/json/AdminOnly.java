package com.ebee.common.json;

import com.fasterxml.jackson.annotation.JacksonAnnotationsInside;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A response field only admins may read, such as what a product cost us. Everyone else, signed in or
 * not, gets null. Put it on any new cost or margin field, so no endpoint has to remember to strip it.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD})
@JacksonAnnotationsInside
@JsonSerialize(using = AdminOnlySerializer.class)
public @interface AdminOnly {
}
