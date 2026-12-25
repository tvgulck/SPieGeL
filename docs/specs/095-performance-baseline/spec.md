# Feature 095: Performance baseline — measurement plan for the missing throughput headroom (NFR-PERF-04, open question 36; ADR 0123)

**Status:** Draft (per repository convention; plan accepted on 2026-12-25 — ADR 0123 Accepted; phase-1 execution owned by operations/platform team)
**Created:** 2026-12-23
**Branch:** `feature/095-performance-baseline-design` (feature 095)

---

## Problem Statement

[NFR-PERF-04](../../analysis/03-requirements/non-functional.md#performance-and-availability) requires that the response-time targets of NFR-PERF-01 to 03 still hold **at twice the measured peak load per tenant**, and that beyond that point SPieGeL refuses work (`429`, `503` with `Retry-After`) rather than slowing down for everyone. The requirement is explicitly relative: *"The peak load is still to be measured ([open question 36](../../analysis/06-open-questions.md#architecture-and-operations))."*

That measurement does not exist. What is known today, from [Performance and availability](../../analysis/03-requirements/performance.md#the-predecessor-today):

- A **48-minute sample** of the predecessor's own log gives about one `/doc` request per second across all domains at a median of 4 s, with bursts up to 214 per minute; an 85-minute sample the next morning shows a burst of 274 per minute. Most of the time is spent **above the store** (XSLT rendering at a median of 2–4 s), not in the store itself.
- **Two complete days** of the umbrella domain's reverse-proxy log show low external traffic and an availability of about 97 % against the 99.5 % target of NFR-PERF-05.
- The predecessor's log is **reset on every deployment**; the proxy's access log **has no request duration today**.
- Open question 36 lists what is still missing: counts **for the other domains and over several weeks**, response times measured from now on, and whether most of the predecessor's requests for `algemeen` come from **inside** (other domains resolving labels).

On the SPieGeL side the building blocks exist but no baseline has been taken: Micrometer metrics (`spiegel.requests` timer tagged by tenant/endpoint/format/status; counters `spiegel.descriptions.incomplete`, `spiegel.rate_limited`, `spiegel.cache.refresh.failures`) exposed through the actuator on a loopback-only management server (`127.0.0.1:8081`, `/admin`; NFR-SEC-08, ADR 0118); a client-side script `tools/latency/measure_latency.py`; a 24-line development dataset in `compose.yaml` (unfit for performance measurement); and a CI pipeline (`Jenkinsfile.groovy`) with no performance stage.

**This spec designs only; it implements nothing and contains no measurement results.** It works out the measurement plan — scope, datasets, query mix, cache states, access levels, duration, percentiles, throughput, error rate, resource usage, environment registration — and a fillable result template whose every field starts as `unmeasured`. [ADR 0123](../../adr/0123-performance-baseline-plan.md) records the decision (Status: Accepted, 2026-12-25; phase-1 execution owned by operations/platform team).

## Should This Be Built Now? (assessment against open question 36)

**Recommendation: record the design now (this spec and ADR 0123); start the predecessor baseline (phase 1) as soon as the proxy duration logging is enabled; build the SPieGeL-side load test (phase 2) when the first tenant is served.**

- **Open question 36 is the gate, and this plan answers how it will be answered.** The question stays open until the data is actually collected; this spec defines exactly what to collect and how to record it.
- **The predecessor baseline cannot wait for SPieGeL.** NFR-PERF-04 is relative to the *measured* peak load of real traffic, which only the predecessor sees today. Every week of delay is a week of missing baseline.
- **The SPieGeL-side load test needs a running SPieGeL with a representative dataset.** Neither exists yet; the 24-line development fixture is explicitly unfit. Building the load-test environment before a tenant is served would measure nothing real.
- **Trigger to build phase 2:** the first tenant configuration served by SPieGeL in a representative environment, recorded with the feature that implements it.

## Goals

- **A multi-week predecessor baseline** (phase 1): per tenant and per kind of request (`/doc`, `/id`, `/sparql`, front page), request counts per minute and per hour over at least four consecutive weeks including busy days, the share of each media type, the distribution of response times, and the error rate — aggregated in the central logging, because the predecessor's log export stops at 10,000 rows.
- **Continuous response-time recording from now on**: request duration enabled on the reverse proxy's access log (for example Apache's `%D`), feeding the central logging, respecting NFR-PRIV-02.
- **A SPieGeL-side load-test plan** (phase 2): the same request mix replayed at rising concurrency, with the server-side targets of NFR-PERF-01 to 03 checked from SPieGeL's own Micrometer metrics at each level up to twice the measured peak.
- **Full context registration** with every run: date and window, environment (host, store kind and version, dataset size, network position), SPieGeL version and configuration version, cache state (cold/warm), access level, query mix.
- **A fillable result template** in which every field starts as `unmeasured` and stays `unmeasured` until a real measurement fills it. No invented values anywhere.
- **Derived thresholds only**: pass/fail thresholds come from NFR-PERF-01 to 05 where those exist; everything else is an explicit product choice listed under Open Choices.

## Non-Goals

*(Framing note: the phase-0 commit-scoped non-goals in this section — the first and the last bullet — are historical state at the original design commit, superseded by the separate repository-side documentation commits that landed the open-questions (question 36) and status updates (see the status note below); the standing non-goals between them are unchanged, and no measurement data exists — every result field stays `unmeasured`.)*

- **No measurements in this feature**; every result field stays `unmeasured`. *(Historical — phase-0 design commit, state at writing time: the original design commit added only this spec and ADR 0123; the open-questions (question 36) and status updates have since landed as separate repository-side documentation commits — see the status note below.)*
- **No implementation of load-test tooling in this feature.** The File Ownership section describes the *later* implementation feature.
- **No change to SPieGeL's code, metrics or logging** in this feature. Enabling proxy duration logging is an operations change outside this repository.
- **No normative threshold values invented.** Where no requirement fixes a threshold, the field is marked as a product choice, not filled with a plausible-looking number.
- *(Historical — phase-0 design commit, state at writing time; superseded by the separate repository-side documentation commits that landed the open-questions (question 36) and status updates.)* **No changes in this commit** to `mkdocs.yml`, `docs/adr/README.md`, existing ADRs and specs, `docs/analysis/03-requirements/traceability.md`, `docs/analysis/06-open-questions.md`, POMs, `application.yml`, `compose.yaml`, `Jenkinsfile.groovy` or templates (repository convention: navigation and analysis updates land with the implementing feature).

## Users and Context

- **The platform team** that owns the reverse proxy and the central logging; it enables duration logging and runs the aggregation queries for the predecessor baseline.
- **The SPieGeL team** that later runs the load test against a SPieGeL deployment and checks the server-side targets from Micrometer metrics.
- **Data owners** whose tenants appear in the baseline; they see the peak load per tenant that NFR-PERF-04 will hold SPieGeL to.
- **Product owner** who settles the Open Choices (thresholds not fixed by requirements) before the first SPieGeL-side run.

## User Stories

### Story 1: The predecessor's peak load per tenant is measured over several weeks

**As a** performance engineer preparing the NFR-PERF-04 baseline
**I want** request counts per tenant and per kind of request over at least four consecutive weeks, including busy days
**So that** "twice the measured peak load" is a concrete number instead of an assumption

**Acceptance criteria:**

- [ ] **AC-1.1** The baseline covers at least four consecutive weeks, including at least one known busy day per tenant where such a day exists
- [ ] **AC-1.2** Counts are aggregated per tenant, per kind of request (`/doc`, `/id`, `/sparql`, front page) and per media type, per minute and per hour, in the central logging itself (the log export stops at 10,000 rows, so raw export is not used)
- [ ] **AC-1.3** The peak is reported per tenant as requests per second at the busiest minute and at the busiest hour, with the date and time window recorded
- [ ] **AC-1.4** The share of each media type (Turtle, HTML, RDF/XML, JSON-LD, plain text, XML) is reported per tenant, so the query mix of the later load test can match reality
- [ ] **AC-1.5** Every figure carries its source (which log, which aggregation query, which time window) so it can be reproduced

### Story 2: Response times are recorded continuously from now on

**As a** performance engineer
**I want** the reverse proxy to log the duration of every request from now on
**So that** response times from the outside are available over the same weeks as the request counts, not in one-off samples

**Acceptance criteria:**

- [ ] **AC-2.1** The reverse proxy's access log includes a request-duration field (for example Apache's `%D`) for every request, from the moment the change is enabled
- [ ] **AC-2.2** The logging respects NFR-PRIV-02: truncated IP addresses, no search terms or SPARQL texts, no full query strings with personal data
- [ ] **AC-2.3** The duration data is aggregated in the central logging per tenant, per kind of request and per time window, reporting at least median and p95
- [ ] **AC-2.4** The change is recorded with its enable date, so measurements before and after are never mixed silently

