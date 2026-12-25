package io.jackhammer010.ratelimiter.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.jackhammer010.ratelimiter.core.RateLimitDecision;
import io.jackhammer010.ratelimiter.core.RateLimitRequest;
import io.jackhammer010.ratelimiter.core.RateLimiter;

public final class RateLimitInterceptor implements HandlerInterceptor {

	private static final Logger LOGGER = LoggerFactory.getLogger(RateLimitInterceptor.class);
	private static final long MAX_RETRY_JITTER_SECONDS = 1;

	private final RateLimiter rateLimiter;
	private final RateLimitRuleRegistry ruleRegistry;
	private final KeyResolver keyResolver;
	private final RateLimiterProperties properties;
	private final RateLimiterMetrics metrics;

	public RateLimitInterceptor(
			RateLimiter rateLimiter,
			RateLimitRuleRegistry ruleRegistry,
			KeyResolver keyResolver,
			RateLimiterProperties properties,
			MeterRegistry meterRegistry) {
		this.rateLimiter = rateLimiter;
		this.ruleRegistry = ruleRegistry;
		this.keyResolver = keyResolver;
		this.properties = properties;
		this.metrics = new RateLimiterMetrics(meterRegistry);
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
			throws IOException {
		RateLimitRule rule = ruleRegistry.findMatch(request)
				.orElseThrow(() -> new IllegalStateException("No rate-limit rule matched the request"));
		String clientKey = keyResolver.resolve(request);
		RateLimitDecision decision;
		String outcome = "error";
		Timer.Sample sample = metrics.startCheck();
		try {
			decision = rateLimiter.tryConsume(new RateLimitRequest(
					rule.id() + ":" + clientKey, rule.policy(), rule.cost()));
			outcome = decision.allowed() ? "allowed" : "denied";
		}
		catch (RedisConnectionFailureException | QueryTimeoutException exception) {
			metrics.recordBackendFailure(rule.id(), exception, properties.failureMode());
			LOGGER.warn("Rate-limit backend unavailable for rule '{}'", rule.id(), exception);
			if (properties.failureMode() == RateLimiterProperties.FailureMode.FAIL_OPEN) {
				return true;
			}
			return writeProblem(response, HttpStatus.SERVICE_UNAVAILABLE,
					"Service Unavailable", "Rate-limit service is temporarily unavailable.");
		}
		finally {
			metrics.recordCheck(sample, rule.id(), outcome);
		}

		if (decision.allowed()) {
			return true;
		}

		long retryAfterSeconds = ceilSeconds(decision.retryAfter());
		long jitterSeconds = ThreadLocalRandom.current().nextLong(MAX_RETRY_JITTER_SECONDS + 1);
		response.setHeader("Retry-After", Long.toString(Math.addExact(retryAfterSeconds, jitterSeconds)));
		response.setHeader("Cache-Control", "no-store");
		return writeProblem(response, HttpStatus.TOO_MANY_REQUESTS,
				"Too Many Requests", "The request exceeds the configured rate limit.");
	}

	private static long ceilSeconds(Duration duration) {
		long seconds = duration.getSeconds();
		return duration.getNano() == 0 ? seconds : Math.addExact(seconds, 1);
	}

	private static boolean writeProblem(
			HttpServletResponse response,
			HttpStatus status,
			String title,
			String detail) throws IOException {
		response.setStatus(status.value());
		response.setContentType("application/problem+json");
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setHeader("Cache-Control", "no-store");
		response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":"
				+ status.value() + ",\"detail\":\"" + detail + "\"}");
		return false;
	}
}
