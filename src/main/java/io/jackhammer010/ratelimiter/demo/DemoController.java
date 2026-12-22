package io.jackhammer010.ratelimiter.demo;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class DemoController {

	@GetMapping("/api/demo")
	public Map<String, String> getDemo() {
		return Map.of("message", "The request passed the rate limiter.");
	}

	@GetMapping("/api/other")
	public Map<String, String> getOther() {
		return Map.of("message", "This route uses the catch-all rate limit.");
	}

	@PostMapping("/api/other")
	public Map<String, String> postOther() {
		return Map.of("message", "This route uses the catch-all rate limit.");
	}
}
