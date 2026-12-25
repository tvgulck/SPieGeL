# SPARQL editor phase 2 — polite-fetch design and conceptual measurement proposal (not executable; no GO or build authorised)

> **CONCEPTUAL MEASUREMENT PROPOSAL ONLY — NOT EXECUTABLE AND NOT AUTHORISED FOR GO OR BUILD.** No measurement has run and no evidence is complete. Nothing here authorises a harness, scaffold, staging run, third-party traffic, a GO/no-GO decision, a limit change, an ADR amendment or a build. The blockers below are open and every owner is unassigned. No GO or build may be considered unless and until every listed measurement-design blocker and product gate is explicitly resolved by an assigned owner through a separate authorisation. R1–R8, spec 096, the ADR 0120 caching residual, foreign budgets and the build gate remain open. Accepted ADR constraints still bind; everything marked *proposed* or *conceptual* is undecided.

- **Status:** Design document plus conceptual measurement questions. **No code is changed, no measurement is authorised and no phase-2 build is started.** It records the polite-fetch design owned by [ADR 0025](../../adr/0025-federated-query-in-the-portal.md), decision 4, the gates of [spec 096](../../specs/096-sparql-editor-island/spec.md) and [ADR 0124](../../adr/0124-sparql-editor-island-design.md), decision 5, and the [rate-limit assessment](sparql-editor-phase2-rate-limit-assessment.md). The companion [conceptual measurement proposal](sparql-editor-phase2-spike-plan.md) has the same status.
- **Date:** 2026-12-25
- **Author:** documentation-only correction. No measurement activity or measurement owner is authorised or assigned. All parameter values and measurement ideas below are proposals, not approved policy or evidence.

## Open measurement-design blockers (owners unassigned)

- **B1 — Authorisation and evidence sources.** No measurement activity, harness, scaffold, staging run or third-party traffic is authorised. Existing metrics and logs have not been proven to supply the correlations that candidate questions would need. **Owner: unassigned.**
- **B2 — Counting and response-status semantics.** I/V/R examples are arithmetic proposals only. In the M1-R example, the initial I receives `429` (not `200`), the successful retry is R and receives `200`, two same-session reloads are V, and N = 4. A `200` expectation is restricted to clean I examples; there is no universal “I answers 200” rule. Confirmation of the counting semantics is open. **Owner: unassigned.**
- **B3 — Independent callers and access-level transitions.** Independent PUBLIC and INTERNAL callers have independent in-memory/`sessionStorage` validators, so each caller's first request is I, never V for the other caller. V is only a within-one-client-session concept. A same-browser access-level transition is unspecified: its trigger/credential change, sessionStorage survival, cache invalidation or keying, expected I/V/R classes and tag behaviour are open under ADR 0037, NFR-SEC-03 and the ADR 0120 residual. No transition or cache sharing is assumed. **Owner: unassigned.**
- **B4 — Fixed-window and limit evidence.** `RateLimiter.java:32-47` windows at `tryAcquire` and keys counters by client/tenant/kind. `RequestIdFilter.java:41-55` logs request id, method, path, status and duration, but those fields do not establish node or `tryAcquire` correlation. No existing evidence source has been proven sufficient, and new instrumentation is prohibited. The candidate fixed-window formula and 5 % threshold are withdrawn from GO requirements; the limit decision and evidence plan remain open. Any future discarded scaffold would need separate explicit authorisation and a discard plan. **Owner: unassigned.**
- **B5 — Operation-scope evidence.** The earlier unrelated-control idea is insufficient. A future authorised design would need a different operation id on the **same origin and client**, survival for a predeclared post-abort interval, subsequent successful completion, and raw timestamps plus abort evidence. No such evidence source or test is authorised, so no operation-scope claim is made. **Owner: unassigned.**
- **B6 — Product and ADR gates.** Explicit disposition of every R1–R8, the spec-096 R1–R3/inventory amendment, the ADR 0120 caching-header residual and any ADR 0120/0037 amendment, each federated target's own agreed budget, and the final build green light are all open. **Owner: unassigned.**

## 1. Purpose and position in the gate

