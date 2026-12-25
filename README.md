# Rate Limiter

A Spring MVC rate limiter using Redis-backed token buckets and atomic Lua execution.

## Behavior

- Rules are configured in `src/main/resources/application.yml` by HTTP method and Spring path pattern.
- The most-specific path and method rule wins. Equal-specificity matches use YAML declaration order.
- An unrestricted `/**` catch-all rule is required; omitting `methods` means all HTTP methods.
- Client identity uses the direct servlet remote address. Forwarded headers are ignored.
- Allowed requests have no rate-limit headers. Denied requests receive HTTP 429 with a generic problem response and `Retry-After` (minimum retry duration rounded up to seconds, plus up to one second of jitter).
- Redis failures return HTTP 503 by default. Set `rate-limiter.failure-mode` to `fail-open` to allow requests when Redis is unavailable.
- Redis command timeout defaults to 250 ms via `spring.data.redis.timeout`; override it with standard Spring configuration, for example `SPRING_DATA_REDIS_TIMEOUT=500ms`.
- Actuator exposes `health` and `metrics`, which are excluded from rate-limit enforcement. Rate-limiter metrics include check counts by configured rule and outcome, check duration, and Redis failure counts by failure type and failure mode. Client identities and request paths are never metric tags.

For local inspection, query `GET /actuator/metrics/rate_limiter.checks` or `GET /actuator/metrics/rate_limiter.backend.errors`. The metrics endpoint is exposed for this demo; restrict or secure Actuator endpoints before deploying the application.

The sample API includes `GET /api/demo` and `/api/other`.

## Run

Start Redis and the application:

```powershell
docker compose up -d redis
.\mvnw.cmd spring-boot:run
```

## Test

```powershell
.\mvnw.cmd clean verify
```

Testcontainers integration tests require Docker.

## Continuous integration

GitHub Actions runs `clean verify` on pull requests targeting `main`. You can also run it manually from the Actions tab and select a branch. The workflow does not run on push events.
