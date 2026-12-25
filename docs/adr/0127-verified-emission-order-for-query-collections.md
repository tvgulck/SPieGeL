# 0127. List-page emission order (query collections and document lists) is captured and rendered only for a verified, opted-in SPARQL data source

- **Status:** Accepted (query collections: feature 099, branch `integration/emission-order-phase2`; document lists: emission B1, commit `aca3926`, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-24

> **Current-status header (added 2026-12-25, documentation audit).** The current scope is query
> collections **and** document lists: emission B1 (commit `aca3926`, 2026-12-25) widened the
> capture gate to `resourceType ∈ {"collection", "document"}` on the `list` profile and added the
> `DocumentEndpointHandler` consumer seam, per the dated B1 amendments below. A further gate
> correction is **implemented in this increment** (gate-correction note below): capture
> additionally requires the null-safe list contract — `collection`, `page` and `pageSize` all
> present in `spResource.variables()`; the original B1 commit remains `aca3926`, with parent
> integration evidence recorded in the note below. The original
> query-collection-only decision wording is **historical** (state at feature-099 writing time) and
> is preserved below with markers. B2–B5 — subject-bound collections, other RDF serialisations,
> embedded islands and the per-endpoint capability catalogue (§2.2–§2.5 of the
> [design analysis](../analysis/05-architecture/emission-order-beyond-query-collections-design.md)) —
> remain explicitly gated and unbuilt. Every fallback claim of unchanged output means equivalence
> modulo fresh blank-node labels **and** top-level `@graph` subject order, matching the
> canonicalising assertions of the B1 tests; `hydra:member` arrays are not canonicalised, and no
> raw-byte comparison test exists or is claimed.

## Context

Spec 087 AC-2.4 asked the HTML page and JSON-LD member array to show query-emission order. Feature 087 could not implement that within its ownership: the repository/cache/mapper chain uses hash-backed graphs and Jena models, so insertion order is not available at render time. Removing the existing IRI/URI sort would therefore have replaced deterministic behaviour with hash order, including on document lists that had to remain unchanged. The AC-2.4 open cell and the amendments in [ADR 0115](0115-collection-filter-and-sort-design.md) and [spec 087](../specs/087-collection-filter-sort/spec.md) record that history.

The product owner has now settled the follow-up: emission-order rendering is **opt in per data source, only after verification, default `false`**. Best-effort rendering of an unverified order is rejected. The scope is query collections only; document lists, subject-bound collections, other RDF serialisations and embedded islands remain out of scope. *(State at writing time; document lists joined the scope in emission B1, commit `aca3926` — see the amendments below. Subject-bound collections, other RDF serialisations, embedded islands and a per-endpoint catalogue remain out of scope and gated as B2–B5.)*

SPARQL `CONSTRUCT` still defines an unordered graph. Observing a remote response in a particular order is evidence about that source, version, deployment and query family — not a new SPARQL guarantee.

## Decision

1. **The capability belongs to the data source, not to an endpoint or the handler.** `DataSourceProperties` appends `Boolean emissionOrder` at the END; absent/null normalises to `false`. The validator refuses `emission-order: true` for every kind other than `sparql`. `ApplicationConfig.repositoryOf` passes `Boolean.TRUE.equals(dataSource.emissionOrder())` to the SPARQL repository's new canonical constructor argument. Every compatibility constructor defaults to `false`. The handler has no configuration access: a non-empty `ListPageGraph` carrier exists only when capture was enabled at boot, and the boot-scoped cache prevents a flipped flag from meeting a stale carrier.
2. **Capture is structurally limited to query collections.** *(Historical — feature-099 scope; emission B1, commit `aca3926`, widened the gate to `resourceType ∈ {"collection", "document"}` — see the B1 amendment below; the gate of this increment adds the list-contract condition, see the gate-correction note below.)* The repository gate is exactly `emissionOrderEnabled && profile == list && resourceType == "collection"`. Document lists (`resourceType == "document"`), subject-bound collections (not the `list` profile), other repository implementations and the SPARQL query/search ports never enter the capture branch. The gated path executes each existing `CONSTRUCT` once through the same HTTP transport and drains `execConstructTriples()` once into the same Jena model mapping as before. It records named `hydra:member` object IRIs only, deduplicated at first occurrence; blank nodes and literals are excluded.
3. **Order travels as explicit metadata, not as graph iteration order.** `ListPageGraph` delegates every graph operation to the unchanged plain-SimpleRDF delegate and carries an immutable, deduplicated `memberOrder` list. `InMemoryDescriptionCache.copyOf` preserves that carrier on hits and refreshes. `GetResourceService.capAtCeiling` is unchanged: within the ceiling the carrier survives; over the ceiling the existing plain-graph rebuild drops it and the handler falls back. Preserving a truncated carrier was considered and rejected because it would require a second surviving-set contract.
4. **Only the query-collection HTML list and framed JSON-LD member array consume the order.** *(Historical — feature-099 scope; emission B1, commit `aca3926`, added the equivalent `DocumentEndpointHandler` consumer seam for document lists — see the B1 amendments below.)* `CollectionEndpointHandler.memberOrderOf` intersects captured IRIs with the actual named members of the rendered page, removing absent and blank-node entries. The current over-ceiling rebuild drops the whole carrier before this method. HTML applies the listed prefix and keeps the existing URI order for every unlisted member; framed JSON-LD applies the listed prefix and keeps existing model-iteration order for the suffix. The sorts are stable and no new suffix order is introduced. An absent or empty carrier retains the previous output. The subject-bound handler path and its three-argument writer call remain on the no-order overload; `DocumentEndpointHandler`, `DatasetDescriptionHandler`, `HtmlEmbed` and non-JSON-LD RDF formats are untouched.
5. **Fallback is honestly scoped.** HTML fallback remains deterministic URI order. *(Amended 2026-12-25 (emission B1): that deterministic URI order is the query-collection HTML baseline; the document-list HTML path added by B1 keeps its pre-existing `HtmlView`/Jena iteration baseline with no new baseline sort, so the two HTML paths do not share one baseline — see the per-path baseline/suffix matrix in the B1 amendment below.)* JSON-LD fallback keeps the previous model-iteration output; that order is not presented as meaningful emission order and is not claimed as a SPARQL contract. Other formats keep their previous triple order, which likewise is not an emission-order contract.
6. **Verification is an operational gate per source.** An operator may set `emission-order: true` only after recording evidence for the exact source, software version, deployment and query family. Re-verify after a remote-software, Jena, query-template or deployment change. An unverified source remaining `false` is a valid steady state, not a failed implementation.

*Amended on 2026-12-25 (emission B1):* **document lists join the capture gate and gain the consumer seam.** Per the approved increment §2.1 of the [design analysis](../analysis/05-architecture/emission-order-beyond-query-collections-design.md), decision 2's gate becomes `emissionOrderEnabled && profile == list && resourceType ∈ {"collection", "document"}` *(gate as committed in `aca3926`; the gate-correction note below adds the list-contract condition, implemented in this increment)* — the shipped list page queries emit one `hydra:member` triple per member, so the existing carrier captures their emission order unchanged — and decision 4 gains the equivalent consumption in `DocumentEndpointHandler`: the same `memberOrderOf` intersection seam orders the HTML member list (stable rank sort on the existing view list, no new baseline sort) and the framed JSON-LD member array (four-argument writer) of a document list page. Subject-bound collections, other RDF serialisations, embedded islands and a per-endpoint catalogue remain out of scope; the opt-in default `false`, the absent/empty-carrier fallback and the over-ceiling carrier drop are unchanged. Evidence: red-first and mutation-checked focused tests (`DocumentListEmissionOrderIntegrationTest`, `SparqlEndpointRepositoryTest`) plus a green full reactor in commit `aca3926` on branch `001-dereference-resource-as-rdf`; no production data source is enabled by the amendment.

*Amended on 2026-12-25 (emission B1, review fix):* **the per-path baseline/suffix matrix is recorded explicitly and decision 5 is qualified per path.** The B1 amendment above is accurate, but the older unqualified wording elsewhere must not be read as a single deterministic URI fallback on every HTML path or as document lists remaining excluded. The two HTML paths had different baselines before B1 and keep them; B1 deliberately adds no new baseline sort on the document-list path. This is a deliberate B1 reading, not a claim that all HTML paths already had the same baseline:

| Path | Baseline when the carrier is absent/empty | Captured prefix | Suffix (unlisted members) |
|---|---|---|---|
| Query-collection HTML | existing deterministic URI sort (`CollectionEndpointHandler` URI-sorts the member views before ranking) | stable captured prefix | keeps the URI baseline order |
| Document-list HTML | existing `HtmlView`/Jena iteration order — **no new baseline sort** (`DocumentEndpointHandler.applyMemberOrder` stable-rank-sorts the existing view list) | stable captured prefix | keeps the existing relative order; absent/empty-carrier output is unchanged (see the equivalence note below) |
| Framed JSON-LD (both paths) | previous model-iteration order | captured prefix | keeps model-iteration suffix order |
| Other RDF formats and descriptions | unchanged | — | unchanged |

*Fallback-equivalence note (added 2026-12-25, documentation audit):* "unchanged" fallback output in
the matrix above means **equivalence modulo fresh blank-node labels and top-level `@graph` subject
order only**, matching the canonicalising response assertions of `DocumentListEmissionOrderIntegrationTest`
(`canonicaliseResponse` normalises exactly those two dimensions). `hydra:member` arrays are
deliberately never canonicalised, and more than one distinct fresh blank-node label fails loudly.
No raw-byte comparison test exists or is claimed.

Accordingly, decision 4's "`DocumentEndpointHandler` … untouched" is amended by the B1 amendment above (document lists gain the consumer seam), and decision 5's unqualified "HTML fallback remains deterministic URI order" is amended by this matrix: the deterministic URI order is the query-collection HTML baseline, while the document-list HTML baseline is the pre-existing `HtmlView`/Jena iteration order. The opt-in default `false`, the per-source verification gate (decision 6) and the absent/empty-carrier and over-ceiling fallbacks are unchanged; §2.2–§2.5 of the [design analysis](../analysis/05-architecture/emission-order-beyond-query-collections-design.md) (subject-bound collections, other RDF serialisations, embedded islands, per-endpoint catalogue) remain unbuilt.

*Gate correction (2026-12-25, implemented in this increment):* **capture additionally requires the actual list contract.** Next to the opt-in flag, the `list` profile and `resourceType ∈ {"collection", "document"}` (the `aca3926` gate recorded above), the `SparqlEndpointRepository` gate also requires `carriesListContract(spResource)`: `collection`, `page` and `pageSize` (ADR 0015, decision 3) must all be present in `spResource.variables()`, read null-safe (`null` variables count as an empty map). The web handlers set all three for every genuine list request, including the shared bare `_inverse` overview, and the start-up validator reserves the names against path-variable collisions, so a list-named non-list description negotiated or forced onto the `list` profile carries none of them and stays on the plain path, while genuine query collections, document lists and the shared inverse overview still capture. The original B1 commit remains `aca3926`; the correction is implemented in this increment (no separate commit hash). **Parent integration evidence, 2026-12-25T15:04:50+01:00, on the integrated working tree:** full offline reactor BUILD SUCCESS in 01:03 — 1,780 tests, 0 failures, 0 errors, 16 skipped across 12 modules; focused `SparqlEndpointRepositoryTest` 34/34 and `DocumentListEmissionOrderIntegrationTest` 8/8, zero failures/errors. The B1 code reviewer found no code defect, and its stale-report evidence concern is addressed by these current parent runs. The B2–B5 scope and the fallback-equivalence qualifications (modulo fresh blank-node labels and top-level `@graph` subject order; `hydra:member` arrays uncanonicalised) are unchanged.

## Alternatives considered

- **An endpoint-level flag evaluated in the handler:** rejected. One repository serves several endpoints, so capture would still run for ungated endpoints and could affect graph construction and ceiling prefixes. A future per-endpoint capability catalogue keyed by `configid` remains a separate product choice.
- **Repository access to Spring configuration:** rejected; it would cross the adapter/bootstrap boundary. Constructor wiring keeps that boundary intact.
- **Best-effort order for every source:** rejected by the product owner; an unverified order must not be presented as meaningful.
- **Making every graph insertion-ordered:** rejected as a broad change to hash behaviour and out-of-scope pages. The explicit carrier is additive and leaves the delegate unchanged.
- **Emission-ordered document lists and subject-bound collections:** rejected for this feature; they need their own plumbing and product decision. *(State at writing time; document lists were later approved and implemented as emission B1, commit `aca3926` — see the amendments above. Subject-bound collections remain gated as B2.)*
- **Preserving `memberOrder` over the ceiling:** rejected for now; the existing incomplete-page fallback is safer and simpler.

## Consequences

- AC-2.4 is implemented **only for a verified, opted-in source**. ADR 0115 and spec 087 are amended accordingly; their original unconditional wording is not silently claimed as satisfied for every source.
- Existing tenants see no behaviour change while the flag is absent or false. No production data source is enabled by this change.
- Operators own the per-source verification record and its expiry/reverification triggers. SPieGeL does not claim that QLever, Virtuoso, Trino or every SPARQL endpoint generally preserves `ORDER BY` through `CONSTRUCT`.
- The query-collection page — and, since emission B1 (commit `aca3926`), the document-list page — can now expose the observed order in HTML and framed JSON-LD without changing the graph's triple set or the paging window.

## Verification evidence

The phase-1 core received independent **APPROVE** in `/tmp/review-emission-order-core.md`. The design and its alternatives are preserved in `/tmp/emission-order-design-final-addendum.md`.

A real repository probe against official **QLever 0.7.0** (`adfreiburg/qlever:0.7.0`, image index `sha256:fb65a14a58af969dde7a1bcc2a225372735967f97573560d53a42ba73ca50c8a`, server git `9365b79`) matched raw response order to repository `ListPageGraph.memberOrder` for DESC `[c,a,b]`, ASC control `[b,a,c]`, page size 2, size-1 pages, an empty page and duplicate deduplication. Ten raw DESC responses were byte-identical and twelve direct repository runs matched. Evidence: `/tmp/qlever-emission-order-probe.md`, `/tmp/qlever-emission-order/direct-verification/summary.json` and `/tmp/qlever-emission-order/probe/repository-runs.jsonl`.

This proves only the tested QLever version, dataset and query family. Eleven auxiliary `proxied` outcomes were separately captured as **404 `Unknown path` from the probe proxy**, not as QLever or repository-capture failures; that transport variant remains unverified. No application data source was enabled and the default remains `false`.

## Implementation note

Phase 1 landed as `68d5f53` with the review trailer issue corrected. Phase 2 is integrated on `integration/emission-order-phase2` after merging mainline `e8ac142` (merge `c13bf39`). `ApplicationConfigEmissionOrderTest` adds three real Spring-binding/wiring cases. `QueryCollectionFilterSortIntegrationTest` adds seven cases for HTML order and absent-member intersection, JSON-LD order, unlisted/blank-node suffixes, the pure intersection seam, absent/empty fallback, real ceiling behaviour and subject-bound preservation.

The preserved scaffolding first failed compilation because `memberOrderOf` did not exist (`/tmp/emission-phase2-scaffolding-red.log`). After implementation, the focused **56 REST + 3 bootstrap tests passed three consecutive times** (`/tmp/emission-phase2-focused-stability-{1,2,3}.log`). Mutation checks then disabled order propagation and the repository flag: four behavioural REST tests and the true-flag bootstrap test failed as predicted, and the production files were restored byte-for-byte before the green runs (`/tmp/emission-phase2-mutation-red.log`, `/tmp/emission-phase2-flag-mutation-red.log`). A response-comparison test was corrected to canonicalise fresh blank-node labels and top-level `@graph` subject order only; `hydra:member` arrays are never sorted by that helper, and multiple distinct blank-node labels fail loudly. The ceiling fixture is iteration-order sensitive and must be re-pinned on JDK/Jena upgrades.

Full clean reactor verification passed: **1,513 tests, 0 failures, 0 errors, 16 skipped** — 1,479
mainline tests + 24 approved phase-1 core tests + 10 new phase-2 tests
(`/tmp/emission-phase2-clean-verify.log`). The final strict MkDocs build is green
(`/tmp/emission-phase2-mkdocs-final.log`). The same totals and evidence are recorded in
[spec 099](../specs/099-emission-order/spec.md).