Spec 096 gates phase 2 (VoID-driven autocompletion on `/sparql`, Comunica engine on the island) on *the polite fetch of ADR 0025 decision 4 and a rate-limit assessment (NFR-OPS-08)*. The [rate-limit assessment](sparql-editor-phase2-rate-limit-assessment.md) delivered the assessment and recommendations R1–R8; those recommendations remain proposals, not approved decisions. This document records a design and conceptual measurement questions only.

- **P1 — VoID-driven autocompletion** on `/sparql`, conceptual pattern A (R1, *proposed*): no typing-driven requests; one initial request per representation variant and client session without a cached validator, with reload revalidation and retries counted separately under §3.4. Whether this satisfies R1's “one fetch per session” wording is open (B2/B6).
- **P2 — Comunica federation** on `/editor`, conceptual polite `fetch` wrapper of ADR 0025 decision 4: bounded concurrency per domain, `Retry-After` handling on `429`/`503`, and an overall time-out the visitor can cancel. Measurement and authorisation are open (B1/B5).

SPieGeL's proposed **own** 60/min `/sparql` default concerns only SPieGeL's own endpoints. Every federated target has its **own agreed politeness budget**, which is open and must never be assumed to be 60/min (B6). The rate-limit mechanism itself is untouched (§3.7).

## 2. Decision basis: accepted ADR constraints and undecided design responses

Accepted ADR constraints bind independently of R1–R8. Assessment §5 marks **all R1–R8 as proposals**. Assessment §6 names product-owner confirmation of **R1–R3**, a decision on **R6**, the polite-fetch design and the R5 spike; assessment §5 R8 says build stays gated until **R1–R3 are designed into the island spec and R5 has run**. This document additionally **proposes** explicit disposition of every R1–R8 and a conditional gate sequence. Those additions are not quoted from assessment §6 and are not approved (B6).

**Accepted ADR constraints:**

| Constraint | Source | Conceptual response |
|---|---|---|
| Polite `fetch`: few requests at a time per domain, `Retry-After` honoured on `429`/`503`, overall time-out visible and cancellable | ADR 0025 decision 4 (Accepted) | §3.1–§3.3, §3.6; measurement open (B1/B5) |
| No federation exception; `/sparql` limit chosen with federation in mind and checked in a spike with typical federated queries | ADR 0025 decision 5 (Accepted) | §3.7; no spike or limit evidence is authorised (B1/B4/B6) |
| No credentials, no server-side federation, no `SERVICE` | ADR 0025 decisions 1–2 (Accepted) | §3.7, §6 |
| Autocompletion deferred until polite fetch and rate-limit assessment exist | ADR 0124 decision 5 (Accepted) | §1, §7 |
| Progressive enhancement, bundle-sourced texts, strict CSP, `aria-live` pattern | ADR 0124 decisions 2, 7–8 (Accepted) | §3.3, §3.6; §4 |
| Description cache bound to data/configuration/SPieGeL versions; weak `ETag` covering response dependencies and variant | ADR 0020 decisions 3–5 (Accepted) | §3.5; exact service-description variant composition open (B6) |
| Page language negotiated with `Content-Language`/`Vary`; language not in description cache key/entity tag; shared RDF graph and no RDF `Content-Language` | ADR 0039 (Accepted) | §3.4–§3.5 |
| Default-facing SPARQL models/licence outputs level-independent; configuration-built models not level-aware; cache keys unchanged; SPARQL emits neither `ETag` nor `Cache-Control`, a separate residual | ADR 0120 decisions 5 and 8 and SPARQL amendment (Accepted) | §3.4–§3.5; §7 residual gate (B6) |
| Authorise before cache; every cache key includes response determinants including access level; non-public responses private | ADR 0037; NFR-SEC-03 (Accepted) | §3.4–§3.5; same-browser transition explicitly open (B3/B6) |

ADR 0037/NFR-SEC-03 and ADR 0120 must be read together for any new client validator: independent caller caches are separate, and same-browser key/transition behaviour is unresolved (B3). No level-inclusive or level-independent client key is approved here.

The spec-096 phase gate is preserved as a recorded gate, not as evidence of approval of R1–R8, validators, measurement or workflow.

**Proposed design responses — every row is open (B6):**