### Story 3: The SPieGeL-side load test checks the server-side targets at rising load

**As a** performance engineer preparing SPieGeL for production
**I want** to replay a representative request mix against SPieGeL at rising concurrency levels
**So that** I can verify that the targets of NFR-PERF-01 to 03 hold up to twice the measured peak load per tenant (NFR-PERF-04)

**Acceptance criteria:**

- [ ] **AC-3.1** The request mix matches the measured predecessor baseline per tenant: the same kinds of request, the same media-type distribution, the same ratio of cached to uncached resources as observed in the baseline
- [ ] **AC-3.2** The load rises in defined steps (concurrency levels), each held for a defined duration, up to at least twice the measured peak load per tenant; the exact steps and durations are recorded before the run
- [ ] **AC-3.3** At every level, the server-side targets are read from SPieGeL's own Micrometer metrics (`spiegel.requests` timer per tenant/endpoint/format/status, via the actuator's `/admin/metrics`): p95 and median of response time, throughput (requests per second), error rate (share of `4xx`/`5xx`), and the counters `spiegel.descriptions.incomplete`, `spiegel.rate_limited`, `spiegel.cache.refresh.failures`
- [ ] **AC-3.4** Both cache states are measured: a **cold-cache** run (fresh SPieGeL start, empty cache) and a **warm-cache** run (after a defined warm-up that populates the cache with the working set)
- [ ] **AC-3.5** Every access level that the tenant configures is measured separately, at least the public level and one authenticated level where the tenant uses one; the access level is part of every result row
- [ ] **AC-3.6** Resource usage is recorded per level: CPU, memory, connection-pool usage per data source, and store-side load where visible
- [ ] **AC-3.7** Beyond twice the measured peak, the run verifies that SPieGeL refuses work (`429`, `503` with `Retry-After`; NFR-OPS-02, NFR-OPS-08) rather than slowing down for everyone — the refusal behaviour of NFR-PERF-04

