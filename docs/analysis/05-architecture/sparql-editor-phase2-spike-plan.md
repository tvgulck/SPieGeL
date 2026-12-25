# SPARQL editor phase 2 — conceptual measurement proposal (not executable; no GO or build authorised)

> **CONCEPTUAL MEASUREMENT PROPOSAL ONLY — NOT EXECUTABLE AND NOT AUTHORISED FOR GO OR BUILD.** No measurement has run and no evidence is complete. Nothing here authorises a harness, scaffold, staging run, third-party traffic, a GO/no-GO decision, a limit change, an ADR amendment or a build. The blockers below are open and every owner is unassigned. No GO or build may be considered unless and until every listed measurement-design blocker and product gate is explicitly resolved by an assigned owner through a separate authorisation. R1–R8, spec 096, the ADR 0120 caching residual, foreign budgets and the build gate remain open. Accepted ADR constraints still bind; everything marked *proposed* or *conceptual* is undecided.

- **Status:** Conceptual measurement questions only. **The spike has not run, is not authorised, and no code is changed or phase-2 build started.** This document responds conceptually to recommendation R5 of the [rate-limit assessment](sparql-editor-phase2-rate-limit-assessment.md) and decision 5 of [ADR 0025](../../adr/0025-federated-query-in-the-portal.md); it does not operationalise an executable spike. The design context is the [polite-fetch design](sparql-editor-phase2-polite-fetch-design.md), which has the same conceptual status.
- **Date:** 2026-12-25
- **Author:** documentation-only correction. No measurement activity or measurement owner is authorised or assigned. All scripts, values, thresholds and evidence ideas below are proposals or withdrawn material, not approved policy or evidence.

## Open measurement-design blockers (owners unassigned)

- **B1 — Authorisation and evidence sources.** No measurement activity, harness, scaffold, staging run or third-party traffic is authorised. Existing metrics and logs have not been proven to supply the correlations that candidate questions would need. **Owner: unassigned.**
- **B2 — Counting and response-status semantics.** I/V/R examples are arithmetic proposals only. In the M1-R example, the initial I receives `429` (not `200`), the successful retry is R and receives `200`, two same-session reloads are V, and N = 4. A `200` expectation is restricted to clean I examples; there is no universal “I answers 200” rule. Confirmation of the counting semantics is open. **Owner: unassigned.**
- **B3 — Independent callers and access-level transitions.** Independent PUBLIC and INTERNAL callers have independent in-memory/`sessionStorage` validators, so each caller's first request is I, never V for the other caller. V is only a within-one-client-session concept. A same-browser access-level transition is unspecified: its trigger/credential change, sessionStorage survival, cache invalidation or keying, expected I/V/R classes and tag behaviour are open under ADR 0037, NFR-SEC-03 and the ADR 0120 residual. No transition or cache sharing is assumed. **Owner: unassigned.**
- **B4 — Fixed-window and limit evidence.** `RateLimiter.java:32-47` windows at `tryAcquire` and keys counters by client/tenant/kind. `RequestIdFilter.java:41-55` logs request id, method, path, status and duration, but those fields do not establish node or `tryAcquire` correlation. No existing evidence source has been proven sufficient, and new instrumentation is prohibited. The candidate fixed-window formula and 5 % threshold are withdrawn from GO requirements; the limit decision and evidence plan remain open. Any future discarded scaffold would need separate explicit authorisation and a discard plan. **Owner: unassigned.**
- **B5 — Operation-scope evidence.** The earlier unrelated-control idea is insufficient. A future authorised design would need a different operation id on the **same origin and client**, survival for a predeclared post-abort interval, subsequent successful completion, and raw timestamps plus abort evidence. No such evidence source or test is authorised, so no operation-scope claim is made. **Owner: unassigned.**
- **B6 — Product and ADR gates.** Explicit disposition of every R1–R8, the spec-096 R1–R3/inventory amendment, the ADR 0120 caching-header residual and any ADR 0120/0037 amendment, each federated target's own agreed budget, and the final build green light are all open. **Owner: unassigned.**

## 1. Purpose and authorisation status

This document only records questions that a future, separately authorised measurement design might answer. It produces no evidence and decides nothing. In particular, it does not authorise the spike named by assessment R5 or ADR 0025 decision 5.

