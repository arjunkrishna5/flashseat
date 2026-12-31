package com.flashseat.service;

import com.flashseat.exception.PaymentFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Simulates an external payment gateway (e.g. Razorpay / Stripe).
 * Always invoked OUTSIDE any open database transaction so network latency
 * never holds PostgreSQL row locks or exhausts the connection pool.
 */
@Service
public class MockPaymentService {

    private static final Logger log = LoggerFactory.getLogger(MockPaymentService.class);

    private final long minLatencyMs;
    private final long maxLatencyMs;
    private final boolean testHooksEnabled;

    public MockPaymentService(
            @Value("${flashseat.mock-payment.min-latency-ms:50}") long minLatencyMs,
            @Value("${flashseat.mock-payment.max-latency-ms:150}") long maxLatencyMs,
            @Value("${flashseat.test-hooks.enabled:false}") boolean testHooksEnabled) {
        this.minLatencyMs = minLatencyMs;
        this.maxLatencyMs = Math.max(minLatencyMs, maxLatencyMs);
        this.testHooksEnabled = testHooksEnabled;
    }

    public String charge(String userId, int amountCents, boolean simulateFailure) {
        simulateGatewayLatency();

        if (testHooksEnabled && (simulateFailure || "pay-fail".equalsIgnoreCase(userId))) {
            log.warn("Mock payment DECLINED for user={} amountCents={} (test hook enabled)", userId, amountCents);
            throw new PaymentFailedException("Mock payment declined for user: " + userId);
        }

        String paymentRef = "PAY-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        log.info("Mock payment APPROVED: ref={} user={} amountCents={}", paymentRef, userId, amountCents);
        return paymentRef;
    }

    public void refund(String paymentRef, String reason) {
        log.warn("Mock payment REFUND triggered: ref={} reason={}", paymentRef, reason);
    }

    private void simulateGatewayLatency() {
        long delayMs = (maxLatencyMs > minLatencyMs)
                ? ThreadLocalRandom.current().nextLong(minLatencyMs, maxLatencyMs + 1)
                : minLatencyMs;
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new PaymentFailedException("Payment interrupted");
        }
    }
}
