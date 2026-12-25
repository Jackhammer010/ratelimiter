# Redis-backed Rate Limiter for Spring MVC

[![CI](https://github.com/Jackhammer010/ratelimiter/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Jackhammer010/ratelimiter/actions/workflows/ci.yml)

A distributed token-bucket rate limiter for Spring MVC applications. It uses Redis and an atomic Lua script to enforce YAML-defined policies across application instances, with explicit behavior for Redis outages and observable decisions through Micrometer.

## What this project demonstrates

- **Atomic distributed enforcement:** Redis executes refill and token consumption as one Lua operation, using Redis server time.
- **Testable core:** a `RateLimiter` contract separates the algorithm from Spring MVC and Redis; the in-memory implementation is a reference backend.
- **Predictable policy matching:** YAML rules are validated at startup and selected by path specificity, method specificity, then declaration order.
- **Explicit failure behavior:** Redis failures either fail closed with HTTP 503 or fail open, according to configuration.
- **Operational visibility:** Micrometer records check outcomes, evaluation time, and handled Redis failures without using client identity or request path as metric tags.

## Architecture

```mermaid
flowchart LR
    Request[HTTP request] --> Interceptor[Spring MVC interceptor]
    Interceptor --> Registry[YAML rule registry]
    Interceptor --> Resolver[Direct remote IP resolver]
    Registry --> Limiter[RateLimiter contract]
    Resolver --> Limiter
    Limiter --> Redis[Redis adapter<br/>atomic Lua + Redis TIME]
    Limiter -. reference backend .-> Memory[In-memory adapter<br/>single process]
    Interceptor -->|allowed| Controller[Controller]
    Interceptor -->|denied| TooMany[429 + Retry-After]
    Interceptor -->|Redis unavailable, fail-closed| Unavailable[503]
```

The Redis backend shares bucket state across application instances that use the same Redis deployment, rule ID, and client identity. The in-memory backend is process-local and is not a distributed substitute.

## Try the demo

### Requirements

- Java 21
- Docker with Docker Compose

### Start Redis and the application

```shell
docker compose up -d redis
```

On macOS/Linux:

```shell
./mvnw spring-boot:run
```

On Windows PowerShell:

```powershell
.\mvnw.cmd spring-boot:run
```

The demo `GET /api/demo` rule starts with two tokens and refills at two tokens per minute:

```shell
curl -i http://localhost:8080/api/demo
curl -i http://localhost:8080/api/demo
curl -i http://localhost:8080/api/demo
```

With a fresh bucket, the first two requests should pass. The next request is rate limited:

```http
HTTP/1.1 429
Retry-After: <seconds>
Cache-Control: no-store
Content-Type: application/problem+json
```

`Retry-After` is rounded up to whole seconds and includes up to one second of random jitter. `GET /api/other` and `POST /api/other` demonstrate the catch-all rule.

## Configure policies

Rules live under `rate-limiter.rules` in `src/main/resources/application.yml`. This is the demo configuration:

```yaml
rate-limiter:
  failure-mode: fail-closed
  rules:
    - id: demo-read
      methods: [GET]
      path: /api/demo
      bucket:
        capacity: 2
        refill:
          tokens: 2
          period: 1m
    - id: catch-all
      path: /**
      bucket:
        capacity: 100
        refill:
          tokens: 100
          period: 1m
```

Each bucket starts full and refills smoothly over time. A request costs one token by default; a rule can set a different positive `cost`.

Rule selection uses the most-specific matching path. If path specificity ties, the rule with the narrower explicit method set wins; remaining ties use YAML declaration order. Omitting `methods` matches every method. An unrestricted `/**` catch-all is required.

## HTTP and failure behavior

| Condition | Behavior |
| --- | --- |
| Request allowed | Continues to the controller; no rate-limit headers are added |
| Request denied | HTTP 429 with generic problem JSON and `Retry-After` |
| Redis unavailable, `fail-closed` | HTTP 503 with a generic response |
| Redis unavailable, `fail-open` | Request continues; a warning is logged |

The Redis command timeout defaults to 250 ms and can be changed with standard Spring configuration, for example `SPRING_DATA_REDIS_TIMEOUT=500ms`. This is a configurable starting point, not a measured SLA.

## Metrics

Actuator exposes `health` and `metrics` for local inspection. Both management endpoints are excluded from rate-limit enforcement. Example endpoints:

- `GET /actuator/metrics/rate_limiter.checks`
- `GET /actuator/metrics/rate_limiter.check.duration`
- `GET /actuator/metrics/rate_limiter.backend.errors`

Checks are tagged by configured rule ID and outcome (`allowed`, `denied`, or `error`). Backend errors are tagged by failure type and fail-open/fail-closed mode. Client identities, request paths, and exception messages are not metric tags.

The demo exposes these Actuator endpoints without authentication. **Restrict or secure management endpoints before deploying the application.**

## Verify

Run the complete Maven verification suite:

```shell
./mvnw --batch-mode clean verify
```

On Windows PowerShell:

```powershell
.\mvnw.cmd clean verify
```

Redis integration tests use Testcontainers and require Docker. GitHub Actions runs verification for pull requests targeting `main`; it can also be started manually with a branch selection. There is no `push` event trigger, though a push that updates an open PR runs CI through the pull-request trigger.

## Scope and limitations

- Client identity uses `HttpServletRequest.getRemoteAddr()`. Forwarded headers are ignored; proxy-aware identity and IPv6 grouping are not implemented.
- Redis key names use a SHA-256 digest of the bucket identity rather than the raw value. This is not encryption or anonymization; low-entropy identities may be guessed.
- Requests without a mapped Spring MVC handler, such as unresolved 404s, are outside interceptor enforcement.
- The in-memory implementation is single-process and retains bucket entries for the lifetime of the process.

See [the design document](docs/rate-limiter-design.md) for algorithm details, trade-offs, and additional implementation notes.