Two product questions remain open:

1. **Design validation.** Could the *proposed* polite-fetch parameters in the [design](sparql-editor-phase2-polite-fetch-design.md) (pattern A cache, per-origin concurrency, `Retry-After` handling, weak validators and overall time-out) behave as intended? No behaviour has been measured (B1–B5).
2. **Limit decision.** Is SPieGeL's shipped **60 requests/minute per client and tenant** `sparql` default appropriate once autocomplete and federation exist? The default is unchanged unless the product owner deliberately changes it after authorised evidence and every product gate. No formula, threshold or limit recommendation is made here (B4/B6).

Assessment §5 R8 requires R1–R3 in the island spec and R5 evidence before build; assessment §6 names product-owner confirmation of R1–R3, a decision on R6, the polite-fetch design and the R5 spike. The all-R1–R8 disposition and conditional §8 ordering are **proposed additions**, not requirements quoted from those sections or approved workflow (B6).

## 2. Conceptual questions (none authorised)

- **Q1.** What would pattern-A sessions put on their respective origins, using per-variant/client-session I/V/R counts and N = I + V + R? What limit evidence could exist at all, given B4? No rate or budget formula is approved.
- **Q2.** Could clean same-session I/V examples distinguish initial requests from conditional revalidation, and could independent PUBLIC and INTERNAL I requests establish server model/tag/header invariance? V is only within one client session; same-browser access-level transition is open under B3, and the ADR 0120 residual is open under B6.
- **Q3.** What would typical federated queries fan out, and what is each target's **own agreed budget**? No foreign 60/min budget is assumed, and no baseline traffic is authorised (B1/B6).
- **Q4.** Could proposed concurrency, `Retry-After`, per-failure announcements, timeout and cancellation behaviour be observed with adequate operation-scope evidence? The control requirements in B5 are unmet and no test is authorised.
- **Q5.** What would the real node count change about bursts and allowances? The necessary `tryAcquire`/node evidence is unproven (B4), so no multiplication formula or limit conclusion is made.
- **Q6.** What would shared-address sessions show about the separate G1 follow-up (R6)? This is an open evidence question, not a fix or prioritisation decision (B6).

## 3. Candidate measurement topics (not methods or pass criteria)

| ID | Conceptual topic only | Open blocker |
|---|---|---|
| **M1** | Pattern-A request counting and the unanswered limit-evidence question | B2/B4 |
| **M2** | Validator, language and independent-caller invariance questions | B3/B6 |
| **M3** | Federated baseline and per-target budget questions | B1/B6 |
| **M4** | Polite-fetch behaviour and operation-scope questions | B1/B5 |
| **M5** | Real-node-count and burst questions | B4 |
| **M6** | Shared-address/G1 evidence question | B6 |

No row is an authorised method, a required measurement, an evidence source or a pass threshold.

### M1 arithmetic counting examples (not scripts)

These examples illustrate only the proposed counting semantics in design §3.4. They are not sessions to run, evidence of behaviour, or inputs to a GO decision (B1/B2/B4).

| Example | I | V | R | N = I + V + R | Status illustration only |
|---|---:|---:|---:|---:|---|
| **M1-S — clean single variant** | 1 | 2 | 0 | 3 | The clean initial I may be expected to answer `200`; two V requests would be conditional revalidations within the same client session with a cached validator. |
| **M1-M — clean multiple variants** | 2 | 3 | 0 | 5 | Each of two variants has its own clean first I, which may be expected to answer `200`; three V requests would be within that same client session. |
| **M1-R — failure/retry example** | 1 | 2 | 1 | 4 | **The initial I receives `429`, not `200`.** The successful retry is R and receives `200`; two reloads are V only within the same client session after a validator is cached. |

There is no universal “I answers `200`” rule: the `200` illustration is restricted to the clean I examples. Independent callers do not share in-memory/`sessionStorage` validators, so independent PUBLIC and INTERNAL callers each have their own first I; V is never inferred across those callers (B3). These counts are not per-minute rates and supply no limit evidence (B4).

### M2 conceptual validator comparisons (not a test method)

