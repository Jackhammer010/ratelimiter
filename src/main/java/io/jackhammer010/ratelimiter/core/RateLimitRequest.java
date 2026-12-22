package io.jackhammer010.ratelimiter.core;

import java.util.Objects;

public record RateLimitRequest(String key, BucketPolicy policy, long cost) {

	public RateLimitRequest {
		Objects.requireNonNull(key, "key must not be null");
		if (key.isBlank()) {
			throw new IllegalArgumentException("key must not be blank");
		}
		Objects.requireNonNull(policy, "policy must not be null");
		if (cost <= 0 || cost > policy.capacity()) {
			throw new IllegalArgumentException("cost must be between 1 and the bucket capacity");
		}
	}
}
