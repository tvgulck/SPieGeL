# SPARQL editor phase 2 — polite-fetch design (gated, not built)

- **Status:** Design document. **No code is changed by this document and no phase-2 build is started.** It designs the polite fetch that [ADR 0025](../../adr/0025-federated-query-in-the-portal.md), decision 4, owns and that [spec 096](../../specs/096-sparql-editor-island/spec.md) phase 2 and [ADR 0124](../../adr/0124-sparql-editor-island-design.md), decision 5, gate on, together with the [rate-limit assessment](sparql-editor-phase2-rate-limit-assessment.md). The workflow is **design + measurement plan first**: only after the companion [spike plan](sparql-editor-phase2-spike-plan.md) has run and its results are reviewed does the product owner give a green light for a phase-2 build.
- **Date:** 2026-12-25
- **Author:** implementation agent, on the standing instruction to work through the open list autonomously; the parameter values marked *proposed* are design proposals to be validated by the spike and confirmed with the product owner before phase 2 is built.

## 1. Purpose and position in the gate

Spec 096 gates phase 2 (VoID-driven autocompletion on `/sparql`, Comunica engine on the island) on *the polite fetch of ADR 0025 decision 4 and a rate-limit assessment (NFR-OPS-08)*. The [rate-limit assessment](sparql-editor-phase2-rate-limit-assessment.md) delivered the assessment and its recommendations R1–R8; this document is the polite-fetch design those recommendations point to. It covers both phase-2 traffic patterns the assessment identified:

- **P1 — VoID-driven autocompletion** on `/sparql`, designed as **pattern A** (R1): one service-description fetch per editor session, cached client-side, filtered client-side.
- **P2 — Comunica federation** on `/editor`, designed as the **polite `fetch` wrapper** of ADR 0025 decision 4: bounded concurrency per domain, `Retry-After` honoured on `429`/`503`, an overall time-out the visitor can cancel.

Both patterns share one client-side fetch layer (§3), so the island has a single place that behaves politely towards every domain it talks to — SPieGeL's own and federated ones. The design changes no server behaviour except the service-description cache validators of R3 (§3.5); the rate-limit mechanism itself is untouched (§3.7).

## 2. Approved decisions this design implements

| Decision | Source | Design response |
|---|---|---|
| Autocomplete is pattern A: one cached description fetch per session, client-side filtering; no per-keystroke or per-pause fetches | Assessment R1 | §3.4 |
| Honour `429` and `Retry-After` client-side: stop fetching, surface the status, retry only after `Retry-After` | Assessment R2; ADR 0025 decision 4 | §3.3 |
| `ETag` (and a deliberate `Cache-Control`) on the service description is **in phase-2 scope** | Assessment R3 | §3.5 |
| Autocomplete traffic stays in the `sparql` kind; no lighter kind, no silent limit raise | Assessment R4, R5; ADR 0025 decision 5 | §3.7 |
| Federation fan-out is capped: sources per query, concurrency per domain, overall time-out | Assessment R7; ADR 0025 decision 4 | §3.2, §3.6 |
| No exception for federation; the `/sparql` limit is checked in a spike with typical federated queries | ADR 0025 decision 5; assessment R5 | companion [spike plan](sparql-editor-phase2-spike-plan.md) |
| Identity gap G1 (address-only client keying) is a **separate follow-up**, not phase-2 scope | Assessment R6 | §6 non-goals; §5 risks |
| Design + measurement plan first; **no phase-2 build until the product owner gives a green light after the spike results** | Assessment R8 and §6; spec 096 phase gate | §7 |

## 3. Design

### 3.1 One polite-fetch layer, two consumers

The island gains one client-side module — the **polite fetch** — wrapped around the browser `fetch` API. Both phase-2 consumers use it and no other request path:

1. the **autocomplete description fetch** (§3.4), a plain `fetch` of the service description;
2. the **Comunica engine** on `/editor`, through Comunica's custom-`fetch` hook (ADR 0025 decision 4), so every subquery request the engine fans out passes the same politeness rules.

Comunica's own retry options (`httpRetryCount`, `httpRetryDelay`) are **disabled** when the polite fetch is in place: retrying is the polite fetch's single responsibility (§3.3), and two retry layers would multiply requests against the limits the polite fetch exists to respect.

The module is part of the island script, served from SPieGeL's own host under the existing pinning and CSP rules (ADR 0124 decisions 6–7; ADR 0025 decision 6). It introduces no inline script and no third-party run-time fetch.

### 3.2 Bounded concurrency per domain

The polite fetch keeps a queue per target origin (scheme + host + port) and allows at most **N = 2 concurrent requests per origin** (*proposed*; the spike measures 2 against 4, §5). Requests beyond the cap wait in the queue. This applies to federation fan-out (R7) and to any repeated description fetches; pattern A's single fetch never reaches the cap on its own.

The number of **sources per federated query** is capped separately in the editor UI (*proposed*: 5, visitor-adjustable downward), because each added source multiplies total requests even at bounded concurrency (assessment §3, P2).

