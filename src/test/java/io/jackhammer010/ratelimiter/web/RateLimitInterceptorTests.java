package io.jackhammer010.ratelimiter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.jackhammer010.ratelimiter.core.RateLimitDecision;
import io.jackhammer010.ratelimiter.core.RateLimiter;

class RateLimitInterceptorTests {

	@Test
	void returns429WithRetryAfterAndNoQuotaOrResetHeaders() throws Exception {
		RateLimiter limiter = request -> new RateLimitDecision(
				false, 0, Duration.ofMillis(1_500), Duration.ofSeconds(2));
		Fixture fixture = fixture(limiter, RateLimiterProperties.FailureMode.FAIL_CLOSED);
		MockHttpServletResponse response = new MockHttpServletResponse();

		assertFalse(fixture.interceptor().preHandle(request(), response, new Object()));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), response.getStatus());
		long retryAfter = Long.parseLong(response.getHeader("Retry-After"));
		assertTrue(retryAfter == 2 || retryAfter == 3);
		assertEquals(null, response.getHeader("RateLimit"));
		assertEquals(null, response.getHeader("RateLimit-Reset"));
		assertEquals(null, response.getHeader("X-RateLimit-Remaining"));
		assertEquals(1.0, fixture.registry().get("rate_limiter.checks")
				.tag("rule", "catch-all").tag("outcome", "denied").counter().count());
		assertEquals(1, fixture.registry().get("rate_limiter.check.duration")
				.tag("rule", "catch-all").tag("outcome", "denied").timer().count());
	}

	@Test
	void returnsGeneric503ForRedisConnectionFailureWhenFailClosed() throws Exception {
		RateLimiter limiter = request -> {
			throw new RedisConnectionFailureException("private redis details", new IOException("private cause"));
		};
		Fixture fixture = fixture(limiter, RateLimiterProperties.FailureMode.FAIL_CLOSED);
		MockHttpServletResponse response = new MockHttpServletResponse();

		assertFalse(fixture.interceptor().preHandle(request(), response, new Object()));
		assertEquals(HttpStatus.SERVICE_UNAVAILABLE.value(), response.getStatus());
		assertTrue(response.getContentAsString().contains("temporarily unavailable"));
		assertFalse(response.getContentAsString().contains("private redis details"));
		assertBackendFailure(fixture, "connection", "fail_closed");
	}

	@Test
	void failsOpenForRedisTimeoutWhenConfigured() throws Exception {
		RateLimiter limiter = request -> {
			throw new QueryTimeoutException("redis timed out");
		};
		Fixture fixture = fixture(limiter, RateLimiterProperties.FailureMode.FAIL_OPEN);
		MockHttpServletResponse response = new MockHttpServletResponse();

		assertTrue(fixture.interceptor().preHandle(request(), response, new Object()));
		assertEquals(HttpStatus.OK.value(), response.getStatus());
		assertBackendFailure(fixture, "timeout", "fail_open");
	}

	@Test
	void recordsAllowedCheck() throws Exception {
		RateLimiter limiter = request -> new RateLimitDecision(
				true, 1, Duration.ZERO, Duration.ofSeconds(2));
		Fixture fixture = fixture(limiter, RateLimiterProperties.FailureMode.FAIL_CLOSED);

		assertTrue(fixture.interceptor().preHandle(request(), new MockHttpServletResponse(), new Object()));
		assertEquals(1.0, fixture.registry().get("rate_limiter.checks")
				.tag("rule", "catch-all").tag("outcome", "allowed").counter().count());
	}

	private static Fixture fixture(
			RateLimiter limiter, RateLimiterProperties.FailureMode failureMode) {
		RateLimiterProperties.Rule catchAll = new RateLimiterProperties.Rule(
				"catch-all",
				null,
				"/**",
				new RateLimiterProperties.Bucket(10,
						new RateLimiterProperties.Refill(10, Duration.ofMinutes(1))),
				1L);
		RateLimiterProperties properties = new RateLimiterProperties(List.of(catchAll), failureMode);
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		return new Fixture(new RateLimitInterceptor(
				limiter,
				new RateLimitRuleRegistry(properties),
				new DirectRemoteIpKeyResolver(),
				properties,
				registry), registry);
	}

	private static void assertBackendFailure(Fixture fixture, String failure, String mode) {
		assertEquals(1.0, fixture.registry().get("rate_limiter.backend.errors")
				.tag("rule", "catch-all")
				.tag("failure", failure)
				.tag("mode", mode)
				.counter()
				.count());
		assertEquals(1.0, fixture.registry().get("rate_limiter.checks")
				.tag("rule", "catch-all").tag("outcome", "error").counter().count());
		assertEquals(1, fixture.registry().get("rate_limiter.check.duration")
				.tag("rule", "catch-all").tag("outcome", "error").timer().count());
	}

	private record Fixture(RateLimitInterceptor interceptor, SimpleMeterRegistry registry) {
	}

	private static MockHttpServletRequest request() {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
		request.setRemoteAddr("198.51.100.20");
		return request;
	}
}