| Proposal | Source | Conceptual response | Status |
|---|---|---|---|
| R1: one service-description fetch per editor session, cached and filtered client-side; no per-keystroke/pause fetches | Assessment §5 R1 | §3.4 per-variant/client-session counting; R1 wording interpretation open | open — product-owner disposition required |
| R2: honour `429`/`Retry-After`, stop, surface status, retry only afterwards | Assessment §5 R2; ADR 0025 decision 4 pattern | §3.3; candidate questions only | open — product-owner disposition required |
| R3: `ETag` over built model plus deliberate `Cache-Control`; specify inventory | Assessment §5 R3 | §3.5 weak version/variant RDF proposal; strong model hash withdrawn; ADR 0120 residual open | open — product and ADR disposition required |
| R4: keep autocomplete in `sparql` kind; no lighter kind | Assessment §5 R4 | §3.7 | open — product-owner disposition required |
| R5: measurement spike before raising any limit | Assessment §5 R5; ADR 0025 decision 5 | Companion conceptual proposal; no spike or limit decision authorised (B4) | open — product-owner disposition required |
| R6: assess identity gap G1 separately | Assessment §5 R6 | §5–§6 | open — product-owner decision required |
| R7: cap sources/concurrency and coordinate per-domain budgets | Assessment §5 R7; ADR 0025 decision 4 | §3.2; foreign budgets open (B6) | open — product-owner disposition required |
| R8: assessment gate is assessment + design + R5 evidence; build gated until R1–R3 enter island spec and R5 runs | Assessment §5 R8 | §7 preserves source gate; all-R disposition and sequence are proposed additions | open — not operative as an approved decision |

## 3. Design proposals (not build or measurement authorisation)

### 3.1 One conceptual polite-fetch layer, two consumers

The island could gain one client-side module around browser `fetch`: the autocomplete description fetch (§3.4) and Comunica's custom-`fetch` hook on `/editor` (ADR 0025 decision 4). Comunica's own retry options would be disabled so retry has one owner. The module would be island-local, self-hosted and subject to the existing pinning/CSP rules (ADR 0124 decisions 6–7; ADR 0025 decision 6). This is a design proposal only; no module or harness is authorised (B1).

### 3.2 Bounded concurrency and source-cap proposals

A queue per target origin with at most **N = 2 concurrent requests per origin** is *proposed*; comparing 2 against 4 is only a conceptual measurement question (B1). A sources-per-query cap of **5**, visitor-adjustable downward, is also *proposed*. Pattern A's single initial fetch would not reach the cap on its own, so a single-description timeout concept needs only in-flight work, not queued work (§3.6/B5).

The cap is SPieGeL's own politeness control, not a claim about a target's limit. SPieGeL's own 60/min default and each federated target's own agreed budget remain separate; all foreign budgets and measurement evidence are open (B6).

### 3.3 `429` and `503`: conceptual `Retry-After` and retry behaviour

The *proposed* client behaviour is:

1. stop sending to the affected origin and leave its queued requests queued;
2. read `Retry-After` (`delta-seconds` or HTTP-date, RFC 9110) and wait at least that long before releasing the queue;
3. if absent, use conservative backoff (*proposed*: retry 1 after 5 s, retry 2 after 15 s, retry 3 after 60 s, measured from the preceding failed attempt and capped at 60 s);
4. retry at most 3 times (*proposed*), then report the non-answering domain;
5. surface each failure through the existing `aria-live` region with bundle-sourced text naming the origin and expected resume time.

Verified own-server behaviour is limited to `429` with `Retry-After` equal to the window (assessment §2). **No own-server `503` behaviour is verified**: NFR-OPS-02 concerns backpressure, not a header guarantee. Own-server `503`/missing-header evidence is an open question (B1), and no new `503` guarantee is proposed (§6).

Conceptual measurement questions—not assertions or authorised tests—include whether zero requests occur during a wait, whether queued work exists, whether release respects a computed deadline, and whether **every** failure/wait cycle has its own matching announcement. The absent-header example has three failure/wait cycles, so one announcement per cell would not answer the question. Evidence sources and operation-scope proof are open (B1/B5).

### 3.4 Pattern A and conceptual I/V/R counting

*Proposed* pattern A causes no typing-driven request. The initial request is counted per representation variant **and per client session/cache** without a validator. Independent PUBLIC and INTERNAL callers have independent in-memory/`sessionStorage` caches: each caller's first request is I, and neither caller's request is V for the other (B3).

