# Rate Limiter: Design and Decisions

## Project status

The first usable version is implemented: a framework-independent token-bucket contract, in-memory reference implementation, Redis-backed implementation, YAML policy configuration, Spring MVC enforcement, demo endpoints, Actuator metrics, and automated verification.

The project is a single-module Spring Boot application with clear boundaries between the token-bucket core, Redis backend, and MVC integration. It demonstrates distributed enforcement alongside practical concerns such as configuration validation, failure handling, observability, and integration testing.

## Goals and scope

### Goals

- Enforce per-client, per-rule limits across application instances sharing Redis.
- Make Redis refill and token consumption atomic.
- Keep the token-bucket contract testable independently of Spring MVC and Redis.
- Configure route policies through validated application YAML.
- Define explicit HTTP behavior for denials and handled Redis connection/timeout failures.
- Record useful operational metrics without high-cardinality or sensitive metric labels.

### Out of scope

- Authentication, API-key issuance, or identity management.
- Trusting forwarded client headers without explicit trusted-proxy configuration.
- Additional algorithms such as sliding windows.
- A distributed policy control plane or general-purpose policy language.
- A published, auto-configuring Spring Boot starter.
- Strict fairness or ordering between concurrent requests.

## Architecture

The application is organized as one Maven module with distinct core, Redis, and web integration packages:

1. The MVC interceptor selects a configured rule for a mapped handler request.
2. A `KeyResolver` obtains the client identity; the current implementation uses the servlet remote address.
3. The `RateLimiter` contract evaluates a composite rule/client key and returns a typed decision.
4. The Redis implementation uses one Lua script to refill, consume, and persist bucket state atomically.
5. The interceptor allows the request through, returns HTTP 429 on denial, or applies the configured policy for a handled Redis failure.
6. Micrometer records the decision and evaluation duration at the MVC boundary.

The in-memory implementation follows the same core contract. It is a single-process reference and test backend, not a distributed alternative to Redis.

## Token-bucket semantics

Each bucket has a capacity, a refill amount and period, and a per-request token cost. The bucket starts full. Tokens refill smoothly in proportion to elapsed time, capped at capacity. A request is allowed and deducted when the available balance covers its cost; otherwise it is denied without taking the balance below zero. The request cost defaults to one and cannot exceed capacity.

The implementation limits capacity and refill amount to `2^53` so integer quantities remain exactly representable in the floating-point refill calculation. Decisions contain the allow/deny result, whole remaining tokens (fractional tokens rounded down), retry duration, and time to full reset. Reset timing is internal and is not exposed to HTTP clients. An allowed decision has zero retry duration; denied wait time is rounded up to the implementation's time precision.

### Redis backend

- Uses Redis `TIME`, rather than application-node clocks, for refill calculations.
- Executes refill, deduction, and persistence in one atomic Lua operation.
- Stores fractional token balance, last-refill time, and a policy fingerprint in one hash key.
- Builds bucket identity from the stable rule ID and client identity, preventing unrelated rules from sharing a bucket.
- Uses a SHA-256 digest of the composite identity in Redis key names. This avoids storing the raw identity in the key name, but it is not encryption or anonymization; low-entropy identities may be guessed.
- Uses microsecond time precision. The configured refill period is rounded up to microseconds, and denied retry duration is rounded up to that precision.
- Expires inactive bucket keys after the time required to refill to capacity plus a one-second safety margin.

### In-memory backend

The in-memory implementation is thread-safe within one process and uses a monotonic clock. A bucket key identifies one stable policy; reusing a key with a different policy is rejected instead of silently resetting its quota. Entries are retained for the process lifetime.

## Policy matching and identity

Rules are defined under `rate-limiter.rules` in application YAML. Each rule has a stable ID, Spring path pattern, optional HTTP method set, bucket capacity, refill amount and period, and optional request cost. Configuration is validated at startup.

Rule selection is deterministic:

1. The most-specific matching path wins.
2. If path specificity ties, a narrower explicit method set wins.
3. If specificity still ties, the first rule in YAML declaration order wins.

