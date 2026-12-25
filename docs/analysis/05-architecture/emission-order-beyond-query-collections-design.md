# Emission order beyond query collections — design analysis (gated, not built)

- **Status:** Design analysis only. **No code is changed and no build is started.** The accepted scope of [ADR 0127](../../adr/0127-verified-emission-order-for-query-collections.md) — query collections only, opt-in per verified data source, default `false` — stands unchanged; every extension below is a proposal that needs its own product decision and verification evidence.
- **Date:** 2026-12-25
- **Context:** spec 087 AC-2.4's open cell and the amendments in [ADR 0115](../../adr/0115-collection-filter-and-sort-design.md) asked for emission-order rendering beyond what feature 099 delivered. ADR 0127 deliberately scoped phase 1–2 to query collections and named the remaining targets as separate work: document lists, subject-bound collections, other RDF serialisations, embedded islands, and a per-endpoint capability catalogue.

## 1. The current mechanism (verified in the code)

- **Capture** (`SparqlEndpointRepository`, feature 099): gated on `emissionOrderEnabled && profile == list && resourceType == "collection"`. The gated path drains `execConstructTriples()` once into the same Jena model as before and records **named `hydra:member` object IRIs**, deduplicated at first occurrence, in `ListPageGraph.memberOrder` — an explicit carrier, because the hash-backed Commons RDF graph and the Jena model do not preserve insertion order.
- **Carriage**: `ListPageGraph` (spiegel-model) wraps the delegate graph and travels through the description cache; the cache key is unchanged.
- **Consumption** (`CollectionEndpointHandler.memberOrderOf`): only the query-collection **HTML list** and the **framed JSON-LD member array** intersect the captured IRIs with the actual named page members; unlisted members keep their existing suffix order; an absent or empty carrier retains the previous output; the over-ceiling rebuild drops the carrier.
- **Verification gate** (ADR 0127, decision 6): an operator sets `emission-order: true` only after recording evidence for the exact source, version, deployment and query family; an unverified source remaining `false` is a valid steady state.

## 2. Targets analyzed

### 2.1 Document lists (`_property` / `_inverse` on document endpoints) — **mechanism fits**

The shipped list page queries emit one `hydra:member` triple per member (the `ListQueries` contract in `spiegel-adapter-out-sparqlendpoint`), so the existing carrier captures their emission order unchanged. What is missing is only the gate and the consumer:

- the repository gate excludes `resourceType == "document"`;
- `DocumentEndpointHandler` renders its lists through the no-order path and has no `memberOrderOf` seam.

**Design:** widen the capture gate to `profile == list` for both resource types (the carrier and cache need no change — the cache key already carries resource type and profile), and give `DocumentEndpointHandler` the same intersection seam the collection handler has. **Recommendation: the smallest, safest extension**; same verification gate per source, same absent/empty fallback, same ceiling behaviour.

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
- **Fallbacks stay byte-identical**: absent/empty carrier, over-ceiling rebuild, unlisted members — the previous deterministic output (IRI/URI sort) remains the fallback everywhere.
- **Cache and entity tags**: the carrier travels inside the cached graph; cache keys and entity tags do not change (ADR 0020).

## 4. Product decisions needed before any build

1. **Document lists in scope?** (recommended: yes, as the first extension — §2.1.)
2. **Subject-bound collections:** leave out (recommended) or design a new capture contract (own feature).
3. **RDF serialisations:** keep unordered (recommended) or add a presentational option per format.
4. **Islands:** per island on demand (recommended) or generic plumbing now.
5. **Per-endpoint catalogue:** only on demand, own ADR (recommended).

## 5. Verification strategy for any future build

Whatever is built inherits feature 099's evidence standard: red-first scaffolding, focused stability runs, mutation checks that disable order propagation and the source flag (tests must fail as predicted), byte-for-byte restoration, response-comparison tests that canonicalise only fresh blank-node labels, and — per source — recorded real-source evidence before `emission-order: true` is set (ADR 0127, decision 6). The ceiling fixture is iteration-order sensitive and must be re-pinned on JDK/Jena upgrades.