### 3.3 `429` and `503`: honour `Retry-After`, then retry

On a response with status `429` or `503` for a given origin, the polite fetch:

1. **stops sending requests to that origin immediately** — queued requests for that origin stay queued;
2. reads the `Retry-After` header (`delta-seconds` or HTTP-date, RFC 9110) and **waits at least that long** before releasing the origin's queue again; SPieGeL itself always sends `Retry-After` equal to the window on `429` (assessment §2) and on `503` (NFR-OPS-02);
3. if `Retry-After` is absent (possible with foreign federated domains), falls back to a conservative exponential backoff (*proposed*: 5 s, 15 s, 60 s, capped at 60 s);
4. retries the failed request **at most 3 times** (*proposed*); after that, the request fails and the editor reports which domain did not answer (ADR 0025 consequences);
5. **surfaces the status to the visitor** through the existing `aria-live` results region (ADR 0124 decision 8 pattern): the text comes from the `InterfaceTexts` bundles and states that the domain asked for a pause and when fetching resumes (R2).

While an origin is in its `Retry-After` wait, **zero** requests go to that origin — this is the measurable core of R2 and a spike acceptance criterion.

### 3.4 Autocomplete as pattern A: one cached fetch per session

Per R1, autocompletion is designed so that **typing never causes a request**:

