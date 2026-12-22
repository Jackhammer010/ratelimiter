package io.jackhammer010.ratelimiter.core.redis;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import io.jackhammer010.ratelimiter.core.BucketPolicy;
import io.jackhammer010.ratelimiter.core.RateLimitDecision;
import io.jackhammer010.ratelimiter.core.RateLimitRequest;
import io.jackhammer010.ratelimiter.core.RateLimiter;

public final class RedisTokenBucketRateLimiter implements RateLimiter {

	private static final long NANOS_PER_MICRO = 1_000;
	private static final long MICROS_PER_MILLI = 1_000;
	private static final long MICROS_PER_SECOND = 1_000_000;
	private static final long TTL_SAFETY_MARGIN_MILLIS = 1_000;
	private static final BigInteger MAX_EXACT_LUA_INTEGER = BigInteger.ONE.shiftLeft(53);

	private static final RedisScript<String> TOKEN_BUCKET_SCRIPT = createScript();

	private final StringRedisTemplate redisTemplate;

	public RedisTokenBucketRateLimiter(StringRedisTemplate redisTemplate) {
		this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
	}

	@Override
	public RateLimitDecision tryConsume(RateLimitRequest request) {
		Objects.requireNonNull(request, "request must not be null");

		BucketPolicy policy = request.policy();
		long refillPeriodMicros = ceilDiv(policy.refillPeriod().toNanos(), NANOS_PER_MICRO);
		long ttlMillis = ttlMillis(policy, refillPeriodMicros);
		String policyFingerprint = policy.capacity() + ":" + policy.refillTokens() + ":"
				+ policy.refillPeriod().toNanos();
		String response = redisTemplate.execute(TOKEN_BUCKET_SCRIPT,
				List.of(redisKey(request.key())),
				Long.toString(request.cost()),
				Long.toString(policy.capacity()),
				Long.toString(policy.refillTokens()),
				Long.toString(refillPeriodMicros),
				policyFingerprint,
				Long.toString(ttlMillis));

		if (response == null) {
			throw new IllegalStateException("Redis token bucket script returned no result");
		}
		if ("POLICY_MISMATCH".equals(response)) {
			throw new IllegalArgumentException("A bucket key cannot be reused with a different policy");
		}

		String[] fields = response.split(":", -1);
		if (fields.length != 4) {
			throw new IllegalStateException("Redis token bucket script returned an invalid result");
		}

		try {
			boolean allowed = switch (fields[0]) {
				case "1" -> true;
				case "0" -> false;
				default -> throw new IllegalStateException("Redis token bucket script returned an invalid status");
			};
			long remainingTokens = Long.parseLong(fields[1]);
			long retryAfterMicros = Long.parseLong(fields[2]);
			long resetAfterMicros = Long.parseLong(fields[3]);
			Duration retryAfter = allowed
					? Duration.ZERO
					: Duration.ofSeconds(retryAfterMicros / MICROS_PER_SECOND,
							(retryAfterMicros % MICROS_PER_SECOND) * NANOS_PER_MICRO);
			Duration resetAfter = Duration.ofSeconds(resetAfterMicros / MICROS_PER_SECOND,
					(resetAfterMicros % MICROS_PER_SECOND) * NANOS_PER_MICRO);
			return new RateLimitDecision(allowed, remainingTokens, retryAfter, resetAfter);
		}
		catch (NumberFormatException exception) {
			throw new IllegalStateException("Redis token bucket script returned an invalid result", exception);
		}
	}

	private static RedisScript<String> createScript() {
		DefaultRedisScript<String> script = new DefaultRedisScript<>();
		script.setLocation(new ClassPathResource("io/jackhammer010/ratelimiter/core/redis/token_bucket.lua"));
		script.setResultType(String.class);
		return script;
	}

	static String redisKey(String bucketKey) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(bucketKey.getBytes(StandardCharsets.UTF_8));
			return "ratelimiter:" + HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available", exception);
		}
	}

	private static long ttlMillis(BucketPolicy policy, long refillPeriodMicros) {
		BigInteger refillTimeMicros = ceilDiv(
				BigInteger.valueOf(policy.capacity()).multiply(BigInteger.valueOf(refillPeriodMicros)),
				BigInteger.valueOf(policy.refillTokens()));
		if (refillTimeMicros.compareTo(MAX_EXACT_LUA_INTEGER) > 0) {
			throw new IllegalArgumentException("The time to refill this bucket exceeds Redis Lua's exact range");
		}

		BigInteger ttlMillis = ceilDiv(refillTimeMicros, BigInteger.valueOf(MICROS_PER_MILLI))
				.add(BigInteger.valueOf(TTL_SAFETY_MARGIN_MILLIS));
		if (ttlMillis.compareTo(MAX_EXACT_LUA_INTEGER) > 0) {
			throw new IllegalArgumentException("The bucket expiration exceeds Redis Lua's exact range");
		}
		return ttlMillis.longValueExact();
	}

	private static long ceilDiv(long dividend, long divisor) {
		long quotient = dividend / divisor;
		return dividend % divisor == 0 ? quotient : quotient + 1;
	}

	private static BigInteger ceilDiv(BigInteger dividend, BigInteger divisor) {
		return dividend.add(divisor).subtract(BigInteger.ONE).divide(divisor);
	}
}
