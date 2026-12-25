# Feature 099: verified, opt-in list-page emission order for query collections and document lists (ADR 0127)

**Status:** Draft (per repository convention; implementation status is tracked in ADR 0127)
**Created:** 2026-12-24
**Branch:** `integration/emission-order-phase2`

---

**Amended by emission B1 (2026-12-25, design analysis §2.1 / ADR 0127).** Emission B1 widened this feature beyond its original query-collection scope: the capture gate in `SparqlEndpointRepository` now also admits `resourceType == "document"` on the `list` profile, and `DocumentEndpointHandler` applies the captured order through the same `CollectionEndpointHandler.memberOrderOf` intersection seam to the document-list HTML member list and the framed JSON-LD member array. The Goals, Non-Goals, Stories, Acceptance Criteria and Product Choices below describe feature 099 **as originally built (query collections only)**; the following original statements are superseded by B1 for document lists and must not be read as current: the Goals bullets restricting capture to `resourceType == "collection"` and keeping document lists out of scope; the Non-Goals bullet on emission-ordered document lists; Story 2 ("Only query collections are captured") with AC-2.1 and AC-2.3; Story 5's "only at the query-collection call site" title with AC-5.2; the Technical Design note that `DocumentEndpointHandler` is "deliberately not edited"; and Product Choices 3 (scope) and 6 (suffixes). The two HTML paths do not share one baseline: query-collection HTML keeps its existing deterministic URI-sort baseline with a stable captured prefix, while document-list HTML keeps its pre-existing `HtmlView`/Jena iteration baseline with no new baseline sort (stable captured prefix), so absent/empty-carrier output is unchanged — equivalence modulo fresh blank-node labels and top-level `@graph` subject order per the canonicalising response assertions (`hydra:member` arrays are not canonicalised; no raw-byte comparison test exists or is claimed); framed JSON-LD keeps model-iteration suffix order on both paths; other formats and descriptions are unchanged. This is a deliberate B1 reading, not a claim that all HTML paths already had the same baseline — the per-path baseline/suffix matrix is recorded in [ADR 0127](../../adr/0127-verified-emission-order-for-query-collections.md) and the [design analysis](../../analysis/05-architecture/emission-order-beyond-query-collections-design.md), which also carry the B1 evidence. Subject-bound collections, other RDF serialisations, embedded islands and a per-endpoint catalogue (design analysis §2.2–§2.5) remain unbuilt; the opt-in default `false` and the per-source verification gate are unchanged.

## Problem Statement

Spec 087 AC-2.4 asks for query-emission order in the HTML list and JSON-LD member array. Hash-backed graphs and Jena models do not retain that order, so feature 087 explicitly left an open cell rather than replacing deterministic IRI/URI order with hash order. [ADR 0127](../../adr/0127-verified-emission-order-for-query-collections.md) now supplies the missing carriage and rendering mechanism under a settled product choice: **opt in per data source only after verification, default `false`; no best-effort mode**.

SPARQL `CONSTRUCT` remains unordered. The feature transports and applies an observed order; it does not turn that observation into a general backend guarantee.

## Goals

- Capture named `hydra:member` IRIs in response order only when a verified SPARQL data source sets `emission-order: true`.
- Restrict capture structurally to the `list` profile with `resourceType == "collection"`. *(Amended 2026-12-25, emission B1: the gate now also admits `resourceType == "document"` on the `list` profile — see the amendment note above.)*
- Carry order explicitly in `ListPageGraph.memberOrder`, through the description cache, without changing the delegate graph or running a query twice.
- Render the captured prefix in query-collection HTML and framed JSON-LD, intersected with actual named page members.
- Preserve existing suffix and fallback behaviour, and keep document lists, subject-bound collections, other RDF formats and embedded islands out of scope. *(Amended 2026-12-25, emission B1: document lists are no longer out of scope — they joined the capture gate and gained the consumer seam; subject-bound collections, other RDF formats and embedded islands remain out of scope. See the amendment note above.)*
- Drop the carrier through the existing over-ceiling plain-graph rebuild and fall back safely.
- Require per-source verification evidence before an operator enables the flag.

## Non-Goals

- Best-effort emission order on an unverified source.
- An endpoint-level flag, handler access to Spring configuration, or repository access to bootstrap configuration.
- Emission-ordered document lists or subject-bound collections. *(Amended 2026-12-25, emission B1: emission-ordered document lists are now built (design analysis §2.1); subject-bound collections remain a non-goal. See the amendment note above.)*
- A general insertion-ordered graph replacement or a claim that SPARQL `CONSTRUCT` preserves `ORDER BY`.
- Preserving a truncated carrier over the description ceiling.
- Changing paging, filtering, sorting, the filter/sort form, cache keys, entity tags or query text.
- Enabling any real data source in the repository or in this specification's examples.

## User Stories and Acceptance Criteria

### Story 1: An operator controls the capability per data source

**As an** operator
**I want** emission order disabled unless I have verified the source
**So that** unverified output is never presented as meaningful order