- **I — initial:** each first request for a representation variant in one client session/cache when no validator for that variant is cached. Distinct variants or independent callers produce distinct I requests.
- **V — revalidation:** a conditional request **within the same client session** that reuses that session's cached, representation-appropriate validator for the same variant. V never crosses independent callers.
- **R — retry:** every retry after a failure, `429` or `503` under §3.3.

N = I + V + R is arithmetic request counting, not a rate or budget formula (B4). The companion proposal's M1 examples are illustrations only: clean I examples may expect `200`; **M1-R's initial I receives `429` (not `200`), its successful retry R receives `200`, its two same-session reloads are V, and N = 4** (B2). There is no universal “I answers 200” assertion.

For RDF, endpoint URL and representation variant are candidate client-cache key components, not an approved complete key; `pageLang` is not a variant under ADR 0039. **Client cache-key composition is unresolved**: NFR-SEC-03/ADR 0037 require response determinants including access level in cache keys, while ADR 0120 records default-facing server behaviour that is level-independent. No level-inclusive or level-independent client key is approved here. Independent browser profiles have separate caches in any case; a **same-browser access-level transition**, including invalidation/keying and expected I/V/R/tag behaviour, is explicitly open under ADR 0037/NFR-SEC-03 and ADR 0120 (B3/B6). HTML inventory sourcing, R1's wording, any hard per-session ceiling on N, and every “noise level” conclusion remain open (B2/B6).

### 3.5 Service-description validators: conceptual R3 proposal

The only possible server-side change discussed is on `SparqlEndpointHandler.serviceDescription`. It is a **proposed R3 response**, not an approved endpoint, ADR or residual decision (B6). The earlier strong model-hash and per-language HTML tag wording is withdrawn.

- **Scope and status semantics.** Only RDF service-description representations used for inventory are considered; no HTML validator is proposed, and HTML scope is open. A clean first I example may expect `200`; a failure-injection I can receive `429`, as M1-R illustrates (B2). V is only a same-client-session conditional request with a cached current validator; any `304` expectation is conceptual and has no approved rate threshold.
- **Weak tag, not strong model hash.** A *proposed* weak `W/"…"` tag would hash tenant data version, configuration version, SPieGeL version and the RDF variant (media type/profile where applicable), following ADR 0020 decisions 3–5. ADR 0020 decision 4 lists language as a variant input, while ADR 0039 specifically excludes page language from the description cache key/entity tag. Their exact service-description composition is open (B6); no broader interpretation is claimed.
- **ADR 0120 server-invariance hypothesis and independent callers.** ADR 0120 records default-facing server RDF models/licence outputs and existing server cache keys as level-independent. The conceptual hypothesis to evaluate is whether default-facing server model/inventory and default licence outputs are identical for PUBLIC and INTERNAL; **independent I requests per caller** would compare models, tags and headers, without claiming shared client validators or cross-caller V (B3). V would be examined only within one client session. Whether a new client tag/key may be level-independent is unresolved: NFR-SEC-03/ADR 0037 require response determinants including access level in cache keys, while ADR 0120 records a default-facing exception. No level-inclusive or level-independent client key is chosen. A same-browser access-level transition—including credential change, sessionStorage survival, invalidation/keying and expected I/V/R/tag behaviour—is unspecified and gated under ADR 0037/NFR-SEC-03 and ADR 0120 (B3/B6). Any client-key exception or access-level tag/key/model input requires an explicit proposed ADR 0120/0037 amendment and product-owner approval through §7. Editor/query pages remain level-resolved and are outside this invariance question.
- **ADR 0120 residual.** ADR 0120 records that SPARQL emits neither `ETag` nor `Cache-Control` and leaves caching headers as a separate residual. The current no-header state and any proposed patch are different evidence questions; no patch or baseline run is authorised here (B1/B6). Introducing headers requires the explicit residual decision in §7.
- **Language and representation rules.** RDF responses carry no `Content-Language`; changed `pageLang` alone creates no RDF variant under ADR 0039. HTML responses carry `Content-Language`, plus `Vary: Accept-Language` when header-negotiated (ADR 0039; ADR 0124 RP-2). No R3 HTML validator or HTML `304` is proposed; HTML controls would be reported separately from RDF validator rates.
- **Inventory invalidation.** Inventory content would need coverage by the accepted data/configuration/SPieGeL version inputs. If it can change without a covered version changing, correct invalidation is unresolved and another tag input would require an explicit ADR amendment (B6).