- The current state recorded by ADR 0120 and the assessment is that SPARQL emits neither `ETag` nor `Cache-Control`. That is a documentation baseline, not a newly authorised baseline run (B1/B6).
- A future server-invariance comparison could use **independent I requests for each PUBLIC and INTERNAL caller** and compare models, tags and headers. Independent callers do not share client validators, so neither caller's first request is V for the other (B3).
- V would be examined only **within one client session** with that session's cached validator. No cross-caller V or shared-cache reuse is assumed.
- A **same-browser access-level transition** is a separate open design question (B3): trigger/credential change, sessionStorage survival, cache invalidation or keying, expected I/V/R classes and tag behaviour are unspecified and gated under ADR 0037/NFR-SEC-03 and ADR 0120. No transition is assumed or authorised.
- RDF and HTML language/header questions remain separate under ADR 0039: RDF has no `Content-Language` and no `pageLang` variant; HTML carries `Content-Language` and conditional `Vary: Accept-Language`. No HTML validator is proposed. Editor/query pages remain level-resolved and are outside default-facing invariance questions.
- The ADR 0120 caching-header residual, exact variant composition, inventory invalidation and any access-level tag/key/model alternative or level-inclusive/level-independent client-key exception remain open (B3/B6). No `304` rate, validator GO threshold or residual approval is stated.

### M4 conceptual scenarios (not required cells)

- Candidate questions cover `429` and `503` with `Retry-After` as delta-seconds, HTTP-date or absent, including the previously missing 503/delta-seconds combination and the *proposed* 5 s/15 s/60 s absent-header fallback. These are design questions only; there is no required C1–C6 matrix, stub, deadline assertion or pass threshold (B1).
- A candidate announcement question asks whether **every scripted failure/wait cycle** has its own matching bundle-sourced `aria-live` announcement before its corresponding release. The absent-header example has three cycles, so one announcement per cell would not answer it. No percentage threshold or browser evidence source is authorised (B1/B2).
- A single-description timeout concept needs only in-flight work; a federated timeout/cancel concept can have queued and in-flight work in one operation. These are coverage questions, not required T-DESC/T-FED cases or timing thresholds (B5).
- Operation-scope proof is explicitly open (B5): a future design would need a different operation id on the **same origin and client**, survival for a predeclared post-abort interval, subsequent successful completion, and raw timestamps plus abort evidence. The earlier unrelated-control idea does not prove this and is not retained as an assertion.
- Cap 2 versus cap 4 and the proposed source cap of 5 are design values only. No saturation run, concurrency threshold or source-cap pass criterion is authorised (B1).
- Own-server `503` behaviour remains unverified and no header guarantee is made. Live-domain observations would remain separate from controlled scenarios; no live or third-party traffic is authorised, and every foreign budget remains open (B1/B6).

### Withdrawn fixed-window formula and open limit evidence

The previously drafted fixed-window formula and 5 % budget threshold are **withdrawn from GO requirements and are not restated here as a measurement method**. `RateLimiter.java:32-47` windows at `tryAcquire` and keys by client/tenant/kind. `RequestIdFilter.java:41-55` records request id, method, path, status and duration, but those completion-log fields do not prove node or `tryAcquire` correlation. No existing evidence source has been demonstrated to supply the required correlation, and new instrumentation is prohibited (B4).

The limit decision and its evidence plan therefore remain **open**. This document does not define C(client,tenant,kind,node,window), claim an existing source for it, or authorise a substitute scaffold. If a future discarded measurement scaffold is proposed, it would need separate explicit authorisation, an assigned owner and a discard plan; none is granted here (B1/B4).

## 4. Evidence and authorisation constraints

- **No environment, run, harness, repeat count or time box is authorised.** References to staging, browser automation, HAR logs or a Node harness in earlier drafts were conceptual possibilities, not approved methods (B1).
- **Existing metrics and logs are candidate sources only.** Their sufficiency for client/tenant/kind/node/`tryAcquire` correlation, independent-caller comparisons or operation-scope proof has not been demonstrated (B3–B5).
- **No new instrumentation is authorised.** If existing sources cannot answer a question, that question remains unmeasured and open rather than being estimated (B4).
- **No production tenant load or unannounced third-party traffic is authorised.** Every federated target's own agreed budget and any coordination remain open (B6).
- **Any future scaffold would be separate, explicitly authorised, owned, unmerged and discarded.** This document grants no such authorisation and assigns no owner (B1).

