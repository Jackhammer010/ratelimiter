package io.jackhammer010.ratelimiter.web;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestMethod;

@Validated
@ConfigurationProperties(prefix = "rate-limiter")
public record RateLimiterProperties(
		@NotEmpty List<@Valid Rule> rules,
		@NotNull FailureMode failureMode) {

	public RateLimiterProperties {
		rules = rules == null ? List.of() : List.copyOf(rules);
		failureMode = failureMode == null ? FailureMode.FAIL_CLOSED : failureMode;
	}

	public enum FailureMode {
		FAIL_OPEN,
		FAIL_CLOSED
	}

	public record Rule(
			@NotBlank @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]*") String id,
			Set<RequestMethod> methods,
			@NotBlank String path,
			@NotNull @Valid Bucket bucket,
			@Positive Long cost) {

		public Rule {
			methods = methods == null ? Set.of() : Set.copyOf(methods);
			cost = cost == null ? 1L : cost;
		}
	}

	public record Bucket(
			@Positive long capacity,
			@NotNull @Valid Refill refill) {
	}

	public record Refill(
			@Positive long tokens,
			@NotNull Duration period) {
	}
}
