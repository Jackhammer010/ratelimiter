package io.jackhammer010.ratelimiter;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class RatelimiterApplicationTests {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void contextLoads() {
	}

	@Test
	void appliesSpecificRouteRuleAndReturnsOnlyRetryAfterWhenLimited() throws Exception {
		RequestPostProcessor remoteAddress = request -> {
			request.setRemoteAddr("198.51.100.10");
			return request;
		};

		mockMvc.perform(get("/api/demo").with(remoteAddress))
				.andExpect(status().isOk());
		mockMvc.perform(get("/api/demo").with(remoteAddress).header("X-Forwarded-For", "192.0.2.12"))
				.andExpect(status().isOk());
		MvcResult limited = mockMvc.perform(get("/api/demo").with(remoteAddress)
				.header("X-Forwarded-For", "192.0.2.99"))
				.andExpect(status().isTooManyRequests())
				.andReturn();

		long retryAfter = Long.parseLong(limited.getResponse().getHeader("Retry-After"));
		assertTrue(retryAfter >= 30 && retryAfter <= 31);
		assertTrue(limited.getResponse().getHeader("RateLimit") == null);
		assertTrue(limited.getResponse().getHeader("RateLimit-Reset") == null);
		assertTrue(limited.getResponse().getHeader("X-RateLimit-Remaining") == null);
	}

	@Test
	void catchAllRuleWithNoMethodsMatchesDifferentMethods() throws Exception {
		RequestPostProcessor remoteAddress = request -> {
			request.setRemoteAddr("198.51.100.11");
			return request;
		};

		mockMvc.perform(get("/api/other").with(remoteAddress))
				.andExpect(status().isOk());
		mockMvc.perform(post("/api/other").with(remoteAddress))
				.andExpect(status().isOk());
	}

	@Test
	void exposesRateLimiterMetricsThroughActuator() throws Exception {
		RequestPostProcessor remoteAddress = request -> {
			request.setRemoteAddr("198.51.100.12");
			return request;
		};

		mockMvc.perform(get("/api/other").with(remoteAddress))
				.andExpect(status().isOk());
		mockMvc.perform(get("/actuator/metrics/rate_limiter.checks").with(remoteAddress))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("rate_limiter.checks"));
	}
}