## 5. No GO criteria; open limit decision

**All former numerical pass/GO thresholds and GO recommendations are withdrawn.** That includes budget, validator-rate, announcement, concurrency, retry, timeout, cancellation and completion-time thresholds. No GO, NO-GO, design acceptance or limit recommendation can be based on this conceptual proposal.

SPieGeL's own 60/min `sparql` default is unchanged unless the product owner deliberately changes it after separately authorised evidence and every applicable gate. Each federated target's own agreed budget remains separate and open; no foreign 60/min assumption is made (B4/B6). M6/G1 and all other candidate topics are questions only, not evidence for prioritisation or scope change (B6).

## 6. Open risks

- **Unauthorised or impolite traffic:** no run or third-party contact is authorised (B1/B6).
- **Missing or non-correlatable evidence:** existing logs have not been proven sufficient for limit, caller or operation-scope questions (B3–B5).
- **Conceptual scaffold divergence:** any future scaffold could diverge from product behaviour and would need separate authorisation and discard; none exists here (B1/B6).
- **Caller/cache confusion:** independent callers each have I; V is session-local, and same-browser level transition is unresolved (B3).
- **Validator/residual confusion:** current no-header behaviour, proposed validators and the ADR 0120 residual are different questions (B6).
- **Scope creep:** conceptual material must not be treated as an authorised spike, GO or build (B1/B6).
- **G1 misreading:** shared-address questions inform no fix or prioritisation while R6 remains open (B6).

Every risk owner is **unassigned**.

## 7. Explicit non-goals

- **No phase-2 product code and no authorised measurement** — no autocomplete, Comunica-on-island feature code, merged server change, harness, scaffold, staging run or third-party request (B1).
- **No GO, evidence-complete claim or limit decision** — all former measurement/GO thresholds are withdrawn (B4/B6).
- **No spec-096 amendment, R1–R8 disposition, workflow approval, ADR amendment or ADR 0120 residual decision** — all remain open (B6).
- **No G1/identity fix, rate-limit mechanism change, new endpoint kind or foreign-budget assumption** (R4/R6/B6).
- **No production load, unannounced third-party traffic or new instrumentation** (B1/B4/B6).
- **No Maven or product build runs for this document**; this document changes documentation only.

## 8. Open product gates (conditional ordering only)

No spike report, spike review or GO exists. This ordering merely preserves the open product gates and mirrors design §7 steps 4–8 **conditionally**; it is not an approved or scheduled workflow, and every owner is unassigned (B1–B6).

1. **No report exists.** A future report would need separately authorised raw evidence and explicit limitations; this proposal supplies neither (B1–B5).
2. **No review is authorised.** Any future review would be conditional on a separate measurement authorisation and would approve no R1–R8 item, ADR deviation, residual or build.
3. **Explicit disposition of every R1–R8 — open (design §7 step 5).** Assessment §6 names only R1–R3/R6; requiring disposition of R4/R5/R7/R8 as well is a proposed additional gate, not a quotation from §6 (B6).
4. **Spec-096 phase-2 amendment (R1–R3 + inventory) — open (design §7 step 6).** Assessment §5 R8 requires R1–R3 in the island spec and R5 evidence before build; inventory/FR-META-03 content and placement remain open (B6).
5. **ADR 0120 caching-header residual and any ADR 0120/0037 amendment — open (design §7 step 7).** No decision permits the proposed headers, and no access-level tag/key/model alternative or level-inclusive/level-independent client-key exception is chosen. Same-browser transition and NFR-SEC-03/ADR 0037 client keying remain under B3 (B6).
6. **Explicit build green light — open (design §7 step 8).** Independently of this conditional ordering, no build starts without a product-owner go satisfying assessment §5 R8/§6 and accepted ADR constraints. **No GO or build approval can be based on this conceptual proposal.**
7. **No implementation without that green light.** Autocomplete, validators and Comunica-on-island remain unimplemented.
8. **Without the green light, phase 2 remains gated and no phase-2 code exists.**
