package io.jackhammer010.ratelimiter.core.redis;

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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import io.jackhammer010.ratelimiter.core.BucketPolicy;
import io.jackhammer010.ratelimiter.core.RateLimitDecision;
import io.jackhammer010.ratelimiter.core.RateLimitRequest;

@Testcontainers(disabledWithoutDocker = true)
class RedisTokenBucketRateLimiterTests {

	@Container
	private static final GenericContainer<?> REDIS =
			new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

	private static LettuceConnectionFactory connectionFactory;
	private static StringRedisTemplate redisTemplate;
	private static RedisTokenBucketRateLimiter limiter;

	@BeforeAll
	static void connectToRedis() {
		connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
		connectionFactory.afterPropertiesSet();
		redisTemplate = new StringRedisTemplate(connectionFactory);
		redisTemplate.afterPropertiesSet();
		limiter = new RedisTokenBucketRateLimiter(redisTemplate);
	}

	@AfterAll
	static void closeRedisConnection() {
		if (connectionFactory != null) {
			connectionFactory.destroy();
		}
	}

	@Test
	void startsFullAndReturnsRetryTimeWhenEmpty() {
		BucketPolicy policy = new BucketPolicy(2, 1, Duration.ofSeconds(1));
		RateLimitRequest request = new RateLimitRequest(uniqueKey(), policy, 1);

		assertTrue(limiter.tryConsume(request).allowed());
		RateLimitDecision second = limiter.tryConsume(request);
		assertTrue(second.allowed());
		assertEquals(0, second.remainingTokens());
		assertTrue(second.resetAfter().compareTo(Duration.ZERO) > 0);
		assertTrue(second.resetAfter().compareTo(Duration.ofSeconds(2)) <= 0);

		RateLimitDecision denied = limiter.tryConsume(request);
		assertFalse(denied.allowed());
		assertTrue(denied.retryAfter().compareTo(Duration.ZERO) > 0);
		assertTrue(denied.retryAfter().compareTo(Duration.ofSeconds(1)) <= 0);
		assertEquals(0, denied.remainingTokens());
		assertTrue(denied.resetAfter().compareTo(Duration.ZERO) > 0);
		assertTrue(denied.resetAfter().compareTo(Duration.ofSeconds(2)) <= 0);
	}

	@Test
	void refillsSmoothlyAndRoundsRetryUpToRedisPrecision() throws InterruptedException {
		BucketPolicy policy = new BucketPolicy(1, 1, Duration.ofMillis(120));
		RateLimitRequest request = new RateLimitRequest(uniqueKey(), policy, 1);
		assertTrue(limiter.tryConsume(request).allowed());

		RateLimitDecision denied = limiter.tryConsume(request);
		assertFalse(denied.allowed());
		assertTrue(denied.retryAfter().compareTo(Duration.ZERO) > 0);
		assertTrue(denied.retryAfter().compareTo(Duration.ofMillis(120)) <= 0);
		assertEquals(0, denied.retryAfter().getNano() % 1_000);

		Thread.sleep(denied.retryAfter().toMillis() + 10);
		assertTrue(limiter.tryConsume(request).allowed());
	}

	@Test
	void rejectsPolicyChangesForAnExistingBucketKey() {
		String key = uniqueKey();
		BucketPolicy originalPolicy = new BucketPolicy(2, 1, Duration.ofSeconds(1));
		BucketPolicy changedPolicy = new BucketPolicy(3, 1, Duration.ofSeconds(1));
		limiter.tryConsume(new RateLimitRequest(key, originalPolicy, 1));

		assertThrows(IllegalArgumentException.class,
				() -> limiter.tryConsume(new RateLimitRequest(key, changedPolicy, 1)));
	}

	@Test
	void expiresBucketsAfterTheyHaveTimeToRefill() throws InterruptedException {
		BucketPolicy policy = new BucketPolicy(1, 1, Duration.ofMillis(10));
		RateLimitRequest request = new RateLimitRequest(uniqueKey(), policy, 1);
		limiter.tryConsume(request);
		String key = RedisTokenBucketRateLimiter.redisKey(request.key());

		Long ttlMillis = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);
		assertTrue(ttlMillis != null && ttlMillis >= 900);
		Thread.sleep(1_200);
		assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey(key)));
	}

	@Test
	void onlyAllowsCapacityRequestsWhenManyRequestsArriveConcurrently() throws Exception {
		int capacity = 10;
		int requestCount = 100;
		BucketPolicy policy = new BucketPolicy(capacity, 1, Duration.ofDays(1));
		String key = uniqueKey();
		ExecutorService executor = Executors.newFixedThreadPool(20);
		CountDownLatch ready = new CountDownLatch(20);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Boolean>> results = new ArrayList<>();

		try {
			for (int i = 0; i < requestCount; i++) {
				results.add(executor.submit(() -> {
					ready.countDown();
					if (!start.await(10, TimeUnit.SECONDS)) {
						throw new IllegalStateException("Timed out waiting to start concurrent requests");
					}
					return limiter.tryConsume(new RateLimitRequest(key, policy, 1)).allowed();
				}));
			}

			assertTrue(ready.await(10, TimeUnit.SECONDS));
			start.countDown();
			long allowed = 0;
			for (Future<Boolean> result : results) {
				if (result.get(20, TimeUnit.SECONDS)) {
					allowed++;
				}
			}
			assertEquals(capacity, allowed);
		}
		finally {
			executor.shutdownNow();
		}
	}

	private static String uniqueKey() {
		return "test-client-" + java.util.UUID.randomUUID();
	}
}
