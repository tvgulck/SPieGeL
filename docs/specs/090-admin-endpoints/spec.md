# Feature 090: Diagnostic and administration endpoints not exposed publicly — management server on loopback (NFR-SEC-08, ADR 0118)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/090-admin-endpoints` (feature 090)

---

## Problem Statement

NFR-SEC-08 requires that diagnostic and administration endpoints are absent from production builds, or not exposed publicly. The shipped default in `spiegel-bootstrap/src/main/resources/application.yml` did neither: `management.endpoints.web.exposure.include: health, info, metrics` at base path `/admin` had no `management.server.*` configuration, so the actuator endpoints were served on the **main HTTP port** (default 8080) — publicly reachable on the public host name. The health endpoint names every configured data source and its status (`DataSourceHealthIndicator`, NFR-OPS-04) and the metrics endpoint carries operational detail (NFR-OPS-05, the pool metrics of feature 071/ADR 0099): exactly the diagnostic surface NFR-SEC-08 rules out. The landscape reviews of the predecessors flagged the same fault class — Prez served its cache purge and cache content to anyone, ELDA its control pages on the same application — and named NFR-SEC-08 as SPieGeL's answer.

The operational endpoints must stay available: health and readiness probes that really check the configured data sources (NFR-OPS-04) and metrics per tenant and data source (NFR-OPS-05). The deployment sits behind a trusted reverse proxy that terminates TLS (ADR 0022), so an operator may deliberately expose the management port to that proxy or to the platform's probes — but the default must be safe without any operator action.

## Goals

