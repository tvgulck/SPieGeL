# SPARQL editor phase 2 — measurement and spike plan (not yet run)

- **Status:** Plan document. **The spike has not run; no code is changed and no phase-2 build is started.** This plan operationalises recommendation R5 of the [rate-limit assessment](sparql-editor-phase2-rate-limit-assessment.md) and decision 5 of [ADR 0025](../../adr/0025-federated-query-in-the-portal.md) ("the limit for `/sparql` is chosen with federation in mind, and checked in a spike with typical federated queries"). It is the measurement half of the design-first workflow; the design half is the [polite-fetch design](sparql-editor-phase2-polite-fetch-design.md).
- **Date:** 2026-12-25
- **Author:** implementation agent, on the standing instruction to work through the open list autonomously; all thresholds below are *proposed* go/no-go values to be confirmed with the product owner before the spike runs.

## 1. Purpose

The spike produces the evidence that decides two things:

1. **Design validation** — do the polite-fetch parameters of the [design](sparql-editor-phase2-polite-fetch-design.md) (pattern A session cache, per-origin concurrency cap, `Retry-After` handling, `ETag` revalidation, overall time-out) behave as designed under realistic load?
2. **Limit decision** (R5; ADR 0025 decision 5) — is the shipped **60 requests/minute per client and tenant** default for the `sparql` kind the right default once autocomplete sessions and typical federated queries exist, at the **real node count**? Only spike evidence may justify raising it; absent evidence, the default stands (R4).

The spike is a **measurement activity with throwaway harnesses** (scripts, browser automation, HAR logs) — not product code and nothing merged. Building the phase-2 feature itself remains gated until the product owner gives a green light after reviewing these results (assessment R8 and §6).

## 2. Questions the spike must answer

- **Q1.** What load does one pattern-A autocomplete session actually put on `/sparql` (requests, bytes, budget fraction)?
- **Q2.** Do the service-description `ETag`/`Cache-Control` validators (design §3.5) realise conditional requests in practice — i.e. what `304` rate is achieved on repeat loads of an unchanged description?
- **Q3.** What does a typical federated query fan out today (baseline, current `/editor` without polite fetch): requests per domain, peak concurrency per domain, `429`/`503` incidence, completion time?
- **Q4.** With the polite-fetch prototype harness active, do the same queries stay within per-origin concurrency caps, honour every `Retry-After` window, and complete in acceptable time — and what does visitor cancel cost?
- **Q5.** How does the per-node fixed-window approximation multiply bursts at the **real node count** n (assessment §4: up to ~n× the intended global limit within one window)?
- **Q6.** What happens behind a **shared address** (G1 scenario): how quickly do k concurrent editor sessions behind one NAT address exhaust the 60/min `sparql` budget, including for plain query submissions? (Evidence for the separate G1 follow-up, R6 — not a fix in this spike.)

## 3. Measurements

All server-side numbers come from the **existing per-tenant/per-kind metrics** — request counts and `MetricsRecorder.recordRateLimited` (NFR-OPS-05) — plus reverse-proxy/`RateLimitFilter` logs where already emitted; **no new server instrumentation is built for the spike**. Client-side detail (per-origin timing, concurrency, header values) comes from browser automation HAR logs and the harness's own counters.

| ID | Measurement | Method | Proposed pass threshold |
|---|---|---|---|
| **M1** | Autocomplete session load (Q1) | Harness drives a 10-minute continuous-editing session against a test tenant with the pattern-A prototype: count requests to the service description, bytes transferred, and the session's share of the 60/min `sparql` budget | ≤ 2 description requests per session; 0 requests triggered by typing; ≤ 5 % of the per-minute budget while editing continuously |
| **M2** | Validator realisation (Q2) | Repeat loads/reloads of an unchanged service description with `If-None-Match`; count `200` vs `304` and bytes saved; repeat after a deliberate description change to confirm the tag changes | `304` rate ≥ 95 % when unchanged; `200` with new `ETag` after a change (100 %) |
| **M3** | Federation baseline (Q3) | Run the agreed set of typical federated queries (§4) on the current `/editor` without polite fetch; record per-domain request counts, peak concurrency, `429`/`503` events with their `Retry-After` values, total time | Recorded as-is — this measurement documents the problem; no pass threshold |
| **M4** | Polite-fetch behaviour (Q4) | Same query set through the prototype polite fetch: per-origin concurrency trace, requests during `Retry-After` windows, retries per request, completion-time delta vs M3, cancel latency | Concurrency never above cap (2); **zero** requests to an origin during its `Retry-After` window in 100 % of observed `429`/`503` events; ≤ 3 retries per request; cancel stops all in-flight/queued requests within 1 s; p95 completion-time increase vs M3 ≤ 50 % |
| **M5** | Node-count multiplication (Q5) | Repeat M3/M4 against the deployment at its **real node count n**; compare effective per-client allowance observed vs configured limit | Recorded; result feeds the limit decision (§5) — no pass threshold, but any observed multiplication beyond ~n× is reported as a finding |
| **M6** | Shared-address scenario (Q6) | Simulate k = 5 and k = 20 concurrent editor sessions from one client address (test tenant, harness); measure time until the shared 60/min `sparql` budget is exhausted and whether plain query submissions start receiving `429` | Recorded as evidence for the G1 follow-up (R6); no pass threshold — the outcome informs prioritisation, not a phase-2 change |