### Story 4: Every measurement records its full context

**As a** performance engineer comparing runs over time
**I want** every run to carry its environment and version details
**So that** two runs are never compared without knowing what differed between them

**Acceptance criteria:**

- [ ] **AC-4.1** Every result row records: date and time window, environment (host, store kind and version, dataset size in triples, network position of the load generator), SPieGeL version, configuration version, cache state, access level, and the exact query mix (the cases file or its hash)
- [ ] **AC-4.2** A result without this context is marked invalid and does not enter the baseline
- [ ] **AC-4.3** The dataset used for the load test is registered with its size and source; the 24-line development fixture is explicitly excluded as a baseline dataset

### Story 5: The result template stays `unmeasured` until real data fills it

**As a** reader of the baseline document
**I want** to see immediately which fields are still unmeasured
**So that** no-one mistakes a placeholder for a result

**Acceptance criteria:**

- [ ] **AC-5.1** Every field in the result template (section Result Template below) starts as `unmeasured`
- [ ] **AC-5.2** A field leaves `unmeasured` only when a real measurement fills it, with its context (AC-4.1) attached
- [ ] **AC-5.3** No field contains an estimate, a target or a placeholder number; targets live only in the requirements and are referenced, not copied as results

## Technical Design

### Scope

| In scope | Out of scope (this feature) |
|---|---|
| Predecessor baseline: request counts, media-type mix, response-time distribution, error rate, per tenant per kind of request, over ≥ 4 weeks | Measuring SPieGeL itself (no representative deployment exists yet) |
| Enabling proxy request-duration logging (operations change, outside this repo) | Building load-test tooling (later feature) |
| Load-test plan for SPieGeL: mix, levels, metrics, cache states, access levels | Running the load test (later feature) |
| Result template with `unmeasured` fields | Filling the template (requires real measurements) |
| Environment and version registration per run | CI integration (phase 3, later feature) |

