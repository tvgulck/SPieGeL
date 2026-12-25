# SPARQL editor phase 2 — rate-limit assessment (NFR-OPS-08)

- **Status:** Assessment document. Gate evidence for phase 2 of the SPARQL editor island ([spec 096](../../specs/096-sparql-editor-island/spec.md), [ADR 0124](../../adr/0124-sparql-editor-island-design.md), decision 5). **No code is changed by this document and no phase-2 build is started.**
- **Date:** 2026-12-25
- **Author:** implementation agent, on the standing instruction to work through the open list autonomously; the recommendations in §5 are proposals to be confirmed with the product owner before phase 2 is built.

## 1. Purpose and gate

[Spec 096](../../specs/096-sparql-editor-island/spec.md) gates phase 2 (VoID-driven autocompletion on `/sparql`, Comunica engine on the island) separately on *the polite fetch of [ADR 0025](../../adr/0025-federated-query-in-the-portal.md), decision 4, and a rate-limit assessment (NFR-OPS-08)*. [ADR 0124](../../adr/0124-sparql-editor-island-design.md), decision 5, defers autocompletion for the same reason: its browser→`/sparql` queries count towards the rate limits and need the polite-fetch work first (open question 37's load concern). This document is that assessment. It records the current mechanism as verified in the code, estimates the load of the candidate phase-2 traffic patterns, analyses them against [NFR-OPS-08](../03-requirements/non-functional.md), and recommends the design constraints phase 2 must adopt. It does not design the polite fetch itself (ADR 0025 decision 4 owns that) and it does not build anything.

## 2. The current rate-limit mechanism (verified in the code)

- **Every request is counted before any query runs.** `RateLimitFilter` (`spiegel-adapter-in-rest …/request/RateLimitFilter.java`, order `HIGHEST_PRECEDENCE + 20`, after `RequestIdFilter` and `TenantFilter`, before every endpoint handler) keys each request by **(client, tenant, kind)** through the `RateLimitPort`. A client over its limit gets `429` with problem type `https://w3id.org/spiegel/problem/rate-limited`, `Retry-After` equal to the window, `Cache-Control: no-store`, and the event is counted per tenant and kind (`MetricsRecorder.recordRateLimited`, NFR-OPS-05). The client's address is used only as a counter key, never logged (ADR 0018).
- **Client identification is by address only.** The first `X-Forwarded-For` address when the request comes from a configured trusted proxy or loopback, otherwise the remote address. **Observation (gap G1):** NFR-OPS-08 prescribes that *an authenticated client is identified by its identity*; the filter keys on the address alone, so authenticated users behind one shared address (corporate NAT, proxy) share one budget. See R6.
- **Kinds.** The kind is the endpoint kind whose path starts with the request's first segment; a `/sparql` path counts as the `sparql` kind, an unmatched path as `other`.
- **Limits** (`RateLimitProperties`): shared default **600 requests per minute** per client, tenant and kind; the `sparql` kind is stricter by default at **60 per minute**; fixed window of **60 seconds** (also the `Retry-After` value); per-tenant overrides under `spiegel.defaults.limits` / per tenant; the configured limit is **divided over the configured number of nodes** and each node counts in memory in a fixed window (`RateLimiter`, at most 100 000 counters) — the phase-1 approximation NFR-OPS-08 allows.
- **The reverse proxy only protects against floods** (ADR 0022); SPieGeL enforces these limits itself.

## 3. What phase 2 would add — traffic patterns and load estimates

Two phase-2 capabilities add browser→SPieGeL traffic:

**P1 — VoID-driven autocompletion on `/sparql`.** Candidate patterns, per active editor user:

| Pattern | Mechanism | Requests per minute while editing | Against the 60/min `sparql` budget |
|---|---|---|---|
| A — one description fetch per editor session | fetch the service description once at editor open, cache client-side for the session, filter client-side | ≈ 1–2 | fits comfortably |
| B — debounced lookups | a lookup per pause in typing, debounce ≥ 500 ms | up to ≈ 120 while typing continuously | exceeds; the user 429s themselves |
| C — per keystroke | a lookup per character | ≈ 300–600 | far beyond; unusable |

Two verified facts shape P1:

- **The service description today carries no class/property inventory and no cache validators.** `SparqlEndpointHandler.serviceDescription` builds the `sd:Service` model per request (endpoint, languages, formats, dataset description, SHACL prefix declarations) and answers without `ETag` or `Cache-Control`. Autocomplete data therefore either requires a **server-side extension of the service description** (a class/property inventory — phase-2 scope, to be specified) or **SPARQL queries against `/sparql` itself** (`SELECT DISTINCT ?class …`), which spend not just request budget but query time-out and store capacity (NFR-OPS-02, NFR-PERF-03).
- **Pattern A needs client-side session caching at minimum**, because without validators every repeat load is a full 200 with a rebuilt model. Adding `ETag` (and a deliberate `Cache-Control`) to the service description is a small, separable phase-2 work item (R3).

**P2 — Comunica engine on the island (federated `/editor`).** A federated query fans out from the visitor's browser to every selected source; each hit counts on **that domain's** `sparql` kind under **the visitor's address**. One query plan can produce bursts of many requests across sources in seconds. The mitigations are ADR 0025 decision 4's polite fetch (a few concurrent requests per domain, honour `Retry-After` on `429`/`503`, an overall time-out the visitor can cancel) and decision 5 (the `/sparql` limit chosen with federation in mind and **checked in a spike with typical federated queries** — that spike has not been run yet).

## 4. Analysis against NFR-OPS-08

- **The mechanism contains the load by construction.** Every autocomplete or federation request passes the filter before any query runs, so no pattern can create unbounded store load; the risk is user experience (a user 429ing themselves) and shared budgets, not runaway load.
- **Pattern A fits the shipped defaults; B and C do not.** At 60 requests per minute per client and tenant, one cached description fetch per session is noise; debounced or per-keystroke lookups exhaust a single user's budget within a minute of continuous typing. Phase 2 must therefore be designed as pattern A (R1), not as a generic "autocomplete fetches on demand".
- **Shared addresses share budgets (G1).** Behind one NAT or proxy address, all users together have 60 `sparql` requests per minute; an editor population behind one address can exhaust the budget for everyone, including plain query submissions. NFR-OPS-08's identity rule for authenticated clients would separate them; the current filter does not implement it.
- **The per-node approximation multiplies bursts.** With `nodes = n`, a burst spread over nodes can reach roughly `n ×` the intended global limit within one window; NFR-OPS-08 accepts this for phase 1, and the assessment sees no reason to change it for phase 2, but the spike (R5) should measure with the real node count.
- **Federation load lands on each domain's own budget.** SPieGeL-as-portal does not add a server-side hop; the polite fetch and per-domain concurrency caps are the only controls, which is exactly why ADR 0025 decision 4 gates phase 2.

## 5. Recommendations (proposals for the product owner, not yet decided)

- **R1 — Design phase-2 autocomplete as pattern A.** One service-description fetch per editor session, cached client-side, filtered client-side; no per-keystroke or per-pause fetches. If a lookup is unavoidable, debounce ≥ 500 ms and cap concurrency at 1–2 (the polite-fetch pattern).
- **R2 — Honour `429` and `Retry-After` client-side.** On a `429` the island stops fetching, surfaces the status in the existing `aria-live` region and retries only after `Retry-After` (ADR 0025 decision 4 pattern).
- **R3 — Add cache validators to the service description in phase-2 scope.** `ETag` over the built model plus a deliberate `Cache-Control`, so repeat loads are conditional requests; specify the class/property inventory extension at the same time (FR-META-03 amendment if the inventory is published there).
- **R4 — Keep autocomplete traffic in the `sparql` kind.** It already classifies that way via the `/sparql` path; do not create a lighter kind. Operators who need headroom raise the tenant's `sparql` limit deliberately through configuration.
- **R5 — Run the measurement spike before raising any limit.** Use the existing per-tenant/per-kind metrics (`recordRateLimited` and request counts) in a spike with typical autocomplete sessions and typical federated queries (ADR 0025 decision 5), at the real node count; only then decide whether 60/min per client is the right `sparql` default.
- **R6 — Assess the identity gap (G1) as its own follow-up.** NFR-OPS-08 prescribes identity for authenticated clients; the filter keys on address only. Phase 2 should not silently inherit that gap for editor users behind shared addresses; closing it is a separate, small feature (the `AuthenticationFilter` runs after the rate-limit filter today, so the order needs a deliberate look).
- **R7 — Cap federation fan-out.** Limit the number of sources per query and the concurrency per domain in the polite fetch, with the overall time-out of ADR 0025 decision 4; coordinate the per-domain budgets with the domains whose data is federated.
- **R8 — No server-side change is required to satisfy this assessment gate itself.** The gate is this document plus the polite-fetch design plus the spike evidence of R5; the build of phase 2 stays gated until R1–R3 are designed into the island spec and R5 has run.

## 6. Gate conclusion

The rate-limit assessment gate of spec 096 phase 2 is **satisfied by this document** as the assessment artefact. Phase 2 itself remains **gated**: it may be built only after the product owner confirms R1–R3 (and decides R6), the polite fetch of ADR 0025 decision 4 is designed, and the measurement spike of R5/ADR 0025 decision 5 has run. No phase-2 code exists and none was started for this assessment.
