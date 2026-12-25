package io.jackhammer010.ratelimiter.web;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import io.jackhammer010.ratelimiter.core.RateLimiter;
import io.jackhammer010.ratelimiter.core.redis.RedisTokenBucketRateLimiter;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RateLimiterProperties.class)
public class RateLimiterWebConfiguration {

	@Bean
	@ConditionalOnMissingBean(RateLimiter.class)
	RateLimiter redisTokenBucketRateLimiter(StringRedisTemplate redisTemplate) {
		return new RedisTokenBucketRateLimiter(redisTemplate);
	}

	@Bean
	RateLimitRuleRegistry rateLimitRuleRegistry(RateLimiterProperties properties) {
		return new RateLimitRuleRegistry(properties);
	}

	@Bean
	KeyResolver keyResolver() {
		return new DirectRemoteIpKeyResolver();
	}

	@Bean
	RateLimitInterceptor rateLimitInterceptor(
			RateLimiter rateLimiter,
			RateLimitRuleRegistry ruleRegistry,
			KeyResolver keyResolver,
			RateLimiterProperties properties,
			MeterRegistry meterRegistry) {
		return new RateLimitInterceptor(rateLimiter, ruleRegistry, keyResolver, properties, meterRegistry);
	}

	@Bean
	WebMvcConfigurer rateLimitMvcConfigurer(RateLimitInterceptor interceptor) {
		return new WebMvcConfigurer() {
			@Override
			public void addInterceptors(InterceptorRegistry registry) {
				registry.addInterceptor(interceptor)
						.addPathPatterns("/**")
						.excludePathPatterns("/actuator/**");
			}
		};
	}
}
