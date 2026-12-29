package com.ebee.common.repeat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On a controller method that books money or places an order: the very same request by the same person
 * is refused while the first is being saved and for a short time after. It stops an entry being booked
 * twice when a phone or a second click sends it again.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BookOnce {

    /** How long after the first was saved an equal request is taken for a repeat. */
    int seconds() default 10;
}
