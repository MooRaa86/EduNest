package com.example.gradproj.EduNest.exception;

import org.springframework.security.core.AuthenticationException;

/**
 * Account-state login failure (deactivated or deleted).
 *
 * <p>Raised by {@code EduNestAuthenticationProvider} ONLY after the presented
 * password has been verified. That ordering is deliberate: the state is
 * revealed to someone who already knows the password, so it cannot be used
 * to enumerate which emails exist (SEL-03). Unknown emails and wrong
 * passwords still fold into the canonical 401 {@code ERR_INVALID_CREDENTIALS}.</p>
 */
public class AccountStateException extends AuthenticationException {

    private final ApiErrorCode errorCode;

    public AccountStateException(ApiErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ApiErrorCode getErrorCode() {
        return errorCode;
    }
}
