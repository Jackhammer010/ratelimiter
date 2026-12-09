package io.jackhammer010.ratelimiter;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RatelimiterApplicationTests {

	@Test
	void contextLoads() {
	}

}
