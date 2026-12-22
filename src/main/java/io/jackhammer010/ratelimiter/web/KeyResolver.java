package io.jackhammer010.ratelimiter.web;

import jakarta.servlet.http.HttpServletRequest;

@FunctionalInterface
public interface KeyResolver {

	String resolve(HttpServletRequest request);
}
