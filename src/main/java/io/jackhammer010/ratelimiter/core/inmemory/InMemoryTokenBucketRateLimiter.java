package io.jackhammer010.ratelimiter.core.inmemory;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.LongSupplier;

import io.jackhammer010.ratelimiter.core.BucketPolicy;
import io.jackhammer010.ratelimiter.core.RateLimitDecision;
import io.jackhammer010.ratelimiter.core.RateLimitRequest;
import io.jackhammer010.ratelimiter.core.RateLimiter;

public final class InMemoryTokenBucketRateLimiter implements RateLimiter {

	private final ConcurrentMap<String, Bucket> buckets = new ConcurrentHashMap<>();
	private final LongSupplier nanoClock;

	public InMemoryTokenBucketRateLimiter() {
		this(System::nanoTime);
	}

	InMemoryTokenBucketRateLimiter(LongSupplier nanoClock) {
		this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock must not be null");
	}

	@Override
	public RateLimitDecision tryConsume(RateLimitRequest request) {
		Objects.requireNonNull(request, "request must not be null");
		long nowNanos = nanoClock.getAsLong();
		Bucket bucket = buckets.computeIfAbsent(request.key(), key -> new Bucket(request.policy(), nowNanos));
		return bucket.tryConsume(request, nowNanos);
	}

	private static final class Bucket {

		private final BucketPolicy policy;
		private final long refillPeriodNanos;
		private double tokens;
		private long lastRefillNanos;

		private Bucket(BucketPolicy policy, long nowNanos) {
			this.policy = policy;
			this.refillPeriodNanos = policy.refillPeriod().toNanos();
			this.tokens = policy.capacity();
			this.lastRefillNanos = nowNanos;
		}

		private synchronized RateLimitDecision tryConsume(RateLimitRequest request, long nowNanos) {
			if (!policy.equals(request.policy())) {
				throw new IllegalArgumentException("A bucket key cannot be reused with a different policy");
			}

			long elapsedNanos = nowNanos - lastRefillNanos;
			if (elapsedNanos > 0) {
				double replenished = ((double) elapsedNanos / refillPeriodNanos) * policy.refillTokens();
				tokens = Math.min(policy.capacity(), tokens + replenished);
				lastRefillNanos = nowNanos;
			}

			if (tokens >= request.cost()) {
				tokens -= request.cost();
				return new RateLimitDecision(true, (long) Math.floor(tokens), Duration.ZERO,
						durationUntilTokens(policy.capacity() - tokens));
			}

			double missingTokens = request.cost() - tokens;
			Duration retryAfter = durationUntilTokens(missingTokens);
			return new RateLimitDecision(false, (long) Math.floor(tokens),
					retryAfter, durationUntilTokens(policy.capacity() - tokens));
		}

		private Duration durationUntilTokens(double tokenCount) {
			double waitNanos = tokenCount * refillPeriodNanos / policy.refillTokens();
			if (!Double.isFinite(waitNanos) || waitNanos >= Long.MAX_VALUE) {
				return Duration.ofNanos(Long.MAX_VALUE);
			}
			return Duration.ofNanos(Math.max(1, (long) Math.ceil(waitNanos)));
		}
	}
}
