# Emission order beyond query collections — design analysis (gated, not built)

- **Implementation status (2026-12-25):** §2.1 (document lists) is **implemented** as the approved emission B1 increment on branch `001-dereference-resource-as-rdf`: the capture gate in `SparqlEndpointRepository` now also admits `resourceType == "document"` on the `list` profile, and `DocumentEndpointHandler` applies the captured order through the same `CollectionEndpointHandler.memberOrderOf` intersection seam to the HTML member list (stable rank sort on the existing view list, no new baseline sort) and the framed JSON-LD member array (four-argument `FramedJsonLdWriter.write`). The capability stays opt-in per verified data source with default `false`; absent/empty-carrier, over-ceiling and description-path fallbacks are byte-identical. Verified red-first with mutation checks (`DocumentListEmissionOrderIntegrationTest`, `SparqlEndpointRepositoryTest`) and a green full reactor; ADR 0127 carries the dated amendment. §2.2–§2.5 remain unbuilt proposals.
- **Status at writing time:** Design analysis only. **No code was changed and no build was started.** The accepted scope of [ADR 0127](../../adr/0127-verified-emission-order-for-query-collections.md) — query collections only, opt-in per verified data source, default `false` — stood unchanged; every extension below was a proposal that needs its own product decision and verification evidence.
- **Date:** 2026-12-25
- **Context:** spec 087 AC-2.4's open cell and the amendments in [ADR 0115](../../adr/0115-collection-filter-and-sort-design.md) asked for emission-order rendering beyond what feature 099 delivered. ADR 0127 deliberately scoped phase 1–2 to query collections and named the remaining targets as separate work: document lists, subject-bound collections, other RDF serialisations, embedded islands, and a per-endpoint capability catalogue.

## 1. The current mechanism (verified in the code)

- **Capture** (`SparqlEndpointRepository`, feature 099): gated on `emissionOrderEnabled && profile == list && resourceType == "collection"`. The gated path drains `execConstructTriples()` once into the same Jena model as before and records **named `hydra:member` object IRIs**, deduplicated at first occurrence, in `ListPageGraph.memberOrder` — an explicit carrier, because the hash-backed Commons RDF graph and the Jena model do not preserve insertion order.
- **Carriage**: `ListPageGraph` (spiegel-model) wraps the delegate graph and travels through the description cache; the cache key is unchanged.
- **Consumption** (`CollectionEndpointHandler.memberOrderOf`): only the query-collection **HTML list** and the **framed JSON-LD member array** intersect the captured IRIs with the actual named page members; unlisted members keep their existing suffix order; an absent or empty carrier retains the previous output; the over-ceiling rebuild drops the carrier. *(Amended 2026-12-25 (emission B1): consumption is no longer query-collection-only — `DocumentEndpointHandler` applies the same `memberOrderOf` intersection seam to the document-list **HTML member list** and **framed JSON-LD member array**, per §2.1 and the per-path matrix below. This bullet describes the feature 099 mechanism as verified at writing time.)*
- **Verification gate** (ADR 0127, decision 6): an operator sets `emission-order: true` only after recording evidence for the exact source, version, deployment and query family; an unverified source remaining `false` is a valid steady state.

## 2. Targets analyzed

### 2.1 Document lists (`_property` / `_inverse` on document endpoints) — **mechanism fits**

The shipped list page queries emit one `hydra:member` triple per member (the `ListQueries` contract in `spiegel-adapter-out-sparqlendpoint`), so the existing carrier captures their emission order unchanged. What is missing is only the gate and the consumer:

- the repository gate excludes `resourceType == "document"`;
- `DocumentEndpointHandler` renders its lists through the no-order path and has no `memberOrderOf` seam.

**Design:** widen the capture gate to `profile == list` for both resource types (the carrier and cache need no change — the cache key already carries resource type and profile), and give `DocumentEndpointHandler` the same intersection seam the collection handler has. **Recommendation: the smallest, safest extension**; same verification gate per source, same absent/empty fallback, same ceiling behaviour.

**Implemented (2026-12-25, emission B1):** exactly this design. The gate in `SparqlEndpointRepository.findByResource` admits `resourceType == "document"` next to `"collection"`; `DocumentEndpointHandler` computes the intersected order with the shared `CollectionEndpointHandler.memberOrderOf` over the rendered page's `hydra:member` objects and applies it in `htmlResponse` (stable rank sort on the view's members list) and at the framed JSON-LD call site (four-argument writer; descriptions pass the empty list, byte-identical to the three-argument output). `ListPageGraph`, the cache and `GetResourceService.capAtCeiling` are unchanged, so the ceiling behaviour is the shared, already-pinned one. Focused tests: `DocumentListEmissionOrderIntegrationTest` (8 cases) and the flipped/added gate cases in `SparqlEndpointRepositoryTest`, verified red-first and with mutation checks.

### 2.2 Subject-bound collections — **mechanism does not directly fit**

A subject-bound collection derives its member list from the subject's **description graph** (incoming relations), not from a paged list query emitting `hydra:member`. The carrier records `hydra:member` objects only, so there is nothing to capture on this path today.

