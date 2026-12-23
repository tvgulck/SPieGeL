# 0118. Bind the management server to loopback, so the diagnostic and administration endpoints are not exposed publicly

- **Status:** Accepted (implemented in feature 090, branch `feature/090-admin-endpoints`)
- **Date:** 2026-12-23

## Context

NFR-SEC-08 requires that **diagnostic and administration endpoints are absent from production builds, or not exposed publicly**. The shipped default did neither: `application.yml` exposed `health`, `info` and `metrics` at `/admin` on the **main HTTP port** (default 8080), so every caller of the public host name could read them. That is precisely the fault class the landscape reviews flagged in the predecessors — Prez served its cache purge and cache content to anyone, ELDA served its control pages on the same application ([Prez review](../analysis/04-landscape/prez-code-review.md), [ELDA review](../analysis/04-landscape/elda-code-review.md)) — and SPieGeL must not repeat it. The exposure is not theoretical: the health endpoint names every configured data source and reports its status (NFR-OPS-04, `DataSourceHealthIndicator`), and the metrics endpoint carries operational detail such as the pool metrics of feature 071 (ADR 0099, NFR-OPS-05).

The forces at play:

- **Operations need the endpoints.** Health and readiness probes that really check the configured data sources (NFR-OPS-04) and metrics per tenant and data source (NFR-OPS-05) must remain available; removing the actuator from the build would take them away.
- **The default must be safe without operator action.** A deployment that changes no configuration must not publish its diagnostics.
- **The deployment sits behind a trusted reverse proxy** that terminates TLS and forwards the client address ([ADR 0022](0022-edge-concerns.md)); an operator may deliberately expose the management port to that proxy or to the platform's probes.
- **The change stays in the bootstrap configuration.** No new dependencies, and the web adapter's `SecurityConfig` — which authorises at the data, not at the URL (FR-AC-01) — is touched only if strictly necessary.

## Decision

1. **The management endpoints move to a separate management server that binds to loopback only**: `management.server.port: 8081` and `management.server.address: 127.0.0.1` in `application.yml`. The public port no longer serves `/admin` at all (it answers 404), and the endpoints are unreachable from the network **by construction** — not by a rule that a misconfiguration can silently disable. A separate port is required: Spring Boot applies `management.server.address` only when the management server has its own port.
2. **Health, info and metrics stay exposed on the management server, probes included** — `http://127.0.0.1:8081/admin/health` with `/liveness` and `/readiness`, `/admin/info`, `/admin/metrics` — so NFR-OPS-04 and NFR-OPS-05 keep working. NFR-SEC-08 explicitly allows "not exposed publicly"; this feature chooses that half and keeps the operational surface.
3. **The operator override is explicit and documented**, through standard Spring Boot relaxed binding: `MANAGEMENT_SERVER_ADDRESS=0.0.0.0` (and `MANAGEMENT_SERVER_PORT` when 8081 is taken) binds the management server to all interfaces. This is permitted **only behind a trusted reverse proxy that restricts access to the management port at the network edge** (security group or NetworkPolicy), consistent with the edge model of ADR 0022. Container probes then either run as an **exec probe** against `127.0.0.1` inside the pod — which works with the safe default, because a kubelet HTTP probe targets the pod IP and not loopback — or reach the management port through that same network-level restriction.
4. **`SecurityConfig` stays untouched.** With the loopback bind no URL- or IP-based rule is needed; such rules would be brittle behind the reverse proxy (the client address the application sees is the proxy's) and would leave the endpoints on the public port, which is the weaker isolation this decision avoids.
5. **Alternatives rejected**:
   - *Removing the actuator from production builds* (the other half of NFR-SEC-08): probes and metrics are required operationally, and the requirement names "not exposed publicly" as an equally valid way to comply.
   - *Keeping `/admin` on the main port behind Spring Security IP rules*: more code in a file this feature does not own, brittle address matching behind a proxy, and the endpoints remain on the public port.
   - *Exposing only `health` on the main port*: metrics must remain available for monitoring, and health itself discloses data-source details — exactly what NFR-SEC-08 rules out.

## Consequences

- The default deployment satisfies NFR-SEC-08 by construction; no operator action is needed to be safe, and a regression that exposes `/admin` publicly again fails the build (`ManagementServerDefaultsTest` pins the defaults, `ManagementServerExposureTest` verifies the running application: 404 on the public port, probes and metrics on the management port, loopback-only bind).
- **Operators must adapt probe and monitoring configuration.** A kubelet HTTP probe targets the pod IP, not loopback, so with the safe default probes run as an exec probe from inside the container (for example `curl -fsS http://127.0.0.1:8081/admin/health/liveness`); monitoring scrapers likewise read the management port from the pod itself, or the operator sets the documented override and restricts the port at the network edge.
- Whoever reaches the management port reads health, info and metrics **without authentication** — the security chains permit every request (FR-AC-01). That is acceptable on loopback; when the override binds all interfaces, the access restriction must come from the network edge, and this ADR and the `application.yml` comments make that the operator's explicit responsibility.
- A deployment descriptor gains one more port to manage; the port is configuration, not code.
- The javadoc of `ApplicationConfig` that names `/admin/health` stays accurate: the endpoint exists, on the management server.
