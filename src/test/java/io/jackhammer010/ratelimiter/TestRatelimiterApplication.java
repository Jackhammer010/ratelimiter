package io.jackhammer010.ratelimiter;

import org.springframework.boot.SpringApplication;

public class TestRatelimiterApplication {

	public static void main(String[] args) {
		SpringApplication.from(RatelimiterApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
