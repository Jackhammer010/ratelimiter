package io.jackhammer010.ratelimiter.web;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.dao.QueryTimeoutException;

final class RateLimiterMetrics {

	private final MeterRegistry meterRegistry;

	RateLimiterMetrics(MeterRegistry meterRegistry) {
		this.meterRegistry = meterRegistry;
	}

	Timer.Sample startCheck() {
		return Timer.start(meterRegistry);
	}

	void recordCheck(Timer.Sample sample, String ruleId, String outcome) {
		meterRegistry.counter("rate_limiter.checks", "rule", ruleId, "outcome", outcome).increment();
		sample.stop(meterRegistry.timer("rate_limiter.check.duration", "rule", ruleId, "outcome", outcome));
	}

	void recordBackendFailure(
			String ruleId,
			RuntimeException exception,
			RateLimiterProperties.FailureMode failureMode) {
		String failureType = exception instanceof QueryTimeoutException ? "timeout" : "connection";
		String mode = failureMode == RateLimiterProperties.FailureMode.FAIL_OPEN ? "fail_open" : "fail_closed";
		Counter.builder("rate_limiter.backend.errors")
				.tag("rule", ruleId)
				.tag("failure", failureType)
				.tag("mode", mode)
				.register(meterRegistry)
				.increment();
	}
}
