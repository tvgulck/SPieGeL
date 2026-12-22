# Feature 030: Thesaurus hierarchy on concept scheme pages (FR-HTML-05, hierarchy part)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/030-thesaurus-hierarchy` (feature 030)

---

## Problem Statement

FR-HTML-05 asks that users can explore beyond one resource: which resources refer to it (feature 023), **the hierarchy of a thesaurus**, the structure of a catalogue, and the members of a collection (feature 022). The hierarchy of a thesaurus was still missing: a visitor on the HTML document page of a `skos:ConceptScheme` saw only the scheme's own description — not its top concepts and their narrower descendants — and had to write SPARQL to browse the thesaurus. A hierarchy can be large, so it must be bounded and must not become a bulk channel (FR-RA-07: a client that needs everything uses SPARQL, a dump or an event stream).

## Goals

- The tenant configuration gains one group of **hierarchy settings**, appended as ONE component at the end of `TenantConfiguration` and `TenantProperties` (after `layouts` (028) respectively `dumps` (029)): `enabled` (default `false`), `max-depth` (default 3), `max-nodes` (default 100).
- When the tenant enables the hierarchy and the described resource is a **`skos:ConceptScheme`**, the HTML document page shows a **hierarchy section**: the top concepts (`skos:topConceptOf` the scheme, or *narrower roots* — a concept `skos:inScheme` the scheme with `skos:narrower` children but no `skos:broader` parent) and their narrower descendants up to `max-depth`, bounded by `max-nodes`, rendered as a **nested list**; each entry is a link to the concept's URI, labelled by its label with the same label resolution as the rest of the page (the labels the query returns, then the tenant's vocabulary extracts (027), then a prefixed name, else the full IRI; language priority as everywhere (FR-HTML-10/12)).
- The hierarchy is fetched with **ONE bounded SPARQL query** on the tenant's **default data source** at the **public access level**, **policy-checked** like any query (ADR 0011), and **cached per boot per resource** (NFR-OPS-03) — the `DataSourceBinding` pattern of the front-page blocks (feature 015).
- Without a data source, when the hierarchy is disabled (the default), or when the query fails: **no section, the page is unchanged**, and no query is sent. **RDF answers are unchanged** — the hierarchy is HTML-only and never enters the description graph, the JSON-LD embed or the entity tag.

## Non-Goals

- A paged or searchable hierarchy: the section is one bounded preview, not a paged Hydra list; long lists stay paged through the existing list mechanism (ADR 0015), and a client that needs the whole thesaurus uses SPARQL, a dump or an event stream (FR-RA-07).
- Hierarchies of other kinds of resource (the structure of a catalogue): a separate feature; SKOS collections have their own endpoint (feature 022).
- The hierarchy in RDF answers, the JSON-LD embed or the schema.org block: HTML only.
- The compact page layout (`description-compact`, feature 028) does not show the section, consistent with that layout omitting the inverse-relations block and the lists navigation.
- Polyhierarchy as a graph: a concept with several `skos:broader` parents is attached to the first parent that is part of the result set, so the section is a tree; cycles are broken.

## User Stories

### Story 1: Browse a thesaurus from its scheme page

**As a** visitor of a domain that publishes a thesaurus
**I want** the top concepts and their narrower descendants on the concept scheme's HTML page
**So that** I can explore the thesaurus without writing SPARQL

**Acceptance criteria:**

- [ ] **AC-1.1** When `GET /doc/…` with `Accept: text/html` describes a resource typed `skos:ConceptScheme` and the tenant enables `hierarchy` Then the page shows a *Hierarchy* section with the top concepts and their narrower descendants up to `max-depth` as a nested list of links, at most `max-nodes` entries, and exactly one bounded query was run on the tenant's default data source
- [ ] **AC-1.2** Each entry links to the concept's URI and is labelled by its label, chosen by the tenant's language priority; a concept without a label is labelled by its IRI
- [ ] **AC-1.3** When the tenant does not enable `hierarchy` (the default) or has no default data source Then the page is unchanged and no hierarchy query is sent
- [ ] **AC-1.4** When the described resource is not a `skos:ConceptScheme` Then no section is shown and no hierarchy query is sent
- [ ] **AC-1.5** A second request for the same scheme page is served from the per-boot cache without another query
- [ ] **AC-1.6** The RDF answers of the same page are unchanged and fetch no hierarchy; an unknown resource still answers the `404` problem

## Technical Design

- **Configuration.** New nested record `TenantConfiguration.Hierarchy(boolean enabled, int maxDepth, int maxNodes)` with `Hierarchy.DEFAULT` (disabled, 3, 100) and bounds validation (depth 1–10, nodes 1–10000); appended as the single component `hierarchy` at the **end** of `TenantConfiguration` (after `layouts`). `TenantProperties.HierarchyProperties(Boolean enabled, Integer maxDepth, Integer maxNodes)` appended at the end (after `dumps`); the bootstrap (`ApplicationConfig.hierarchyOf`) maps it with the shared defaults. All canonical-constructor call sites in the repo pass one extra argument at the end.
- **`ThesaurusHierarchy`** (new class in the web adapter's `endpoint` package): builds the one query, checks it with `QueryPolicy.check`, runs it through the `DataSourceBinding` of the tenant's default data source with the anonymous `UserContext` (public level) and `maxResults = min(max-nodes, binding.maxResults())`, and caches the resulting tree per boot per scheme URI in a `ConcurrentHashMap`. Any failure (policy violation, store failure, non-SELECT result, an IRI that cannot be embedded in a query) yields an empty tree — cached like any other outcome, so a broken store is not hammered on every request and the page never breaks.
- **The query** (full IRIs throughout, so it parses whatever prefixes the tenant configures): `SELECT ?concept ?labelProperty ?label ?parent` with `UNION` branches — depth 0: the roots (`skos:topConceptOf` the scheme, or narrower roots); one branch per depth 1..`max-depth` with an `skos:narrower` **sequence path of that exact length** (the strict SPARQL 1.1 syntax of the query policy has no `{n,m}` path modifier); `OPTIONAL` labels via `VALUES ?labelProperty { skos:prefLabel, rdfs:label, dct:title }`; `OPTIONAL` `skos:broader` parent; `ORDER BY ?concept`; `LIMIT max-nodes`.
- **Tree building.** The returned labels go into a small Jena model so `HtmlView.labelOf` resolves them like any label on the page; each concept is attached to the first of its `skos:broader` parents that is part of the result set (roots have none); depth and node count are capped defensively on top of the query's own bounds.
- **Rendering.** `EndpointRouteRegistrar.registerDocument` passes the tenant's default `DataSourceBinding` to `DocumentEndpointHandler` (like the page and sitemap handlers). On an HTML, non-list request, when the hierarchy is enabled and the root resource has `rdf:type skos:ConceptScheme`, the handler puts the tree into the view (`HtmlView` holds an empty default). `description.html` renders the section through a recursive fragment in the new `hierarchy.html` template; entries link to the concept URI.

## Test Strategy

- `ThesaurusHierarchyIntegrationTest` (three tenants sharing one stub store): the enabled tenant's scheme page shows the top concepts and a child nested in its own list, the `nl` label wins over `en`, an unlabelled concept falls back to its IRI, and the one query carries the configured bounds (depth-3 sequence path, `LIMIT 100`); two requests for one scheme run one query (per-boot cache); the disabled tenant and the tenant without a data source show no section and query nothing; a `skos:Concept` page shows no section; the Turtle answer is unchanged and fetches nothing; an unknown resource still answers the `404` problem.