### Representative datasets and query mix

- **Predecessor baseline (phase 1):** the real production traffic per tenant, as recorded in the reverse proxy's access log and the central logging. No synthetic dataset. The domains known today are `algemeen` (umbrella, mostly static, heavy internal label traffic suspected), `cbb`, `dba` (fully static), `dsi`, `imjv` and `zendantennes` (incremental nightly loads); the baseline must cover every tenant that the proxy serves, not only these.
- **SPieGeL load test (phase 2):** a dataset of representative size per tenant — registered with its triple count and source. The 24-line `test-data.ttl` development fixture is explicitly unfit. Dataset size and shape are a **product choice** (Open Choices 2): large enough that the store's indexes and SPieGeL's caches behave as in production, small enough to load and reproduce. The query mix mirrors the measured baseline: the same kinds of request (`/doc`, `/id`, `/sparql`, front page), the same media-type distribution, and the same ratio of repeated to distinct resources as the baseline observed (the predecessor showed only 22 % repetition, so the uncached path dominates).

### Cold and warm caches

Every SPieGeL-side run measures both states separately (AC-3.4):

- **Cold cache:** SPieGeL starts fresh with an empty description cache; the first pass over the working set populates it. Cold-cache figures show the uncached path that NFR-PERF-01 targets (median ≤ 150 ms, p95 ≤ 500 ms).
- **Warm cache:** after a defined warm-up that touches the working set, the same mix is replayed. Warm-cache figures show the cached path (p95 ≤ 50 ms for descriptions, p95 ≤ 100 ms for front page and portal per NFR-PERF-02).

The predecessor baseline (phase 1) cannot separate cache states — the predecessor's cache behaviour is not instrumented — and records only what the proxy sees.

### Access levels

Every access level a tenant configures is measured separately (AC-3.5), at minimum the public level and one authenticated level where the tenant uses one. The access level is part of every result row and of the cache key (NFR-SEC-03); a measurement at one level says nothing about another. For the predecessor baseline, only the public level is visible from the proxy log; authenticated traffic is recorded where the predecessor's own log captures it.

### Duration and repetitions

- **Predecessor baseline:** at least **four consecutive weeks**, including busy days (AC-1.1). Continuous, not sampled.
- **SPieGeL load test:** each concurrency level is held for a defined duration — recommended **15 minutes per level** after a 5-minute ramp-up, as a starting point to be confirmed as a product choice (Open Choices 3) — and each level is repeated **at least three times** on different days to capture variance. The client-side script `tools/latency/measure_latency.py` uses 20 runs per request after one warm-up for its own comparisons; the load test uses sustained concurrency instead of repeated single requests.

### Percentiles, throughput, error rate, resource usage

Per concurrency level, per tenant, per kind of request, per cache state and per access level, the run records:

| Quantity | Source | Target (derived from) |
|---|---|---|
| Response time median, p95 (and p99 where the sample allows) | `spiegel.requests` timer (server-side); proxy duration log (outside) | NFR-PERF-01/02/03 |
| Throughput (requests/second, sustained) | `spiegel.requests` count over the level window | NFR-PERF-04 (≥ 2× measured peak) |
| Error rate (share of `4xx`, share of `5xx`) | `spiegel.requests` status tag | product choice (Open Choices 4) |
| Rate-limited requests (`429`) | `spiegel.rate_limited` counter | NFR-PERF-04 / NFR-OPS-08 (refusal beyond 2× peak) |
| Incomplete descriptions | `spiegel.descriptions.incomplete` counter | NFR-OPS-09 (counted, not targeted) |
| Cache-refresh failures | `spiegel.cache.refresh.failures` counter | NFR-PERF-02 (background refresh) |
| CPU, memory, connection-pool usage | JVM/OS metrics via actuator, pool metrics per data source | product choice (Open Choices 5) |
| Store-side query time | store's own metrics where available | NFR-PERF-01 (store query p95 ≤ 100 ms) |

