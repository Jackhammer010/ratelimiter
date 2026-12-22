package io.jackhammer010.ratelimiter.core;

import java.time.Duration;
import java.util.Objects;

public record BucketPolicy(long capacity, long refillTokens, Duration refillPeriod) {

	private static final long MAX_EXACT_DOUBLE_INTEGER = 1L << 53;

	public BucketPolicy {
		if (capacity <= 0 || capacity > MAX_EXACT_DOUBLE_INTEGER) {
			throw new IllegalArgumentException("capacity must be between 1 and 2^53 tokens");
		}
		if (refillTokens <= 0 || refillTokens > MAX_EXACT_DOUBLE_INTEGER) {
			throw new IllegalArgumentException("refillTokens must be between 1 and 2^53 tokens");
		}
		Objects.requireNonNull(refillPeriod, "refillPeriod must not be null");
		if (refillPeriod.isZero() || refillPeriod.isNegative()) {
			throw new IllegalArgumentException("refillPeriod must be positive");
		}
		try {
			refillPeriod.toNanos();
		}
		catch (ArithmeticException exception) {
			throw new IllegalArgumentException("refillPeriod must fit in nanoseconds", exception);
		}
	}
}
