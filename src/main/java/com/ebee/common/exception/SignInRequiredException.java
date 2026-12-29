package com.ebee.common.exception;

import org.springframework.security.authentication.BadCredentialsException;

/** Nobody is signed in, which is not the same as a wrong password. */
public class SignInRequiredException extends BadCredentialsException {
    public SignInRequiredException() {
        super("Sign in to continue");
    }
}