### Environment and version registration

Every run registers (AC-4.1): date and time window; host and network position of the load generator; store kind and version (for example Virtuoso or QLever version, Fuseki 5.1.0 in local development); dataset size in triples and its source; SPieGeL version (git commit) and configuration version; cache state; access level; the query mix (cases file or its hash); and the concurrency level with its ramp-up and hold durations.

### Alternatives

1. **Predecessor baseline from the central logging (recommended)** versus from raw log export — the export stops at 10,000 rows, so aggregation must happen in the central logging itself.
2. **Server-side metrics as the primary instrument for SPieGeL targets (recommended)** versus client-side script only — the targets are defined on the server (NFR-OPS-05); the client-side script `measure_latency.py` complements for cross-service comparison under the same network conditions.
3. **Sustained concurrency levels (recommended)** versus repeated single requests — NFR-PERF-04 is about throughput under load, which only sustained concurrency shows; single requests measure latency, not headroom.
4. **A dedicated load-test environment with a representative dataset (recommended)** versus the local `compose.yaml` Fuseki with the 24-line fixture — the fixture is unfit; a representative dataset is a product choice (Open Choices 2).
5. **Phased approach (recommended):** phase 1 predecessor baseline now, phase 2 SPieGeL load test when a tenant is served, phase 3 CI integration per release — versus building all instrumentation now — most of it would measure nothing yet.

### Phased recommendation

| Phase | Content | Gate to start |
|---|---|---|
| **0 (design commit — historical)** | ADR 0123 (then Proposed) + this spec (then Draft); no code, no measurements | this commit — completed (ADR 0123 now Accepted) |
| **1 — Predecessor baseline** | Enable proxy duration logging; run the ≥ 4-week baseline in the central logging; fill the predecessor sections of the result template | proxy change scheduled with the platform team |
| **2 — SPieGeL load test** | Build the load-test environment with a representative dataset; run the rising-concurrency plan; fill the SPieGeL sections of the result template | first tenant served by SPieGeL in a representative environment |
| **3 — CI integration** | Add a recurring (per-release) performance check to `Jenkinsfile.groovy` against the phase-2 baseline | phase 2 baseline accepted |

## File Ownership

Files **owned** by the later implementation features (changed during their implementation):

| File | Change | Phase |
|---|---|---|
| Reverse proxy access-log configuration (outside this repository, platform team) | add request-duration field (`%D` or equivalent) | 1 |
| Central logging aggregation queries/dashboards (outside this repository, platform team) | per-tenant, per-kind, per-window counts and duration percentiles | 1 |
| `docs/specs/095-performance-baseline/results.md` (new, later feature) | the fillable result template instantiated with real measurements | 1–2 |
| `tools/latency/` (existing `measure_latency.py`; possible new load-generator script) | load-generator tooling for sustained concurrency levels | 2 |
| Load-test environment definition (new, for example `compose.perf.yaml` or equivalent, **not** the existing `compose.yaml`) | representative dataset + SPieGeL + store for load tests | 2 |
| `Jenkinsfile.groovy` | performance stage against the accepted baseline | 3 |
| `docs/analysis/06-open-questions.md` | question 36 marked answered with a link to the results ADR | when the baseline lands |
| `docs/analysis/03-requirements/traceability.md` | NFR-PERF-04 traceability entry updated | when the baseline lands |
| `mkdocs.yml`, `docs/adr/README.md` | navigation entries | separate docs commit per repository convention |

Files **explicitly not touched** by this design feature: all existing code, all existing ADRs and specs, `mkdocs.yml`, `docs/adr/README.md`, `docs/analysis/06-open-questions.md`, `docs/analysis/03-requirements/traceability.md`, all POMs, `application.yml`, `compose.yaml`, `Jenkinsfile.groovy`, `tools/latency/measure_latency.py`, all templates.

