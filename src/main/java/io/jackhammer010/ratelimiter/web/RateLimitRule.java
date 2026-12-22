package io.jackhammer010.ratelimiter.web;

import java.util.Set;

import org.springframework.http.server.PathContainer;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.util.pattern.PathPattern;

import io.jackhammer010.ratelimiter.core.BucketPolicy;

record RateLimitRule(
		String id,
		Set<RequestMethod> methods,
		PathPattern pathPattern,
		BucketPolicy policy,
		long cost,
		int declarationOrder) {

	boolean matches(String method, PathContainer path) {
		return (methods.isEmpty() || methods.stream().anyMatch(allowedMethod -> allowedMethod.name().equals(method)))
				&& pathPattern.matches(path);
	}
}
