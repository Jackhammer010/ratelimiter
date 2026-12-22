package io.jackhammer010.ratelimiter.core;

public interface RateLimiter {

	RateLimitDecision tryConsume(RateLimitRequest request);
}
