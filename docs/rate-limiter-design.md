# Rate Limiter Design (Draft)

## Status

Approved baseline. Core, in-memory, Redis, YAML, and Spring MVC integration are in place.

## Goal

Build a production-minded, Redis-backed token-bucket rate limiter for inbound Spring MVC requests. Start in the existing single Maven module with a small demo API; keep the design separable enough to extract a reusable starter later, once the API and integration boundaries have settled.

## Goals

- Enforce per-client, per-rule request limits across application instances.
- Make each Redis token-bucket operation atomic.
- Return HTTP 429 with `Retry-After` when a configured limit is exceeded; do not expose quota/reset details to clients.
- Allow rules and client-key resolution to be configured without coupling the algorithm to HTTP.
- Keep core algorithm behavior unit-testable without Redis or Docker.

## Non-goals for the first iteration

- Authentication, API-key issuance, or identity management.
- Multiple rate-limiting algorithms; sliding window is a later comparison.
- Splitting the project into multiple Maven modules.
- A general-purpose policy language or distributed configuration service.
- Guaranteeing fairness or strict ordering between concurrent requests.

## Proposed structure and request flow

Keep the current project as one module. Separate responsibilities in packages rather than creating modules:

1. A Spring MVC integration identifies the matched route and its YAML-configured rate-limit rule.
2. A `KeyResolver` derives the client identity from the request. The first resolver uses the servlet request's remote address only.
3. A `RateLimiter` evaluates the rule and identity, returning a typed decision.
4. The Redis implementation executes one Lua script to refill, consume, and persist bucket state atomically.
5. The MVC integration continues the request when allowed, or returns HTTP 429 with `Retry-After` when denied.

The in-memory implementation will exercise the same core contract and serve as the reference for algorithm tests; it is not the distributed production backend.

## Token-bucket semantics

Each bucket has a capacity and a refill rate. Tokens refill smoothly in proportion to elapsed time, capped at capacity. A request costs a configured positive number of tokens (initially one), and its cost cannot exceed bucket capacity. The bucket starts full when first created. The initial implementation limits capacity and refill amount to at most 2^53 tokens so integer token counts remain exactly representable in its floating-point refill calculation. On each check:

- Refill according to elapsed time, capped at capacity.
- Allow and deduct the request cost if enough tokens are available.
- Otherwise deny without taking the bucket below zero.
- Return the decision, whole remaining tokens (fractional tokens are rounded down for reporting), time until enough tokens are available, and time until the bucket is full. `resetAfter` is internal and is not sent to clients. Round a denied request's wait up to the nearest nanosecond; an allowed request has a zero retry duration.

The Redis implementation must use Redis server time, not application-node clocks. The refill calculation and token deduction must be atomic in Lua. Store the fractional token count, last-refill timestamp, and policy fingerprint in one hash key. The request key must be a composite of the stable rule identifier and client identity so different rules cannot share a bucket accidentally. The adapter stores a SHA-256 digest of that composite key instead of its raw value in Redis key names; this avoids verbatim exposure but is not encryption, and low-entropy identities may be guessed. Use Redis `TIME` with microsecond precision, rounding the configured refill period up to microseconds (making the effective period up to one microsecond longer) and denied retry time up to a microsecond. Expire inactive bucket keys after the time needed to refill to capacity plus a one-second safety margin.

The in-memory implementation is thread-safe within one process and uses a monotonic clock. A bucket key must identify one stable policy; reusing a key with a different policy is rejected rather than silently resetting its quota. This reference implementation is not distributed and retains bucket entries for the process lifetime.

## Rules and keys

Rules are expressed in application YAML and selected by HTTP method and Spring path pattern. The most-specific path wins; for equal path specificity, a narrower explicit method set wins. If specificity is still tied, the first rule in YAML order wins. A `/**` catch-all with no method restriction is required at startup; omitted methods match every method. Each rule contains a stable identifier, bucket capacity, refill amount and period, and optional request cost (default one). Requests without a mapped Spring handler are outside interceptor enforcement.

Keep key resolution behind an interface. Initial resolver candidates:

- Client IP, derived from the servlet request's remote address. This is the initial default.
- API key, read from a configured header (identity extraction only; not authentication).

Do not trust `X-Forwarded-For` or similar headers in the first version. Add forwarded-header support only with explicit trusted-proxy configuration. IPv6 grouping policy and trusted-proxy configuration need review before the IP resolver is considered production-ready. Redis keys should include a stable rule identifier and a namespaced client identity; use Redis Cluster hash tags if a future operation needs related keys to share a slot.

## HTTP behavior

- The first resolver uses `HttpServletRequest.getRemoteAddr()` only; forwarded headers are ignored.
- The bucket key combines the stable rule ID and resolved client IP.
- Allowed requests proceed without rate-limit headers.
- Denied requests receive HTTP 429 with a generic problem response and `Retry-After`. The header is the calculated minimum wait rounded up to whole seconds, plus random jitter from zero to one second. No `RateLimit-*` or `X-RateLimit-*` quota/reset headers are sent.
- Redis unavailability under fail-closed returns HTTP 503 with a generic response; fail-open allows the request. Backend exceptions are logged without including Redis details in the response.

## Redis availability

Redis failures must not be silently treated as successful rate-limit checks. Provide a configurable fail-open/fail-closed policy, defaulting to fail-closed, and make failures observable. The Spring Redis command timeout defaults to 250 ms via `spring.data.redis.timeout` and is configurable through standard Spring configuration. This is an initial engineering default, not a measured SLA; deployments should tune it against their request deadline and Redis latency. Add a circuit breaker only if the initial timeout and policy boundary prove insufficient; Resilience4j can be evaluated later.

## Metrics

The MVC integration records rate-limit check counts by configured rule and outcome (`allowed`, `denied`, or `error`), check duration, and handled Redis failures by failure type and fail-open/fail-closed mode. Client identities, request paths, and exception messages are not metric labels. Actuator exposes the `health` and `metrics` endpoints for local inspection; these management endpoints are excluded from rate-limit enforcement and deployments must secure or restrict them according to their environment.

## Verification

- Unit tests for the in-memory bucket: initial capacity, refill, exhaustion, no negative tokens, and time-boundary behavior.
- Redis integration tests for atomic behavior, refill, expiry, and concurrent requests, using Testcontainers.
- MVC tests for rule matching, key resolution, allowed requests, 429/503 behavior, and `Retry-After`.
- Keep unit tests runnable without Docker. Run Testcontainers-backed tests in an environment with Docker, including CI.

## Phased delivery

1. Design, core contracts, in-memory bucket, Redis bucket, YAML rules, and MVC enforcement are implemented.
2. Next: add metrics, benchmarks, and further operational hardening incrementally.

## Decisions confirmed for the first version

- Default client identity: direct remote IP; do not trust forwarded headers initially.
- Rule attachment: YAML route matching.
- Rule matching: most-specific path, then most-specific method set, then first YAML declaration; require unrestricted `/**` fallback.
- Omitted rule methods match all methods.
- Redis outage handling: configurable fail-open/fail-closed, default fail-closed; fail-closed responds with 503.
- Client response: `Retry-After` on 429 only, with up to one second of jitter; no quota/reset headers.
- Redis command timeout: configurable Spring property, default 250 ms.
- First usable milestone: in-memory and Redis implementations plus a demo endpoint.
