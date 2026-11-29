package com.example.gradproj.EduNest.service.integration.stripe;

/**
 * The Stripe seam — the only two operations the enrollment-payment flow needs.
 * Implementations: {@link SdkStripePaymentGateway} (real, active when
 * {@code app.stripe.enabled=true}) and {@link DisabledStripePaymentGateway}
 * (default when disabled — fails fast at call time, zero external calls).
 */
public interface StripePaymentGateway {

    /**
     * Create a Checkout Session for one enrollment payment. Amount and currency
     * come from the request record built server-side; the FE only ever receives
     * {@link StripeCheckoutSession#checkoutUrl()}.
     */
    StripeCheckoutSession createCheckoutSession(StripeCheckoutRequest request);

    /**
     * Retrieve the live status and hosted URL of an existing Checkout Session
     * from Stripe so a student retrying /join can seamlessly resume an open
     * session or recover from an expired session even if a webhook was delayed.
     */
    StripeCheckoutSessionStatus retrieveCheckoutSession(String sessionId);

    /**
     * Expire an open Checkout Session on Stripe (e.g. when the mentorship price
     * changed or the student cancels an abandoned checkout).
     */
    void expireCheckoutSession(String sessionId);

    /**
     * Verify the Stripe-Signature header against the RAW request body using the
     * configured webhook secret (com.stripe.net.Webhook.constructEvent) and
     * flatten the event to {@link StripeEventEnvelope}.
     *
     * MUST fail closed: any signature mismatch, missing header, unparsable
     * payload, or missing secret throws — the caller answers 400 and the state
     * machine is untouched.
     */
    StripeEventEnvelope verifyAndParseWebhook(String rawPayload, String signatureHeader);
}