## Test Strategy

This feature delivers a **measurement plan**, so its acceptance criteria test the plan, not the system:

- **AC-1.1 to 1.5** are verified by reviewing the aggregation queries and their output format against the central logging before the baseline starts; a dry-run over one existing day of proxy log data demonstrates the aggregation works (without entering results into the template).
- **AC-2.1 to 2.4** are verified by inspecting the proxy configuration change and one day of its output; the enable date is recorded.
- **AC-3.1 to 3.7** are verified by walkthrough of the load-test plan with the performance engineer and the product owner before phase 2 starts; the plan document records the chosen levels, durations and dataset.
- **AC-4.1 to 4.3** are verified by checking that the result template has a context block per row and that the template rejects (marks invalid) rows without one.
- **AC-5.1 to 5.3** are verified by inspecting the result template in this spec: every field reads `unmeasured` at the time of this commit.
- **No automated tests are added by this feature**; test automation for the load test itself belongs to phase 2.

## Risks

- **The proxy duration-logging change is outside this repository** and depends on the platform team's schedule. Mitigation: the plan and template are ready now; phase 1 starts the moment the change lands.
- **The central logging retention may be shorter than four weeks.** Mitigation: AC-1.1 requires the aggregation to run continuously and store per-window aggregates, not raw logs, so retention of raw data is not the binding constraint; confirm retention with the platform team before phase 1.
- **The predecessor's internal traffic (label resolution by other domains) may be invisible in the proxy log.** Open question 36 suspects most `algemeen` traffic comes from inside. Mitigation: the predecessor's own application log is sampled alongside the proxy log where it exists, and the discrepancy is recorded as a finding, not hidden.
- **No representative dataset exists for phase 2.** Mitigation: dataset size and source are an explicit product choice (Open Choices 2) settled before phase 2; the 24-line fixture is excluded by AC-4.3.
- **Product choices left open could block phase 2.** Mitigation: every open choice has a recommendation; the product owner settles them before the first SPieGeL-side run, recorded in the results document.
- **Privacy (NFR-PRIV-02) constrains what the baseline may record.** Mitigation: AC-2.2 binds the proxy logging to the privacy rules; metrics are never labelled by IRI, IP or caller.

## Implementation Order

1. **Phase 0 (design commit — historical):** ADR 0123 (then Proposed) and this spec (then Draft) only; no code, no measurements, every result field `unmeasured`. Completed — ADR 0123 is now Accepted (see the status note).
2. **Phase 1 — Predecessor baseline:** platform team enables proxy duration logging; aggregation runs in the central logging for at least four consecutive weeks; the predecessor sections of the result template are filled with real data; open question 36 is answered by a new ADR.
3. **Phase 2 — SPieGeL load test:** load-test environment with a representative dataset is built; the rising-concurrency plan runs; the SPieGeL sections of the result template are filled; NFR-PERF-04 is checked against the measured peak.
4. **Phase 3 — CI integration:** a per-release performance check joins `Jenkinsfile.groovy`, comparing against the accepted phase-2 baseline.
5. **Landing:** when a phase ships, update the status fields of ADR 0123 and this spec, the traceability entry for NFR-PERF-04 and open question 36, and the docs navigation — each as its own commit per repository convention.

## Open Choices

Product decisions to settle **before** the first SPieGeL-side run (phase 2); each lists the recommendation. None of these is fixed by a requirement today; they are product choices, not derived thresholds.

1. **Peak-load definition per tenant:** the busiest minute observed over the baseline weeks (**recommended**) versus the busiest hour, or a percentile (for example p99 of per-minute rates) to smooth out one-off bursts.
2. **Representative dataset size and source for the load test:** a production-sized extract per tenant, anonymised where needed (**recommended**) versus a synthetic dataset scaled to production shape, versus the smallest production tenant as a proxy.
3. **Hold duration and repetitions per concurrency level:** 15 minutes per level after a 5-minute ramp-up, repeated at least three times on different days (**recommended**) versus shorter or longer windows.
4. **Error-rate ceiling during the load test:** no requirement fixes a maximum share of `4xx`/`5xx` under load; recommendation: record the observed rate and set the ceiling as a product decision before phase 2 (**recommended: settle before the run, do not improvise during it**).
5. **Resource-utilisation ceiling:** no requirement fixes a maximum CPU, memory or connection-pool usage; recommendation: record observed usage per level and set the ceiling as a product decision before phase 2 (**recommended: settle before the run**).
6. **Concurrency steps:** the exact ladder from baseline peak to twice the peak (for example 0.5×, 1×, 1.5×, 2×, 3× the measured peak) (**recommended**) versus a finer or coarser ladder.