**Design options:** (a) leave out of scope (status quo — recommended until a tenant demands it); (b) define a capture contract for the subject-bound path (for example a configured member predicate whose object order in the CONSTRUCT result is recorded) — a new mechanism, not an extension of the existing one; (c) materialise the list as a query collection instead. **Recommendation: (a) now; (b) only on demonstrated demand, as its own feature with its own verification matrix.**

### 2.3 Other RDF serialisations (Turtle, RDF/XML, N-Triples, …) — **semantics conflict**

RDF graphs are unordered; triple order in a serialisation is presentational and consumers must not rely on it. The framed JSON-LD member array is ordered because JSON arrays are ordered — that is why it is in scope today. Serialising Turtle & co. in emission order would require rebuilding the model in carrier order before serialising (Jena models do not iterate in insertion order), i.e. new plumbing for a guarantee the format cannot carry.

**Recommendation: keep RDF serialisations unordered (status quo).** If a consumer demand appears, treat it as a presentational option per format with its own product decision — never as an RDF semantics claim.

### 2.4 Embedded islands (`HtmlEmbed`) — **carrier fits where the island renders members**

An island that renders a member list from page-model data can consume the same carrier the way the HTML list does, provided the page model carries it. **Recommendation: design per island when one actually renders members; no generic plumbing now.**

### 2.5 Per-endpoint capability catalogue keyed by `configid` — **separate product choice**

ADR 0127 already names this: one repository serves several endpoints, so a repository-level flag captures for ungated endpoints too. A catalogue keyed by `configid` would gate capture per endpoint. **Recommendation: only if per-endpoint opt-in is demanded; it changes the configuration surface and needs its own ADR.**

## 3. Cross-cutting forces (unchanged by any extension)

- **Opt-in per verified source, default `false`, no best-effort** (ADR 0127, decisions 1 and 6): every extension inherits the verification gate; re-verify after source, Jena, template or deployment changes.
- **No order claim without a carrier**: hash-backed graphs never yield emission order; any new consumer needs the explicit carrier or its own capture contract.
- **Fallbacks stay byte-identical**: absent/empty carrier, over-ceiling rebuild, unlisted members — the previous deterministic output remains the fallback. *(Amended 2026-12-25 (emission B1): the original "IRI/URI sort remains the fallback everywhere" is over-broad and is corrected here. The deterministic IRI/URI sort is the query-collection HTML baseline only; the document-list HTML path keeps its pre-existing `HtmlView`/Jena iteration baseline with no new baseline sort, so its absent/empty-carrier output stays byte-identical without ever having been URI-sorted. Framed JSON-LD keeps model-iteration suffix order on both paths. See the per-path matrix below — a deliberate B1 reading, not a claim that all HTML paths already shared one baseline.)*
- **Cache and entity tags**: the carrier travels inside the cached graph; cache keys and entity tags do not change (ADR 0020).

**Per-path baseline/suffix matrix (added 2026-12-25, emission B1 review fix).** Recorded explicitly so no reader infers a single deterministic URI fallback on every HTML path or that document lists stayed excluded. The two HTML paths had different baselines before B1 and keep them; B1 deliberately adds no new baseline sort on the document-list path. This is a deliberate B1 reading, not a claim that all HTML paths already had the same baseline:

| Path | Baseline when the carrier is absent/empty | Captured prefix | Suffix (unlisted members) |
|---|---|---|---|
| Query-collection HTML | existing deterministic URI sort (`CollectionEndpointHandler` URI-sorts the member views before ranking) | stable captured prefix | keeps the URI baseline order |
| Document-list HTML | existing `HtmlView`/Jena iteration order — **no new baseline sort** (`DocumentEndpointHandler.applyMemberOrder` stable-rank-sorts the existing view list) | stable captured prefix | keeps the existing relative order; absent/empty-carrier output stays byte-identical |
| Framed JSON-LD (both paths) | previous model-iteration order | captured prefix | keeps model-iteration suffix order |
| Other RDF formats and descriptions | unchanged | — | unchanged |

The same matrix is recorded in [ADR 0127](../../adr/0127-verified-emission-order-for-query-collections.md). The opt-in default `false` and the per-source verification gate are unchanged; §2.2–§2.5 above remain unbuilt proposals.

## 4. Product decisions needed before any build

1. **Document lists in scope?** (recommended: yes, as the first extension — §2.1.) **Decided yes; implemented as emission B1 on 2026-12-25.**
2. **Subject-bound collections:** leave out (recommended) or design a new capture contract (own feature).
3. **RDF serialisations:** keep unordered (recommended) or add a presentational option per format.
4. **Islands:** per island on demand (recommended) or generic plumbing now.
5. **Per-endpoint catalogue:** only on demand, own ADR (recommended).

## 5. Verification strategy for any future build

Whatever is built inherits feature 099's evidence standard: red-first scaffolding, focused stability runs, mutation checks that disable order propagation and the source flag (tests must fail as predicted), byte-for-byte restoration, response-comparison tests that canonicalise only fresh blank-node labels, and — per source — recorded real-source evidence before `emission-order: true` is set (ADR 0127, decision 6). The ceiling fixture is iteration-order sensitive and must be re-pinned on JDK/Jena upgrades.