Any strong model hash, per-language HTML tag, new HTML validator, different variant composition, access-level tag/key/model input, or level-inclusive/level-independent client-key exception requires an explicit proposed ADR amendment (ADR 0120/0037 where applicable) and product-owner approval through §7. No such deviation is approved here.

### 3.6 Overall time-out and operation-scope questions

*Proposed* overall time-outs are 30 s for a single description fetch and 120 s for a federated query; they are not approved values or measurement thresholds. A single-description concept has only in-flight work; a federated concept can have queued and in-flight work in one operation. Timeout/cancel would be operation-scoped, never unrelated abortion.

Those are questions, not executable cases (B5). Proof of operation scope would require a different operation id on the **same origin and client**, survival for a predeclared post-abort interval, subsequent successful completion, and raw timestamps plus abort evidence. No such control, interval, evidence source or test is authorised, and no timing tolerance or cancellation threshold is approved.

### 3.7 What deliberately does not change

- The rate-limit mechanism, kinds and per-node fixed window are untouched; autocomplete stays in the `sparql` kind (R4, open).
- No limit is raised or confirmed by this document. The own 60/min default and the limit evidence plan remain open (R5/B4/B6).
- No federation exception, identity change or G1 fix is made (R6/B6).
- No credentials, server-side federation or `SERVICE` support is introduced (ADR 0025 decisions 1–2; ADR 0006; ADR 0011).

## 4. Conceptual acceptance questions (not acceptance criteria)

The following are questions for a future separately authorised design, **not verifiable criteria, pass thresholds or a basis for GO**. No item is marked verified, and no build is approved.

- **AC-PF-1 (conceptual):** could counting be defined per variant and client session, with clean I examples answering `200`, M1-R's initial I answering `429`, successful R answering `200`, two same-session V reloads and N = 4, while typing causes zero requests? Counting and limit evidence are open (B2/B4).
- **AC-PF-2 (conceptual):** could every failure/wait cycle be shown to have zero origin requests and its own matching bundle-sourced `aria-live` announcement before the corresponding release? Evidence and operation-scope proof are open (B1/B5); no percentage threshold exists.
- **AC-PF-3 (conceptual):** could same-session V revalidation use a current weak tag, while independent I requests per PUBLIC/INTERNAL caller establish server model/tag/header invariance? V never crosses callers; same-browser transition is open (B3), and the ADR 0120 residual is open (B6).
- **AC-PF-4 (conceptual):** could proposed cap 2 versus cap 4 and the source cap be evaluated under separately authorised load? No load, saturation criterion or evidence source is authorised (B1).
- **AC-PF-5 (conceptual):** could single-description timeout be evaluated with in-flight work only, and federated timeout/cancel with queued plus in-flight work in one operation, while proving operation scope under B5? No timing or cancellation threshold is approved.
- **AC-PF-6 (design constraint):** the no-JavaScript baseline and progressive-enhancement behaviour of `/sparql` and `/editor` would remain unchanged (ADR 0124 decision 2); no measurement is claimed.
- **AC-PF-7 (design constraint):** the only possible server difference would be the proposed RDF validators/inventory, subject to the ADR 0120 residual, NFR-SEC-03/ADR 0037 client-key and level-invariance gates; any HTML validator, access-level tag/key/model input or client-key exception requires explicit ADR approval (B3/B6).
- **AC-PF-8 (design constraint):** island chrome texts would come from `InterfaceTexts` bundles and CSP would remain strict without inline scripts (NFR-UI-03; ADR 0124 decisions 7–8); no measurement is claimed.

## 5. Open risks and evidence blockers