## Result Template

Every field below starts as **`unmeasured`** and stays `unmeasured` until a real measurement fills it, with its context block attached (AC-4.1, AC-5.1). Nothing in this template is a target, an estimate or a placeholder number.

### Context (per measurement run)

| Field | Value |
|---|---|
| Date and time window | `unmeasured` |
| Environment: host, network position of load generator | `unmeasured` |
| Store kind and version | `unmeasured` |
| Dataset: source, size in triples | `unmeasured` |
| SPieGeL version (git commit) | `unmeasured` |
| Configuration version | `unmeasured` |
| Cache state (cold / warm) | `unmeasured` |
| Access level | `unmeasured` |
| Query mix (cases file or hash) | `unmeasured` |
| Concurrency level, ramp-up, hold duration | `unmeasured` |

### Predecessor baseline (phase 1) — per tenant, per kind of request

| Field | Value |
|---|---|
| Peak requests/second (busiest minute), with date | `unmeasured` |
| Peak requests/hour (busiest hour), with date | `unmeasured` |
| Median requests/minute over the baseline weeks | `unmeasured` |
| Media-type distribution (share per format) | `unmeasured` |
| Response time median, p95 (from proxy duration log) | `unmeasured` |
| Error rate (share `4xx`, share `5xx`) | `unmeasured` |
| Share of repeated resources (cacheability indicator) | `unmeasured` |
| Share of internal vs external traffic (where visible) | `unmeasured` |

### SPieGeL load test (phase 2) — per tenant, per level, per cache state, per access level

| Field | Value | Target (derived from) |
|---|---|---|
| Response time median | `unmeasured` | NFR-PERF-01: ≤ 150 ms uncached |
| Response time p95 | `unmeasured` | NFR-PERF-01: ≤ 50 ms cached / ≤ 500 ms uncached; NFR-PERF-02: ≤ 100 ms front page; NFR-PERF-03: ≤ 300 ms `/sparql` lookup |
| Store query p95 | `unmeasured` | NFR-PERF-01: ≤ 100 ms |
| Throughput (requests/second, sustained) | `unmeasured` | NFR-PERF-04: targets hold at ≥ 2× measured peak |
| Error rate (share `4xx`/`5xx`) | `unmeasured` | product choice (Open Choices 4) |
| Rate-limited requests (`429` count) | `unmeasured` | NFR-PERF-04: refusal beyond 2× peak |
| Incomplete descriptions (count) | `unmeasured` | NFR-OPS-09: counted |
| Cache-refresh failures (count) | `unmeasured` | NFR-PERF-02 |
| CPU usage | `unmeasured` | product choice (Open Choices 5) |
| Memory usage | `unmeasured` | product choice (Open Choices 5) |
| Connection-pool usage per data source | `unmeasured` | product choice (Open Choices 5) |
| Refusal behaviour beyond 2× peak (`429`/`503` with `Retry-After`) | `unmeasured` | NFR-PERF-04, NFR-OPS-02, NFR-OPS-08 |

## Status note (2026-12-25)

The product owner accepted this plan (ADR 0123 Accepted). The repository-side work is done: this
spec, the ADR and the open-questions update (question 36 now points at this plan). Phase 1 — proxy
duration logging and the multi-week predecessor baseline — is owned by the platform
team/operations outside this repository; no measurement data exists yet and every template field
stays `unmeasured`. The six Open Choices above remain open with their recommendations and must be
settled before the first SPieGeL-side run (phase 2); no threshold values are invented in the
meantime.