Omitting `methods` matches every HTTP method. Startup requires an unrestricted `/**` catch-all.

The current resolver uses `HttpServletRequest.getRemoteAddr()` directly. `X-Forwarded-For` and other forwarded headers are ignored. Proxy-aware identity requires a separately designed trusted-proxy boundary; IPv6 grouping also remains a deployment decision. The bucket key combines the selected rule ID with the resolved client identity.

## HTTP behavior

| Situation | Behavior |
| --- | --- |
| Request allowed | Continues to the handler without rate-limit headers |
| Request denied | HTTP 429 with generic problem JSON, `Retry-After`, and `Cache-Control: no-store` |
| Redis connection/command timeout with fail-closed | HTTP 503 with a generic response |
| Redis connection/command timeout with fail-open | Request continues and a warning is logged |

`Retry-After` is the calculated minimum wait rounded up to whole seconds, plus random jitter from zero to one second. No `RateLimit-*` or `X-RateLimit-*` quota/reset headers are emitted.

Redis failure mode is configurable and defaults to `fail-closed`. The Spring Redis command timeout is configurable through `spring.data.redis.timeout`, with a demo default of 250 ms. This is an engineering starting point, not a measured SLA; deployments should tune it against their request deadlines and observed Redis latency.

Enforcement runs in the Spring MVC interceptor for mapped handlers. Requests without a mapped handler, including unresolved 404s, are outside this enforcement path.

## Metrics and management endpoints

Metrics are recorded at the MVC boundary:

- `rate_limiter.checks`: check count by configured rule and outcome (`allowed`, `denied`, or `error`).
- `rate_limiter.check.duration`: check duration by configured rule and outcome.
- `rate_limiter.backend.errors`: handled Redis connection/timeout failures by rule, failure type, and configured failure mode.

Client identities, request paths, and exception messages are not metric labels. Actuator exposes `health` and `metrics` for inspection; these management endpoints are excluded from rate-limit enforcement. The demo configuration does not authenticate Actuator endpoints, so deployments must secure or restrict them.

## Verification and automation

The test suite covers:

- In-memory bucket initialization, refill, exhaustion, and time boundaries.
- Redis behavior including atomic consumption, refill, expiry, policy mismatch, and concurrent requests, using Testcontainers.
- MVC policy matching, key resolution, denial responses, failure modes, metric recording, and Actuator metric access.

Run the complete suite with `./mvnw clean verify` (or `.\mvnw.cmd clean verify` on Windows). Docker is required for Redis integration tests.

GitHub Actions runs verification for pull requests targeting `main` and supports manual dispatch with branch selection. There is no `push` event trigger. The workflow compiles and tests; it does not publish or deploy the application.

## Current limitations and future evaluation

- Direct-IP identity is not sufficient for all proxy, NAT, or IPv6 deployment scenarios.
- Unmapped requests such as unresolved 404s are not rate limited by the MVC interceptor.
- In-memory buckets are process-local and are retained until the process exits.
- Redis key hashing is not encryption or identity anonymization.
- No reproducible performance benchmark has been added yet; performance claims should wait for measured results and documented methodology.
- A reusable Spring Boot starter, trusted-proxy or API-key identity, and further operational hardening should be considered only against concrete deployment requirements.

## Decisions for the current version

- One Maven module with separable core, Redis, and web integration packages.
- Smooth-refill token bucket; Redis Lua plus Redis server time for distributed enforcement.
- YAML route rules with most-specific path, then narrower method set, then declaration order; unrestricted `/**` fallback required.
- Direct remote IP identity; forwarded headers are not trusted.
- Configurable fail-open/fail-closed Redis behavior, defaulting to fail-closed and HTTP 503 for handled backend connection/timeouts.
- HTTP 429 includes `Retry-After` with up to one second of jitter and no quota/reset headers.
- Configurable Spring Redis timeout, with a 250 ms demo default.
- Micrometer metrics with bounded labels that exclude client identity and request path.