## 4. Method

- **Environment.** A staging deployment of the current mainline at the **real node count**, with test tenants configured at the shipped defaults (600/min shared, 60/min `sparql`, 60 s fixed window). No production tenant is loaded by the spike.
- **Typical query set.** Agreed with the product owner before the spike: *proposed* 5–10 federated queries of the shapes ADR 0025 names (per-triple-pattern fan-out, `ASK`/count source discovery, joins across 2–5 sources), plus one autocomplete session script per M1. "Typical" is recorded explicitly so the evidence is interpretable later.
- **Federated targets.** Only public endpoints of domains that have been **informed and agreed** (R7); the spike's own traffic — baseline included — runs through the prototype polite fetch wherever the measurement allows, and the M3 baseline is kept small and announced. Domains that decline are excluded and recorded as a coverage limitation.
- **Harnesses.** Throwaway browser-automation scripts and a small Node harness implementing the design's polite-fetch rules; HAR logs per run; all harness code lives outside the product tree and is not merged. Where a measurement needs the server-side validators (M2), a **throwaway patch** on a staging build provides them; that patch is spike scaffolding, not the phase-2 build, and is discarded afterwards.
- **Repeats.** Each measurement runs at least 3 times; results are reported as p50/p95 with the raw counts attached.
- **Time box.** *Proposed:* 3 working days including write-up; a measurement that cannot be made honestly in the box is recorded as **not measured**, per repository convention.

## 5. Go/no-go criteria and the limit decision

Proposed thresholds (to be confirmed before the spike runs):

- **GO for the autocomplete design** if M1 and M2 meet their thresholds — pattern A plus validators keep autocomplete at noise level against the shipped defaults.
- **GO for the federation design** if M4 meets its thresholds — the polite fetch contains fan-out and honours every `Retry-After` window.
- **Limit decision** (R5; ADR 0025 decision 5): if, at the real node count, the typical query set with the polite fetch active keeps a single visitor within the 60/min `sparql` budget at every target domain (M4/M5), the default is **confirmed**. If not, the spike report proposes a specific per-tenant or default change **with the measured numbers attached** — and that change is a separate product decision, not part of any phase-2 build.
- **M6 outcome** is attached to the G1 follow-up (R6) as its evidence base; whatever it shows, it does not widen phase-2 scope.
- Any threshold miss is recorded honestly with numbers; a miss does not get silently re-thresholded after the fact.

## 6. Risks

| Risk | Mitigation |
|---|---|
| Spike traffic itself impolite towards federated domains | Informed domains only (§4); polite-fetch harness for all but the small announced M3 baseline; R7 coordination |
| Staging differs from production (node count, data size, latency) | Real node count is mandatory (M5); differences recorded as limitations |
| Throwaway validator patch (M2) diverges from what a real build would do | Patch implements exactly design §3.5; divergence risk recorded; the phase-2 build re-verifies AC-PF-3 |
| Harness bugs masquerading as design flaws (or vice versa) | HAR logs attached to every run; results reviewable against raw traces |
| Scope creep from "spike" into "phase-2 build" | Hard rule: harnesses are throwaway and unmerged; any product code requires the green light of §7 |
| Shared-address simulation (M6) mistaken for a G1 fix | M6 is evidence only; G1 remains a separate follow-up with its own decision (R6) |

## 7. Explicit non-goals

- **No phase-2 product code** — no autocomplete, no Comunica-on-island feature code, no merged server change; the spike's scaffolding is discarded.
- **No limit change decided by the spike alone** — the spike proposes; the product owner decides (R5).
- **No G1/identity fix**, no rate-limit mechanism change, no new endpoint kind (R4, R6).
- **No load test of production tenants** and no unannounced traffic to third-party domains.
- **No new server instrumentation** built for the spike; existing NFR-OPS-05 metrics plus client-side logs suffice (§3).
- **No Maven or product build runs as part of this plan document**; this document changes documentation only.

## 8. After the spike

1. Results are written up as a spike report next to this plan, with raw numbers per measurement M1–M6 and every "not measured" named.
2. The report is reviewed against §5; the product owner then gives — or withholds — the **explicit green light** for a phase-2 build.
3. Only with that green light does phase 2 (autocomplete per design §3.4, validators per design §3.5, Comunica engine with the polite fetch per design §3.1–3.3) enter implementation, starting from the post-089 revalidation points of ADR 0124 decision 9 and updating spec 096 with the inventory amendment of R3.
4. Without the green light, phase 2 remains gated and no phase-2 code exists.