- [ ] **AC-1.1** Absent or `emission-order: false` constructs the SPARQL repository with capture disabled; `true` enables it through `ApplicationConfig.repositoryOf`.
- [ ] **AC-1.2** `emission-order: true` on a non-SPARQL source fails configuration validation; compatibility constructors default to false.
- [ ] **AC-1.3** The handler needs no flag access and offers no runtime best-effort mode.

### Story 2: Only query collections are captured *(amended 2026-12-25, emission B1: document lists are now captured too — see note above)*

**As a** maintainer protecting existing endpoint behaviour
**I want** a structural capture gate
**So that** document lists and subject-bound collections never enter the new path *(amended 2026-12-25, emission B1: document lists now enter the capture path; subject-bound collections still do not — see note above)*

- [ ] **AC-2.1** Capture requires all three: enabled flag, `list` profile and `resourceType == "collection"`. *(Amended 2026-12-25, emission B1: the resource-type condition is now `resourceType ∈ {"collection", "document"}` — see note above.)*
- [ ] **AC-2.2** Each existing `CONSTRUCT` executes once through the existing HTTP transport and is drained once; named member IRIs are deduplicated at first occurrence and blank nodes/literals are excluded.
- [ ] **AC-2.3** Document lists, subject-bound collections, other repository kinds and SPARQL query/search ports retain their existing paths. *(Amended 2026-12-25, emission B1: document lists no longer retain the plain path when capture is enabled — they are captured on the `list` profile; subject-bound collections, other repository kinds and the query/search ports still retain their existing paths. See note above.)*

### Story 3: Order survives caching but not the ceiling rebuild

**As a** visitor requesting different formats
**I want** the same carried order on cache hits and refreshes
**So that** formats do not disagree because of caching

- [ ] **AC-3.1** `ListPageGraph` delegates graph operations unchanged and exposes an immutable, deduplicated `memberOrder`.
- [ ] **AC-3.2** `InMemoryDescriptionCache.copyOf` preserves the carrier.
- [ ] **AC-3.3** Within the ceiling the carrier survives; over the ceiling the existing plain-graph rebuild drops it and rendering falls back.

### Story 4: HTML shows the verified order without inventing a suffix order

**As a** visitor reading a query collection
**I want** the members in the verified emitted order
**So that** the page reflects the query's `ORDER BY` window

- [ ] **AC-4.1** Captured IRIs are intersected with actual named page members; absent and blank-node entries do not leak into the page. The current over-ceiling rebuild drops the whole carrier before rendering (AC-3.3).
- [ ] **AC-4.2** Listed members form the prefix in captured order; unlisted members keep the existing URI order through a stable sort.
- [ ] **AC-4.3** An absent carrier, an empty carrier or a carrier with no actual named members preserves the previous HTML output.

### Story 5: Framed JSON-LD applies the same prefix only at the query-collection call site *(amended 2026-12-25, emission B1: the document-list call site now also applies it — see note above)*

**As an** RDF client
**I want** the framed member array in the same verified order
**So that** HTML and JSON-LD present the same captured prefix (amended 2026-12-25, emission B1: their suffix baselines deliberately remain path-specific)

- [ ] **AC-5.1** The four-argument `FramedJsonLdWriter.write` applies the captured prefix; unlisted and blank-node members keep existing model-iteration order in the suffix.
- [ ] **AC-5.2** The three-argument writer and every subject-bound/document call site retain their previous output. *(Amended 2026-12-25, emission B1: the document-list call site now uses the four-argument writer with the captured order; document descriptions pass the empty list and stay unchanged — equivalence modulo fresh blank-node labels and top-level `@graph` subject order per the canonicalising response assertions, not raw-byte identity — and subject-bound call sites retain the previous output. See note above.)*
- [ ] **AC-5.3** JSON-LD fallback is described as previous model-iteration behaviour, not as a meaningful order guarantee.

### Story 6: Verification evidence is explicit and bounded

**As an** operator deciding whether to enable a source
**I want** exact evidence and limitations
**So that** I do not generalise one probe into a backend promise

- [ ] **AC-6.1** The record names the source, version, deployment, dataset and query family and requires reverification after relevant changes.
- [ ] **AC-6.2** The QLever 0.7.0 probe covers DESC/ASC, paging, empty pages and deduplication through the real repository path.
- [ ] **AC-6.3** The failed auxiliary proxy transport is disclosed as unverified; no application flag is enabled by the evidence.

## Technical Design and File Ownership