- **Safe default by construction**: the management endpoints move to a separate management server (`management.server.port: 8081`) that binds to **loopback only** (`management.server.address: 127.0.0.1`). The public port no longer serves `/admin` at all (404); the endpoints are unreachable from the network, not merely denied by a rule.
- **Operations keep working**: `health` (with the `liveness` and `readiness` probes, NFR-OPS-04), `info` and `metrics` (NFR-OPS-05) stay exposed on the management server at `http://127.0.0.1:8081/admin`.
- **Explicit, documented operator override**: standard Spring Boot relaxed binding — `MANAGEMENT_SERVER_ADDRESS=0.0.0.0` (and `MANAGEMENT_SERVER_PORT` when 8081 is taken) — only behind a trusted reverse proxy that restricts access to the management port at the network edge (ADR 0022's edge model). Documented in the `application.yml` comments and in ADR 0118.
- **Probe guidance for containers**: with the safe default a kubelet HTTP probe (which targets the pod IP, not loopback) is replaced by an exec probe against `127.0.0.1` inside the pod, or the operator uses the override with a network-level restriction.
- **Existing behaviour in tests is preserved**: all pre-existing tests stay green unchanged.

## Non-Goals

- **Removing the actuator from production builds** (the other half of NFR-SEC-08): probes and metrics are required operationally; the requirement explicitly allows "not exposed publicly", which this feature chooses.
- **Authentication or authorization on the management endpoints**: the security chains permit every request (FR-AC-01) and stay untouched; on loopback that is acceptable, and with the override the network edge carries the restriction.
- **Changes to `SecurityConfig`** or any handler, template or tenant configuration: not strictly necessary, because the loopback bind removes the exposure by construction.
- **New dependencies** or changes to shared pom files.
- **Deployment descriptors** (Kubernetes manifests, helm charts): none exist in this repository; the probe and override guidance is documentation for the operator.

## User Stories

### Story 1: The public port no longer serves the admin endpoints

**As a** security reviewer
**I want** the diagnostic and administration endpoints to be unreachable from the network by default
**So that** NFR-SEC-08 holds without depending on operator configuration

**Acceptance criteria:**

- [ ] **AC-1.1** Given the shipped `application.yml`, when the application runs, then `GET /admin/health`, `GET /admin/metrics` and `GET /admin/info` on the main HTTP port answer **404**
- [ ] **AC-1.2** The management server binds to `127.0.0.1` only: a connection to the management port via a non-loopback address of the host is refused
- [ ] **AC-1.3** The defaults are pinned by a test that reads `application.yml`, so a change that exposes `/admin` publicly again fails the build

### Story 2: Operations keep health, probes and metrics

**As an** operator
**I want** health, the liveness/readiness probes and metrics to keep working
**So that** NFR-OPS-04 and NFR-OPS-05 still hold and my monitoring keeps its signals

**Acceptance criteria:**

- [ ] **AC-2.1** `GET http://127.0.0.1:<management-port>/admin/health/liveness` answers **200** with `"status":"UP"`, and `/admin/health/readiness` answers **200**
- [ ] **AC-2.2** `GET /admin/metrics` and `/admin/info` on the management port answer **200**
- [ ] **AC-2.3** `GET /admin/health` on the management port really checks the configured data sources (NFR-OPS-04): with an unreachable store it answers **503** with `"status":"DOWN"`
- [ ] **AC-2.4** All pre-existing tests in the owned modules stay green unchanged

### Story 3: An operator can deliberately expose the management port to a trusted proxy

**As an** operator behind a trusted reverse proxy
**I want** a documented, explicit override
**So that** the platform's probes and monitoring can reach the management port without weakening the default

**Acceptance criteria:**

- [ ] **AC-3.1** Setting `MANAGEMENT_SERVER_ADDRESS=0.0.0.0` (standard Spring Boot relaxed binding) binds the management server to all interfaces; `MANAGEMENT_SERVER_PORT` overrides the port
- [ ] **AC-3.2** The override and its precondition — access restricted at the network edge, per ADR 0022 — are documented in the `application.yml` comments and in ADR 0118
- [ ] **AC-3.3** The probe guidance (exec probe against `127.0.0.1` inside the pod, or the override with a network-level restriction) is documented in ADR 0118

## Technical Design

- **`spiegel-bootstrap/src/main/resources/application.yml`** gains a `management.server` group above the existing `management.endpoints` configuration:

  ```yaml
  management:
    # (comments: NFR-SEC-08, feature 090, ADR 0118; loopback default; operator override
    #  MANAGEMENT_SERVER_ADDRESS=0.0.0.0 / MANAGEMENT_SERVER_PORT behind a trusted reverse
    #  proxy that restricts the port at the network edge; exec-probe guidance)
    server:
      port: 8081
      address: 127.0.0.1
    endpoints:
      web:
        base-path: /admin
        exposure:
          include: health, info, metrics
    endpoint:
      health:
        probes:
          enabled: true
  ```

  A separate port is required: Spring Boot applies `management.server.address` only when the management server has its own port. With the port set, the actuator web endpoints move into the child management context and are no longer mapped on the main port; the `DataSourceHealthIndicator` bean of the main context is picked up by the management context as before.
- **No Java code changes.** `SecurityConfig` (permit-all chains, FR-AC-01), `ApplicationConfig`, the handlers and the templates are untouched; no dependency is added.
- **Two new tests in `spiegel-bootstrap`** (the module that owns the actuator dependency and `application.yml`):
  1. **`ManagementServerDefaultsTest`** — plain unit test; loads `application.yml` from the classpath with Spring's `YamlPropertySourceLoader` and asserts the defaults: `management.server.address` = `127.0.0.1`, `management.server.port` = `8081` (and different from the main port default 8080, which is unset), base path `/admin`, exposure includes `health`, `info`, `metrics`, probes enabled.
  2. **`ManagementServerExposureTest`** — `@SpringBootTest(webEnvironment = RANDOM_PORT)` with `management.server.port=0` (random management port, read via `@LocalManagementPort`) and `spiegel.data-sources.store.url=http://127.0.0.1:1/sparql` (closed port, so the health check fails fast and deterministically without network access). Real HTTP calls with the JDK `HttpClient` verify AC-1.1/1.2 and AC-2.1–2.3: 404 on the main port; liveness 200 UP, readiness 200, metrics 200, info 200 and health 503 DOWN on the management port; and a connection to the management port via the host's first non-loopback IPv4 address is refused (skipped when the environment has no such interface).

## Test Strategy

- Targeted run (this feature's tests plus the pre-existing context and health tests):

  `JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-bootstrap -am -Dtest="ManagementServerDefaultsTest,ManagementServerExposureTest,SpiegelApplicationTest,DataSourceHealthIndicatorTest" -Dsurefire.failIfNoSpecifiedTests=false`

  Result: **BUILD SUCCESS** — 21 tests, 0 failures (2 + 4 new, 15 pre-existing).
- Full reactor run to prove existing behaviour is preserved:

  `JAVA_HOME=/opt/homebrew/opt/openjdk@21 mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-bootstrap -am`

  Result: **BUILD SUCCESS**, all 16 reactor modules SUCCESS — 997 tests, 0 failures, 0 errors, 4 skipped (the opt-in example verification and store-dependent tests): model 3, application 28, REST adapter 431, sparqlendpoint 37, CSV 41, JSON 94, PostgreSQL 44 (1 skipped), Trino 54 (2 skipped), XML 18, bootstrap **247** (1 skipped; 241 pre-existing + 6 new), virtuoso and elasticsearch have no tests. Full log: `/tmp/spiegel-090-full-test.log`.
- Note on the environment: the build needs JDK 21 (`/opt/homebrew/opt/openjdk@21`); the default JDK 27 lets the `fmt-maven-plugin` fail. `-Dsurefire.failIfNoSpecifiedTests=false` is required because `-Dtest` matches no tests in the upstream reactor modules.
