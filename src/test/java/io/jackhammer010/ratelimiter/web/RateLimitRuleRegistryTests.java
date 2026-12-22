package io.jackhammer010.ratelimiter.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.RequestMethod;

class RateLimitRuleRegistryTests {

	@Test
	void choosesTheMostSpecificPathBeforeTheCatchAll() {
		RateLimitRuleRegistry registry = registry(List.of(
				rule("broad", Set.of(), "/api/**"),
				rule("specific", Set.of(RequestMethod.GET), "/api/items"),
				rule("catch-all", Set.of(), "/**")));

		assertEquals("specific", registry.findMatch(request("GET", "/api/items")).orElseThrow().id());
	}

	@Test
	void preservesYamlOrderForEquallySpecificRules() {
		RateLimitRuleRegistry registry = registry(List.of(
				rule("first", Set.of(RequestMethod.GET), "/api/items"),
				rule("second", Set.of(RequestMethod.GET), "/api/items"),
				rule("catch-all", Set.of(), "/**")));

		assertEquals("first", registry.findMatch(request("GET", "/api/items")).orElseThrow().id());
	}

	@Test
	void prefersMethodSpecificRuleWhenPathSpecificityIsEqual() {
		RateLimitRuleRegistry registry = registry(List.of(
				rule("all-methods", Set.of(), "/api/items"),
				rule("get-only", Set.of(RequestMethod.GET), "/api/items"),
				rule("catch-all", Set.of(), "/**")));

		assertEquals("get-only", registry.findMatch(request("GET", "/api/items")).orElseThrow().id());
		assertEquals("all-methods", registry.findMatch(request("POST", "/api/items")).orElseThrow().id());
	}

	@Test
	void requiresAnUnrestrictedCatchAllRule() {
		assertThrows(IllegalStateException.class,
				() -> registry(List.of(rule("only-api", Set.of(), "/api/**"))));
		assertThrows(IllegalStateException.class,
				() -> registry(List.of(rule("restricted-catch-all", Set.of(RequestMethod.GET), "/**"))));
	}

	@Test
	void rejectsDuplicateRuleIds() {
		assertThrows(IllegalStateException.class,
				() -> registry(List.of(
						rule("duplicate", Set.of(), "/api/**"),
						rule("duplicate", Set.of(), "/**"))));
	}

	private static RateLimitRuleRegistry registry(List<RateLimiterProperties.Rule> rules) {
		return new RateLimitRuleRegistry(
				new RateLimiterProperties(rules, RateLimiterProperties.FailureMode.FAIL_CLOSED));
	}

	private static RateLimiterProperties.Rule rule(String id, Set<RequestMethod> methods, String path) {
		return new RateLimiterProperties.Rule(
				id,
				methods,
				path,
				new RateLimiterProperties.Bucket(10, new RateLimiterProperties.Refill(10, Duration.ofMinutes(1))),
				1L);
	}

	private static MockHttpServletRequest request(String method, String path) {
		return new MockHttpServletRequest(method, path);
	}
}