- When the island initialises on `/sparql`, it fetches the service description **once** (through the polite fetch, §3.1) and stores the parsed class/property inventory in a **session-scoped cache** (in-memory module state, mirrored to `sessionStorage` keyed by endpoint URL so a page reload within the same browser session revalidates instead of refetching, §3.5).
- All completion filtering happens **client-side** over the cached inventory. There is no per-keystroke fetch (pattern C) and no debounced per-pause lookup (pattern B); both are rejected by the assessment (§3, P1) and are not implemented.
- If a future requirement truly needs a server lookup, the design constraint is: debounce ≥ 500 ms, concurrency 1, through the polite fetch (R1's fallback) — as a design constraint only, not as built functionality.
- If the description fetch gets a `429`, the island announces it via `aria-live` (§3.3), retries once after `Retry-After`, and otherwise **leaves autocomplete off for the session**: the editor remains fully usable, because the island is progressive enhancement on the server-rendered form (ADR 0124 decision 2; NFR-UI-04).

The description response today carries no class/property inventory (assessment §3). The inventory extension is therefore part of phase-2 scope together with the validators (§3.5); its normative content (vocabulary, shape) is specified in the phase-2 amendment of spec 096 — and of FR-META-03 if the inventory is published in the dataset description — not in this document.

### 3.5 Service-description validators: `ETag` and `Cache-Control` (R3, phase-2 scope)

The only server-side change this design asks for is on `SparqlEndpointHandler.serviceDescription`:

- **Strong `ETag`** computed over the built `sd:Service` model (a hash of the canonical serialisation), so two builds of an unchanged description yield the same tag. The model must be built deterministically for the tag to be stable — a non-deterministic serialisation would make every `ETag` differ and `304` never occur; the spike measures the realised `304` rate (§5, risks).
- **Deliberate `Cache-Control`** (*proposed*: `no-cache`, i.e. store but always revalidate) so repeat loads become **conditional requests**: the client sends `If-None-Match` with the cached tag and an unchanged description answers `304 Not Modified` with no body.
- The class/property inventory extension (R3) is added to the same response in phase 2; because the `ETag` covers the whole model, an inventory change changes the tag and invalidates caches correctly.

This turns the assessment's "every repeat load is a full 200 with a rebuilt model" into a conditional request, and it is what makes the session cache of §3.4 cheap across reloads. No other endpoint gains validators in this design.

### 3.6 Overall time-out, visible and cancellable

Every polite-fetch operation carries an **overall time-out** (ADR 0025 decision 4): *proposed* 30 s for the single description fetch, 120 s for a federated query. The visitor sees the remaining time and a cancel control in the island chrome (bundle-sourced texts, keyboard-operable per ADR 0124 decision 8). Cancelling aborts all in-flight and queued requests of that operation immediately; the spike measures cancel latency (§5).

### 3.7 What deliberately does not change

- **The rate-limit mechanism** (`RateLimitFilter`, kinds, limits, per-node fixed window) is untouched. Autocomplete traffic already classifies as the `sparql` kind via the `/sparql` path and **stays there** (R4); no lighter kind is created.
- **No limit is raised.** Whether 60/min per client is the right `sparql` default is decided only from spike evidence (R5; ADR 0025 decision 5); operators who need headroom raise a tenant's `sparql` limit deliberately through configuration.
- **No federation exception**: the same limits apply to every client (ADR 0025 decision 5); the polite fetch is the only federation-specific control, next to the per-domain caps of §3.2.
- **No identity change.** The address-only client keying (gap G1) is a separate follow-up (R6); phase 2 must not silently inherit it for editor users behind shared addresses, which is why the spike measures the shared-address scenario as evidence for that follow-up — not as a fix here.
- **No credentials, no server-side federation, no `SERVICE`** (ADR 0025 decisions 1–2; ADR 0006; ADR 0011).

## 4. Acceptance criteria (design level)

Verified in the spike where marked *(spike)*, otherwise binding on the phase-2 build:

- **AC-PF-1** *(spike)*: one editor session causes at most 2 requests to the service description (initial fetch + at most one revalidation) and **zero** requests triggered by typing, continuous typing included.
- **AC-PF-2** *(spike)*: on every observed `429`, zero requests go to that origin during its `Retry-After` window, and the pause is announced in the `aria-live` region.
- **AC-PF-3** *(spike)*: a repeat load of an unchanged service description answers `304` and the client reuses its cached inventory; realised `304` rate ≥ 95 %.
- **AC-PF-4** *(spike)*: per-origin concurrency never exceeds the configured cap in any recorded trace, under federated load.
- **AC-PF-5** *(spike)*: the overall time-out fires at the configured value and visitor cancel stops all in-flight and queued requests within 1 s.
- **AC-PF-6**: the no-JavaScript baseline of `/sparql` and `/editor` is unchanged; a blocked or failed island script leaves no broken controls (ADR 0124 decision 2).
- **AC-PF-7**: the only server-side difference after phase 2 is the service-description `ETag`/`Cache-Control` (and the inventory content); no rate-limit, kind, identity or configuration change ships with it.
- **AC-PF-8**: all island chrome texts come from the `InterfaceTexts` bundles; CSP stays strict with no inline scripts (NFR-UI-03, ADR 0124 decisions 7–8).

## 5. Risks and mitigations

| Risk | Mitigation |
|---|---|
| **G1 shared-address budgets**: users behind one NAT/proxy address share one 60/min `sparql` budget; an editor population can exhaust it for everyone (assessment §4) | Pattern A keeps per-session volume at noise level (§3.4); the spike quantifies the shared-address scenario as evidence for the **separate G1 follow-up** (R6), which needs a deliberate look at filter order (`AuthenticationFilter` runs after the rate-limit filter today) |
| **Unstable `ETag`** from a non-deterministic model build → `304` never occurs, validators become decoration | Hash over a canonical serialisation; spike measures the realised `304` rate (AC-PF-3) before the build is approved |
| **Foreign domains** send no `Retry-After`, or an HTTP-date the client misparses | Fallback backoff (§3.3); spike records which federated domains send which header |
| **Double retry** (Comunica's own `httpRetryCount` plus the polite fetch) multiplying requests | Comunica retries disabled; the polite fetch is the single retry owner (§3.1) |
| **Per-node approximation multiplies bursts** (~n× the intended global limit within one window) | Accepted for phase 1 by NFR-OPS-08; the spike measures at the real node count (assessment §4, R5) |
| **Federation targets are third-party domains** whose operators did not expect spike traffic | Spike coordinates with the domains whose data is federated (R7) and keeps even its baseline measurement small and announced; see the [spike plan](sparql-editor-phase2-spike-plan.md) |
| **Scope creep**: polite fetch growing into a general HTTP middleware or server-side component | Non-goals (§6); the module is island-local and fetch-shaped only |

## 6. Explicit non-goals

- **No phase-2 build.** This document designs; it builds nothing. Autocomplete, the Comunica engine on the island, and the server-side validators are built only after the spike runs and the product owner gives a green light (§7).
- **No identity-gap fix.** G1 (R6) is a separate follow-up with its own decision; nothing here changes client identification.
- **No rate-limit, kind, or limit-value changes**, and no raising of the 60/min `sparql` default before spike evidence (R4, R5).
- **No specification of the inventory's normative content** — that is the phase-2 spec-096/FR-META-03 amendment (R3); this document designs only the fetch, cache and validator mechanism around it.
- **No federation over private data, no credentials, no server-side federation, no `SERVICE` support** (ADR 0025 decisions 1–2).
- **No new endpoint kind, no new tenant configuration, no reverse-proxy change** (ADR 0022 stands: SPieGeL enforces its own limits).
- **No changes to any other feature's documents or code** — in particular none to the emission-order work owned elsewhere.

## 7. Workflow and gate status

1. **Design + measurement plan (this document and the [spike plan](sparql-editor-phase2-spike-plan.md))** — the current step; no code.
2. **Product-owner confirmation** of the design and the proposed parameter values (R1–R3 confirmed, R6 decided as follow-up).
3. **Spike runs** per the spike plan (R5; ADR 0025 decision 5), using throwaway measurement harnesses, not product code.
4. **Spike results recorded** and reviewed against the acceptance criteria of §4 and the spike plan's go/no-go thresholds.
5. **Green light**: only an explicit product-owner go after step 4 starts a phase-2 build. Absent that green light, phase 2 remains gated and no phase-2 code exists.

The rate-limit assessment's gate conclusion (§6 there) is thereby operated as intended: assessment ✔, polite-fetch design ✔ (this document), spike evidence ☐, build ☐.
