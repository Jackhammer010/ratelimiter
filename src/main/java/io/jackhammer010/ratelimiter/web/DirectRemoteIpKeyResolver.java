package io.jackhammer010.ratelimiter.web;

import java.util.Objects;

import jakarta.servlet.http.HttpServletRequest;

public final class DirectRemoteIpKeyResolver implements KeyResolver {

	@Override
	public String resolve(HttpServletRequest request) {
		Objects.requireNonNull(request, "request must not be null");
		String remoteAddress = request.getRemoteAddr();
		if (remoteAddress == null || remoteAddress.isBlank()) {
			throw new IllegalStateException("The HTTP request does not provide a remote address");
		}
		return remoteAddress;
	}
}
