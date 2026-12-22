package io.jackhammer010.ratelimiter.web;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.springframework.web.util.pattern.PatternParseException;

import io.jackhammer010.ratelimiter.core.BucketPolicy;
import io.jackhammer010.ratelimiter.core.RateLimitRequest;

public final class RateLimitRuleRegistry {

	private final List<RateLimitRule> rules;

	public RateLimitRuleRegistry(RateLimiterProperties properties) {
		Set<String> ruleIds = new HashSet<>();
		List<RateLimitRule> configuredRules = new ArrayList<>();
		List<RateLimiterProperties.Rule> propertiesRules = properties.rules();

		for (int index = 0; index < propertiesRules.size(); index++) {
			RateLimiterProperties.Rule rule = propertiesRules.get(index);
			if (!ruleIds.add(rule.id())) {
				throw new IllegalStateException("Duplicate rate-limit rule id: " + rule.id());
			}

			PathPattern pathPattern;
			try {
				pathPattern = PathPatternParser.defaultInstance.parse(rule.path());
			}
			catch (PatternParseException exception) {
				throw new IllegalStateException("Invalid path pattern for rate-limit rule '" + rule.id() + "'",
						exception);
			}

			BucketPolicy policy = new BucketPolicy(
					rule.bucket().capacity(),
					rule.bucket().refill().tokens(),
					rule.bucket().refill().period());
			new RateLimitRequest(rule.id(), policy, rule.cost());
			configuredRules.add(new RateLimitRule(
					rule.id(), rule.methods(), pathPattern, policy, rule.cost(), index));
		}

		boolean hasCatchAll = configuredRules.stream()
				.anyMatch(rule -> rule.pathPattern().getPatternString().equals("/**") && rule.methods().isEmpty());
		if (!hasCatchAll) {
			throw new IllegalStateException("Rate-limit rules must include a /** catch-all with no method restriction");
		}
		this.rules = List.copyOf(configuredRules);
	}

	public Optional<RateLimitRule> findMatch(HttpServletRequest request) {
		String requestPath = request.getRequestURI();
		String contextPath = request.getContextPath();
		if (contextPath != null && !contextPath.isEmpty() && requestPath.startsWith(contextPath)) {
			requestPath = requestPath.substring(contextPath.length());
		}
		if (requestPath.isEmpty()) {
			requestPath = "/";
		}

		PathContainer path = PathContainer.parsePath(requestPath);
		RateLimitRule mostSpecific = null;
		for (RateLimitRule candidate : rules) {
			if (!candidate.matches(request.getMethod(), path)) {
				continue;
			}
			if (mostSpecific == null || isMoreSpecific(candidate, mostSpecific)) {
				mostSpecific = candidate;
			}
		}
		return Optional.ofNullable(mostSpecific);
	}

	private static boolean isMoreSpecific(RateLimitRule candidate, RateLimitRule current) {
		int pathSpecificity = PathPattern.SPECIFICITY_COMPARATOR
				.compare(candidate.pathPattern(), current.pathPattern());
		if (pathSpecificity != 0) {
			return pathSpecificity < 0;
		}

		int candidateMethodCount = candidate.methods().isEmpty() ? Integer.MAX_VALUE : candidate.methods().size();
		int currentMethodCount = current.methods().isEmpty() ? Integer.MAX_VALUE : current.methods().size();
		if (candidateMethodCount != currentMethodCount) {
			return candidateMethodCount < currentMethodCount;
		}
		return candidate.declarationOrder() < current.declarationOrder();
	}
}
