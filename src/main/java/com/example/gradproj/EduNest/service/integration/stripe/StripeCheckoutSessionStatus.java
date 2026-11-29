package com.example.gradproj.EduNest.service.integration.stripe;

/**
 * Live status of an existing Stripe Checkout Session retrieved from Stripe.
 *
 * @param sessionId       Stripe Checkout Session id ({@code cs_...})
 * @param status          Stripe session status: {@code "open"}, {@code "complete"}, or {@code "expired"}
 * @param checkoutUrl     Hosted checkout URL (present while {@code status == "open"})
 * @param paymentIntentId Associated PaymentIntent id (present once paid/complete, may be null)
 */
public record StripeCheckoutSessionStatus(
        String sessionId,
        String status,
        String checkoutUrl,
        String paymentIntentId
) {
    public boolean isOpen() {
        return "open".equalsIgnoreCase(status);
    }

    public boolean isExpired() {
        return "expired".equalsIgnoreCase(status);
    }

    public boolean isComplete() {
        return "complete".equalsIgnoreCase(status);
    }
}
