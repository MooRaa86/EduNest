package com.example.gradproj.EduNest.config.auth;

import com.example.gradproj.EduNest.exception.AccountStateException;
import com.example.gradproj.EduNest.exception.ApiErrorCode;
import com.example.gradproj.EduNest.exception.globalLogicException.globalLogicEx;
import com.example.gradproj.EduNest.service.auth.LoginLockoutService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * EB-15 / P1-08 / SEL-03 — canonical credential-failure contract:
 * unknown email and wrong password both throw the SAME BadCredentialsException
 * with the SAME text -> the GlobalExceptionHandler serializes the SAME 401
 * envelope (ERR_INVALID_CREDENTIALS, "Invalid email or password."). No
 * status/code/message discriminator remains for account enumeration
 * (byte-identical bodies, verified by RateLimitProbesTest R4).
 *
 * Account state (deactivated / deleted) is checked ONLY AFTER the password
 * matches. A caller who already knows the password already knows the account
 * exists, so returning a specific 403 (ERR_ACCOUNT_DEACTIVATED /
 * ERR_ACCOUNT_DELETED) does not create an enumeration signal. Wrong passwords
 * for any account state still fold into the canonical 401.
 *
 * Server misconfiguration (role data missing) is deliberately NOT folded —
 * it escapes as a runtime exception -> sanitized generic 500 (EB-12 catch-all).
 *
 * Lockout hooks (Omar spec): failures record here; a successful match resets
 * the streak. The gate itself (ERR_ACCOUNT_LOCKED 429) lives in
 * AuthRateLimitFilter, before this provider is reached.
 */
@Component
@RequiredArgsConstructor
public class EduNestAuthenticationProvider implements AuthenticationProvider {

    static final String CANONICAL_FAILURE = "Invalid email or password.";

    private final UserDetailsService userDetailsService;
    private final PasswordEncoder passwordEncoder;
    private final LoginLockoutService lockoutService;

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        String username = authentication.getName();
        String pwd = authentication.getCredentials().toString();

        UserDetails userDetails;
        try {
            userDetails = userDetailsService.loadUserByUsername(username);
        } catch (UsernameNotFoundException ex) {
            // unknown email — indistinguishable from a wrong password now (SEL-03)
            lockoutService.recordFailure(username);
            throw new BadCredentialsException(CANONICAL_FAILURE);
        } catch (globalLogicEx ex) {
            // unverified / deleted account — account EXISTENCE leaked before (400 + state text)
            lockoutService.recordFailure(username);
            throw new BadCredentialsException(CANONICAL_FAILURE);
        }

        // Credentials first: account state is only revealed to someone who
        // already knows the password, so it never becomes an enumeration signal.
        if (!passwordEncoder.matches(pwd, userDetails.getPassword())) {
            lockoutService.recordFailure(username);
            throw new BadCredentialsException(CANONICAL_FAILURE);
        }

        if (userDetails instanceof EduNestUserDetailsService.IdentityDetails identity) {
            if (identity.isAccountDeleted()) {
                lockoutService.reset(username);
                throw new AccountStateException(ApiErrorCode.ERR_ACCOUNT_DELETED,
                        "This account has been deleted. Restore it before logging in.");
            }
            if (!identity.isEnabled()) {
                lockoutService.reset(username);
                throw new AccountStateException(ApiErrorCode.ERR_ACCOUNT_DEACTIVATED,
                        "Your account is deactivated or not yet verified. Request a verification code and verify your email to reactivate it.");
            }
        }

        lockoutService.reset(username);
        Object principal = userDetails instanceof EduNestUserDetailsService.IdentityDetails identity
                ? identity.principal(username) : username;
        return new UsernamePasswordAuthenticationToken(principal, pwd, userDetails.getAuthorities());
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return (UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication));
    }
}