| File | Change |
|---|---|
| `spiegel-model/.../ListPageGraph.java` | New explicit carrier and immutable `memberOrder`; delegate unchanged |
| `...SparqlEndpointRepository.java` | New canonical boolean argument, compatibility defaults and the structural single-execution capture gate |
| `spiegel-bootstrap/.../InMemoryDescriptionCache.java` | Preserve the carrier in `copyOf` |
| `spiegel-bootstrap/.../DataSourceProperties.java` | Append `emissionOrder`, default null to false |
| `spiegel-bootstrap/.../ConfigurationValidator.java` | Refuse the flag on non-SPARQL sources and close the subject-bound list-profile edge |
| `spiegel-bootstrap/.../ApplicationConfig.java` | Pass the flag only to the SPARQL repository |
| `.../FramedJsonLdWriter.java` | Add the backward-compatible four-argument overload and stable prefix ordering |
| `.../CollectionEndpointHandler.java` | Intersect actual named members and supply order only to query-collection HTML/framed JSON-LD |
| `ApplicationConfigEmissionOrderTest.java` | New real binder and repository-wiring tests |
| `QueryCollectionFilterSortIntegrationTest.java` | Shared HTML/JSON-LD/fallback/ceiling/scope integration cases |
| `docs/adr/0127-…`, this spec, `mkdocs.yml`, `docs/adr/README.md` | Decision and navigation landing |
| `docs/adr/0115-…`, `docs/specs/087-…` | Amend AC-2.4 from open cell to verified opt-in implementation |

`DocumentEndpointHandler`, `DatasetDescriptionHandler`, `HtmlEmbed`, `GetResourceService.capAtCeiling`, the other repository implementations and non-JSON-LD formats are deliberately not edited. *(Amended 2026-12-25, emission B1: `DocumentEndpointHandler` is now edited to consume the captured order on document lists; the others remain unedited. See note above.)*

## Test Strategy

- Real Spring `Binder` tests for absent/false/true mapping and reflection-verified repository capability.
- Repository HTTP fixtures for response-order capture, single execution, named-IRI filtering, deduplication and every structural scope gate.
- MockMvc integration cases for HTML and framed JSON-LD order, actual-member intersection, unlisted/blank-node suffixes, absent/empty fallback, real `GetResourceService` ceiling behaviour and subject-bound preservation.
- Existing K1–K9 order canaries and set-based pins remain green; no gated real source is introduced into their fixtures.
- Red-first and mutation evidence is preserved under `/tmp/emission-phase2-*.log`. Response comparison canonicalises only fresh blank-node labels and top-level `@graph` subject order; member arrays are never canonicalised away, and more than one distinct blank-node label fails loudly. The ceiling fixture is SimpleRDF-iteration-order sensitive, fails loudly when no non-member suffix is found within 20 additions and must be re-pinned on every JDK/Jena upgrade.
- Full Java 21 reactor verification and `mkdocs build --strict` are required before integration.

## Product Choices (settled 2026-12-24)

1. **Granularity:** per data source, not per endpoint.
2. **Default:** false/unverified; no best-effort mode.
3. **Scope:** query collections only; document lists and subject-bound collections excluded structurally. *(Amended 2026-12-25, emission B1: scope now includes document lists; subject-bound collections remain excluded. See note above.)*
4. **Carriage:** explicit `ListPageGraph.memberOrder`, not graph iteration order.
5. **Ceiling:** existing carrier-dropping fallback, not a truncated-order contract.
6. **Suffixes:** existing URI order for HTML and existing model-iteration order for framed JSON-LD; no new suffix sort. *(Amended 2026-12-25, emission B1: the existing URI-order baseline is the query-collection HTML path only; document-list HTML keeps its pre-existing `HtmlView`/Jena iteration baseline with no new baseline sort, and framed JSON-LD keeps model-iteration suffix order on both paths — see the per-path matrix in the amendment note above.)*
7. **Verification:** required per source and repeated after relevant software/query/deployment changes.

## Implementation Note

Phase 1 core commit `68d5f53` received independent APPROVE in `/tmp/review-emission-order-core.md`. Phase 2 merged mainline `e8ac142` as `c13bf39` and implemented the bootstrap and handler wiring on `integration/emission-order-phase2`.

The preserved tests first failed compilation at the missing `CollectionEndpointHandler.memberOrderOf` seam (`/tmp/emission-phase2-scaffolding-red.log`). After implementation, **56 REST tests and 3 bootstrap tests passed three consecutive runs** (`/tmp/emission-phase2-focused-stability-1.log`, `-2.log`, `-3.log`). Mutation checks disabling order propagation caused four predicted REST failures; disabling the repository flag caused the predicted true-flag bootstrap failure (`/tmp/emission-phase2-mutation-red.log`, `/tmp/emission-phase2-flag-mutation-red.log`). Files were restored byte-for-byte before the green runs.

One preservation test initially compared raw responses across fresh models and exposed unrelated top-level `@graph` subject-order variation. The helper now canonicalises fresh blank-node labels and top-level subject order only; it never sorts `hydra:member` arrays. `jsonLdMemberIds` also locates the node carrying `hydra:member` instead of assuming it is the first `@graph` entry.

The real QLever evidence and its limits are recorded in ADR 0127 and `/tmp/qlever-emission-order-probe.md`. No real source is enabled.

## Final Verification

Full clean reactor verification on Java 21 passed: **1,513 tests, 0 failures, 0 errors, 16 skipped**
(`/tmp/emission-phase2-clean-verify.log`). The total is 1,479 mainline tests + 24 approved phase-1
core tests + 10 new phase-2 tests (7 REST + 3 bootstrap). The final strict MkDocs build is green
(`/tmp/emission-phase2-mkdocs-final.log`).
