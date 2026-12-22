package io.jackhammer010.ratelimiter.core.inmemory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import io.jackhammer010.ratelimiter.core.BucketPolicy;
import io.jackhammer010.ratelimiter.core.RateLimitDecision;
import io.jackhammer010.ratelimiter.core.RateLimitRequest;

class InMemoryTokenBucketRateLimiterTests {

	@Test
	void startsFullAndDeniesWhenEmpty() {
		AtomicLong nowNanos = new AtomicLong();
		InMemoryTokenBucketRateLimiter limiter = new InMemoryTokenBucketRateLimiter(nowNanos::get);
		BucketPolicy policy = new BucketPolicy(2, 1, Duration.ofSeconds(1));

		assertTrue(limiter.tryConsume(new RateLimitRequest("client", policy, 1)).allowed());
		RateLimitDecision second = limiter.tryConsume(new RateLimitRequest("client", policy, 1));
		assertEquals(0, second.remainingTokens());
		assertEquals(Duration.ofSeconds(2), second.resetAfter());

		RateLimitDecision denied = limiter.tryConsume(new RateLimitRequest("client", policy, 1));
		assertFalse(denied.allowed());
		assertEquals(Duration.ofSeconds(1), denied.retryAfter());
		assertEquals(Duration.ofSeconds(2), denied.resetAfter());
	}

	@Test
	void refillsSmoothlyAndReportsTimeUntilEnoughTokensAreAvailable() {
		AtomicLong nowNanos = new AtomicLong();
		InMemoryTokenBucketRateLimiter limiter = new InMemoryTokenBucketRateLimiter(nowNanos::get);
		BucketPolicy policy = new BucketPolicy(2, 1, Duration.ofSeconds(1));
		limiter.tryConsume(new RateLimitRequest("client", policy, 2));

		nowNanos.addAndGet(Duration.ofMillis(500).toNanos());
		RateLimitDecision denied = limiter.tryConsume(new RateLimitRequest("client", policy, 1));

		assertFalse(denied.allowed());
		assertEquals(Duration.ofMillis(500), denied.retryAfter());
		assertEquals(0, denied.remainingTokens());

		nowNanos.addAndGet(denied.retryAfter().toNanos());
		RateLimitDecision allowed = limiter.tryConsume(new RateLimitRequest("client", policy, 1));
		assertTrue(allowed.allowed());
		assertEquals(0, allowed.remainingTokens());
	}

	@Test
	void rejectsRequestsThatReuseAKeyWithDifferentPolicy() {
		InMemoryTokenBucketRateLimiter limiter = new InMemoryTokenBucketRateLimiter();
		BucketPolicy initialPolicy = new BucketPolicy(2, 1, Duration.ofSeconds(1));
		BucketPolicy changedPolicy = new BucketPolicy(3, 1, Duration.ofSeconds(1));
		limiter.tryConsume(new RateLimitRequest("client", initialPolicy, 1));

		assertThrows(IllegalArgumentException.class,
				() -> limiter.tryConsume(new RateLimitRequest("client", changedPolicy, 1)));
	}

	@Test
	void onlyAllowsCapacityRequestsWhenManyRequestsArriveConcurrently() throws Exception {
		int capacity = 10;
		int requestCount = 100;
		InMemoryTokenBucketRateLimiter limiter = new InMemoryTokenBucketRateLimiter();
		BucketPolicy policy = new BucketPolicy(capacity, 1, Duration.ofDays(1));
		ExecutorService executor = Executors.newFixedThreadPool(10);
		CountDownLatch ready = new CountDownLatch(10);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Boolean>> results = new ArrayList<>();

		try {
			for (int i = 0; i < requestCount; i++) {
				results.add(executor.submit(() -> {
					ready.countDown();
					if (!start.await(5, TimeUnit.SECONDS)) {
						throw new IllegalStateException("Timed out waiting to start concurrent requests");
					}
					return limiter.tryConsume(new RateLimitRequest("client", policy, 1)).allowed();
				}));
			}

			assertTrue(ready.await(5, TimeUnit.SECONDS));
			start.countDown();
			long allowed = 0;
			for (Future<Boolean> result : results) {
				if (result.get(5, TimeUnit.SECONDS)) {
					allowed++;
				}
			}
			assertEquals(capacity, allowed);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void rejectsInvalidPolicyAndRequestValues() {
		assertThrows(IllegalArgumentException.class,
				() -> new BucketPolicy(0, 1, Duration.ofSeconds(1)));
		assertThrows(IllegalArgumentException.class,
				() -> new BucketPolicy(1, 1, Duration.ZERO));

		BucketPolicy policy = new BucketPolicy(2, 1, Duration.ofSeconds(1));
		assertThrows(IllegalArgumentException.class,
				() -> new RateLimitRequest("client", policy, 0));
		assertThrows(IllegalArgumentException.class,
				() -> new RateLimitRequest("client", policy, 3));
	}
}
