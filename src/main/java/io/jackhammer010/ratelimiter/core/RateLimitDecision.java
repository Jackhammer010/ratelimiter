package io.jackhammer010.ratelimiter.core;

import java.time.Duration;
import java.util.Objects;

public record RateLimitDecision(boolean allowed, long remainingTokens, Duration retryAfter, Duration resetAfter) {

	public RateLimitDecision {
		if (remainingTokens < 0) {
			throw new IllegalArgumentException("remainingTokens must not be negative");
		}
		Objects.requireNonNull(retryAfter, "retryAfter must not be null");
		Objects.requireNonNull(resetAfter, "resetAfter must not be null");
		if (retryAfter.isNegative()) {
			throw new IllegalArgumentException("retryAfter must not be negative");
		}
		if (resetAfter.isZero() || resetAfter.isNegative()) {
			throw new IllegalArgumentException("resetAfter must be positive");
		}
		if (allowed && !retryAfter.isZero()) {
			throw new IllegalArgumentException("retryAfter must be zero when the request is allowed");
		}
		if (!allowed && retryAfter.isZero()) {
			throw new IllegalArgumentException("retryAfter must be positive when the request is denied");
		}
	}
}
