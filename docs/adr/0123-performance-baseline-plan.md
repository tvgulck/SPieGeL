# 0123. Performance baseline: a multi-week measurement plan for the missing throughput headroom

- **Status:** Accepted (product owner, 2026-12-25: the plan is accepted; execution of phase 1 — proxy duration logging and the multi-week campaign — is assigned to the platform team/operations; the repository-side work lands now)
- **Date:** 2026-12-23

## Context

[NFR-PERF-04](../analysis/03-requirements/non-functional.md#performance-and-availability) requires that the response-time targets of NFR-PERF-01 to 03 still hold **at twice the measured peak load per tenant**, and that beyond that point SPieGeL refuses work (`429`, `503` with `Retry-After`) rather than slowing down for everyone. The requirement is explicitly relative: *"The peak load is still to be measured ([open question 36](../analysis/06-open-questions.md#architecture-and-operations))."* That measurement does not exist yet, so NFR-PERF-04 is today unverifiable and the store choice (question 29) lacks the baseline it needs.

What is known today, from [Performance and availability](../analysis/03-requirements/performance.md#the-predecessor-today):

- A **48-minute sample** of the predecessor's own log (7 October 2026) gives about one `/doc` request per second across all domains at a median of 4 s, with bursts up to 214 per minute; an 85-minute sample the next morning shows a median of 14 per minute with a burst of 274. Most of the time is spent **above the store** (several queries per page, XSLT rendering at a median of 2–4 s), not in the store itself.
- **Two complete days** of the umbrella domain's reverse-proxy log show low external traffic (a few thousand requests a day, bursts of about two per second) and an availability of about 97 % against the 99.5 % target of NFR-PERF-05.
- The predecessor's log is **reset on every deployment**, so it cannot cover several weeks. The proxy's access log **has no request duration today**; the documentation already notes that recording it (for example Apache's `%D`) would give response times from the outside from now on.
- Open question 36 lists what is still missing: the same counts **for the other domains and over several weeks**, response times measured from now on, and whether most of the predecessor's requests for `algemeen` come from **inside** (other domains resolving labels).

On the SPieGeL side, the building blocks exist but no baseline has been taken:

- **Metrics** (NFR-OPS-05) are recorded through Micrometer in `MetricsRecorder`: a timer `spiegel.requests` tagged by tenant, endpoint, format and status; counters `spiegel.descriptions.incomplete`, `spiegel.rate_limited` and `spiegel.cache.refresh.failures`. The actuator exposes `health`, `info` and `metrics` on a separate management server bound to loopback (`127.0.0.1:8081`, base path `/admin`; NFR-SEC-08, [ADR 0118](0118-admin-endpoints-not-public.md)).
- **A client-side measurement script** exists at `tools/latency/measure_latency.py` (minimum, median, p95, maximum of time-to-first-byte and total time, with cache busting for SPARQL). It measures from the client, including the network, so it cannot check the server-side targets directly.
- **The local test dataset** (`spiegel-bootstrap/src/main/resources/dataset/test-data.ttl`) holds 24 lines — far too small to say anything about throughput. `compose.yaml` starts a Fuseki 5.1.0 container with that dataset for development only.
- **The CI pipeline** (`Jenkinsfile.groovy`) runs Maven verify, Trivy, Sonar and MkDocs. It has no performance-test stage.

The forces that shape the decision:

- **NFR-PERF-04 is relative to a measured peak.** Without a multi-week baseline of the predecessor's actual load per tenant and per kind of request, "twice the peak" is undefined and the headroom cannot be demonstrated.
- **Targets are measured on the server** (NFR-OPS-05), from SPieGeL's own metrics, so that they do not depend on the client's network. A client-side script complements but does not replace server-side metrics.
- **Privacy bounds what may be logged** (NFR-PRIV-02): truncated IP addresses, no search terms or SPARQL texts, metrics never labelled by IRI, IP address or caller. Any measurement infrastructure must respect these bounds.
- **No normative values may be invented.** Thresholds come from NFR-PERF-01 to 05 where those exist; anything else is an explicit product choice, recorded as such.

## Decision

1. **A multi-week measurement campaign on the predecessor establishes the baseline** that NFR-PERF-04 and open question 36 require. The campaign runs for at least four consecutive weeks, including busy days, and records per tenant and per kind of request (`/doc`, `/id`, `/sparql`, front page): request counts per minute and per hour, the share of each media type, the distribution of response times, and the error rate (`4xx`/`5xx`). The primary source is the reverse proxy's access log, aggregated in the central logging itself (the predecessor's log export stops at 10,000 rows, so raw export is not sufficient).

2. **Request-duration logging is enabled on the reverse proxy from now on** (for example Apache's `%D`), feeding the central logging, so that response times from the outside are recorded continuously rather than in samples. This is a configuration change on the proxy, not a change to SPieGeL's code, and it respects NFR-PRIV-02 (no full IP addresses, no query strings with personal data).

3. **A separate load-test environment and plan prepare the SPieGeL-side measurement.** Once SPieGeL serves a tenant, the same request mix is replayed against it at rising concurrency levels, and the server-side targets of NFR-PERF-01 to 03 are checked from SPieGeL's own Micrometer metrics (`spiegel.requests` and the actuator's `/admin/metrics`) at each level, up to twice the measured peak. The load-test environment uses a dataset of representative size — not the 24-line development fixture — and records environment and version details with every run.

4. **Every measurement records its context**: date and time window, environment (host, store kind and version, dataset size, network position), SPieGeL version and configuration version, cache state (cold or warm), access level, and the exact query mix. A result without this context is not a baseline.

5. **A fillable result template** (in [spec 095](../specs/095-performance-baseline/spec.md)) holds every field the campaign must produce. Every field starts as `unmeasured` and stays `unmeasured` until a real measurement fills it. No value in the template is a target or an estimate; targets live only in the requirements, and anything not derived from them is marked as a product choice.

6. **Thresholds are derived, not invented.** The pass/fail thresholds for the SPieGeL-side measurement are exactly NFR-PERF-01 (cached p95 ≤ 50 ms; uncached median ≤ 150 ms, p95 ≤ 500 ms; store query p95 ≤ 100 ms), NFR-PERF-02 (front page and portal p95 ≤ 100 ms, always from cache), NFR-PERF-03 (`/sparql` bounded lookup p95 ≤ 300 ms; any query stopped at the configured timeout) and NFR-PERF-04 (these hold at twice the measured peak load per tenant). The peak load itself, the error-rate ceiling during a load test, and the resource-utilisation ceiling (CPU, memory, connections) are **not** fixed by any requirement today; they are recorded as explicit product choices in spec 095, to be settled before the first SPieGeL-side run.

7. **Phasing.** Phase 0 is this ADR and spec 095 (design only, no measurements). Phase 1 enables proxy duration logging and runs the multi-week predecessor baseline. Phase 2 builds the load-test environment and runs the first SPieGeL-side baseline once a tenant is served. Phase 3 adds a recurring (for example per-release) performance check to the CI pipeline. Each phase lands as its own commit; this ADR changes no code. **Accepted by the product owner on 2026-12-25 as the standing plan:** the repository-side parts (this ADR, spec 095, the open-questions update) land now; phase 1's proxy change and measurement campaign are owned by the platform team/operations, outside this repository. The open product choices in spec 095 stay open with their recommendations until real data exists — no threshold values are invented.

*Alternatives considered.* **Measure only SPieGeL and skip the predecessor baseline** — rejected: NFR-PERF-04 is defined relative to the measured peak load of the real traffic, which only the predecessor sees today; without it "twice the peak" has no meaning. **Rely on synthetic load alone** — rejected: the predecessor's logs show bursty, per-domain traffic with little repetition (22 % of requests repeat a resource), and a synthetic mix that does not match those patterns would misjudge both the peak and the cache behaviour. **A single-point measurement** (one afternoon, like the existing 48-minute sample) — rejected: the existing sample already shows that load comes in bursts and differs per day; open question 36 explicitly asks for several weeks including busy days. **Client-side measurement only** (the existing `measure_latency.py`) — rejected as the sole instrument: it includes the network and cannot check the server-side targets of NFR-PERF-01 to 03; it remains useful for comparing services under the same conditions. **Inventing provisional threshold values to make the plan look complete** — rejected: NFR-Q-03 and repository convention forbid normative values that no requirement or decision establishes; unfixed thresholds are marked as product choices instead.

## Consequences

- Open question 36 gets a concrete path to an answer (plan accepted 2026-12-25): the multi-week predecessor baseline of decision 1, plus the continuous duration logging of decision 2. The question is answered only when the data is actually collected and recorded as an ADR, per repository convention.
- NFR-PERF-04 becomes verifiable in principle: once the peak load per tenant is measured, "twice the peak" is a concrete number, and the SPieGeL-side load test of decision 3 can check the targets against it.
- The reverse proxy gains a request-duration field in its access log. This is an operations change outside this repository; it needs an owner in the platform team and must respect NFR-PRIV-02.
- A load-test environment with a representative dataset must be created before any SPieGeL-side measurement; the 24-line development fixture is explicitly unfit for this. Its size and shape are a product choice recorded in spec 095.
- The result template in spec 095 starts entirely `unmeasured`. Anyone reading it must see immediately what is still missing; filling it in requires real measurements, and this ADR deliberately contains no measurement results.
- Product choices that must be settled before the first SPieGeL-side run (peak-load definition per tenant, error-rate ceiling, resource-utilisation ceiling, dataset size, measurement duration per level) are listed in spec 095 as Open Choices, each with a recommendation but none pretending to be a requirement.
- No existing code, documentation, `mkdocs.yml`, `docs/adr/README.md`, open questions, POMs or templates are changed by this ADR; navigation and analysis updates land with the implementing feature, per repository convention.