| Open risk | Why it remains open | Owner |
|---|---|---|
| Measurement traffic could be impolite or unauthorised | No staging run, harness or third-party traffic is authorised (B1); foreign budgets are open (B6) | unassigned |
| Limit evidence may not exist | `tryAcquire` correlation and node/window evidence are unproven; the formula and 5 % threshold are withdrawn (B4) | unassigned |
| Independent callers or a same-browser level transition could be misread as shared-cache V | Independent callers each have I; V is session-local; transition semantics are unspecified (B3) | unassigned |
| Validator inputs or access-level handling could be wrong | Variant composition, inventory invalidation and the ADR 0120 residual are open (B6) | unassigned |
| Timeout/cancel evidence could prove unrelated rather than operation-scoped abortion | Same-origin/client control, survival interval, successful completion and raw abort evidence are missing (B5) | unassigned |
| Shared-address budget exhaustion (G1) | R6 is a separate open follow-up; no fix or prioritisation decision is made (B6) | unassigned |
| Conceptual work could harden into an authorised build | No GO, product disposition, residual decision or build green light exists (B1/B6) | unassigned |

## 6. Explicit non-goals

- **No build and no authorised measurement.** No code, harness, scaffold, staging run, third-party request, GO/no-GO decision or evidence-complete claim is made (B1).
- **No GO criteria or limit decision.** All former numerical measurement/GO thresholds are withdrawn; the own 60/min default and limit evidence plan remain open (B4/B6).
- **No identity-gap fix, rate-limit/kind/limit change, or new own-server `503` `Retry-After` guarantee.** Only verified `429` behaviour is relied on; own-server `503` remains unverified (R4/R6/B1).
- **No ADR amendment, R1–R8 approval or ADR 0120 residual decision.** Strong model hashes, per-language HTML tags, new HTML validators, access-level tag/key/model input, level-inclusive or level-independent client-key exceptions, and other deviations require explicit ADR/product approval through §7 (B6).
- **No specification of the inventory's normative content.** That remains the open spec-096/FR-META-03 amendment (R3/B6).
- **No federation over private data, credentials, server-side federation or `SERVICE` support** (ADR 0025 decisions 1–2).
- **No new endpoint kind, tenant configuration or reverse-proxy change** (ADR 0022 stands).
- **No new instrumentation and no changes to other features' documents or code**, including the emission-order work owned elsewhere.

## 7. Open product gates and status (conditional sequence only)

This sequence is a **proposed conditional ordering**, not an approved workflow or authorised spike. Assessment §6 states its own conditions; assessment §5 R8 states the island-spec/R5 condition. No step is completed by this document, and every owner is unassigned (B1–B6).

1. **Design and conceptual measurement proposal (current).** These two documents exist; no code or measurement activity exists.
2. **Product-owner confirmation of design and proposed values.** Assessment §6's R1–R3 confirmation and R6 decision are open; all parameters remain proposals.
3. **Measurement-design and authorisation gate.** B1–B5 must be resolved and a separate owner, evidence source and any scaffold/discard authorisation must exist before any measurement could be considered. None exists now.
4. **Conditional future evidence review.** Only if step 3 is separately satisfied could evidence be reviewed. No review, GO or evidence-complete claim is authorised or scheduled now.
5. **Explicit disposition of every R1–R8 — open.** Assessment §6 names only R1–R3/R6; disposition of R4/R5/R7/R8 as well is this document's proposed additional gate, not a quotation from §6 (B6).
6. **Spec-096 phase-2 amendment (R1–R3 + inventory) — open.** Assessment §5 R8 requires R1–R3 in the island spec and R5 evidence before build; inventory/FR-META-03 content and placement remain open (B6).
7. **ADR 0120 caching-header residual and any ADR 0120/0037 amendment — open.** The product owner has not decided whether proposed headers may be introduced, how ADR 0120 default-facing server invariance applies, or how NFR-SEC-03/ADR 0037 client cache keying must be satisfied. No level-inclusive or level-independent client key is chosen. Any client-key exception, access-level tag/key/model input or level-aware models would require an explicit proposed ADR 0120/0037 amendment and product-owner approval (B3/B6).
8. **Explicit build green light — open.** Independently of the proposed sequence, no build starts without a product-owner go satisfying assessment §5 R8/§6 and accepted ADR constraints. No GO or build approval can be based on these conceptual documents.

**Status, not approval:** design artefact present; conceptual proposal present; measurement blockers B1–B5 open; R1–R8 dispositions open; authorised measurement evidence absent; spec-096 amendment open; ADR 0120 residual open; foreign budgets open; sequence approval open; green light open; build open. **Every owner is unassigned.**
