# Traceability

This matrix links every function of the predecessor, and every requirement of the [X-Cite](../01-context/background.md#x-cite) project, to a requirement, a priority and the SPieGeL component expected to implement it. Component names refer to [Module structure](../05-architecture/module-structure.md).

| Function | Predecessor | X-Cite | Requirement(s) | Priority | Phase | Component |
|---|---|---|---|---|---|---|
| Configurable data sources | implicit, one triple store per domain | basic (M) | FR-DS-01 | M | 1 | `spiegel-adapter-out-virtuoso` |
| URI template → queries | XML query catalogue | basic (M) | FR-URI-01, FR-RA-01, FR-RA-02 | M | 1 | `spiegel-adapter-in-rest` (templates), `spiegel-adapter-out-sparqlendpoint` (queries) |
| Endpoints by kind, each optional, the same in every set-up | routes generated per domain; fixed kinds | — | FR-EP-01 to 05 | M | 1 | `spiegel-adapter-in-rest`, `spiegel-bootstrap` ([ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)) |
| Collections as endpoints | configured queries and subject-bound collections, filter/sort parameters and HTML form, verified opt-in emission order | — | FR-EP-06 | C | 2 | `spiegel-adapter-in-rest`, `spiegel-bootstrap` ([ADR 0069](../../adr/0069-query-collection.md), [ADR 0115](../../adr/0115-collection-filter-and-sort-design.md), [ADR 0126](../../adr/0126-collection-filter-form-design.md), [ADR 0127](../../adr/0127-verified-emission-order-for-query-collections.md)) |
| Resource URIs of any shape | no | — | FR-URI-13 | M | 1 | `spiegel-adapter-in-rest`, `spiegel-bootstrap` (path-template resolver; phase 1 `uri-parameter` resolver with allowlist: [ADR 0121](../../adr/0121-alternative-resource-uri-resolvers-design.md), [spec 093](../../specs/093-alternative-resource-uri-resolvers/spec.md); `data-lookup` remains gated on demonstrated need) |
| Hash URIs: one fixed fragment (phase 1), or a document with all its fragments (phase 2) | `ns` pages only | — | FR-URI-12 | M | 1, 2 | `spiegel-adapter-in-rest`, `spiegel-adapter-out-sparqlendpoint` |
| Content negotiation | yes | basic (M) | FR-CN-01, FR-CN-05 | M | 1 | `spiegel-adapter-in-rest` |
| Negotiation that caches and HTTP tools understand (`Vary`, `Content-Location`, quality values, `HEAD`) | not checked | — | FR-CN-06 to 09 | M | 1 | `spiegel-adapter-in-rest` |
| Errors that machines can read (`application/problem+json`) | not checked | — | FR-CN-10 | S | 1 | `spiegel-adapter-in-rest` |
| JSON-LD for web developers (frame, context per domain) | not checked | — | FR-CN-11 | S | 1 | `spiegel-adapter-in-rest`, tenant configuration, context generator |
| Links between a thing and its document in the RDF | only where the data has them | — | FR-URI-07 | S | 1 | `spiegel-application` |
| Moved, withdrawn and removed URIs (`301`, status, `410`) | no | — | FR-URI-08 to 11, NFR-OPEN-02 | M | 2 | `spiegel-application`, `spiegel-adapter-in-rest`, tenant configuration |
| Simple HTML pages | XSLT | basic (M) | FR-HTML-01 | M | 1 | `spiegel-adapter-in-rest` |
| Front page per domain | static, per domain | basic (M) | FR-HTML-02 | M | 1 | `spiegel-adapter-in-rest` |
| Portal page linking all domains | no; static pages, nothing discovered | — | FR-HTML-08 | S | 2 | `spiegel-adapter-in-rest`, `spiegel-bootstrap` |
| Discovered front-page blocks (catalogues, thesauri, classes) | no; maintained by hand | — | FR-HTML-09 | S | 1 | `spiegel-application`, `spiegel-adapter-in-rest` |
| Structure of a domain's data (declared shapes and cube structures, derived summary) | no | — | FR-HTML-15 | C | 2 | `spiegel-application`, `spiegel-adapter-in-rest`, tenant queries |
| Dataset description per domain (DCAT, VoID) | no | — | FR-META-01 | S | 1 | `spiegel-application`, `spiegel-adapter-in-rest`, `spiegel-bootstrap` |
| Licence findable in data, headers and pages | no | — | FR-META-02 | M | 1 | `spiegel-bootstrap`, `spiegel-adapter-in-rest` |
| SPARQL Service Description | no | — | FR-META-03 | S | 2 | `spiegel-adapter-in-rest` |
| Example queries as `.rq` files, tested against the store; phase 1 fills the island from page-model examples, while the complete file/store-build coverage remains open | example queries in the editor component | — | FR-SPARQL-04 | S | 2 | `spiegel-adapter-in-rest`, tenant configuration; phase-1 island: [spec 096](../../specs/096-sparql-editor-island/spec.md), [ADR 0124](../../adr/0124-sparql-editor-island-design.md) |
| `id` → `doc` 303 | at the reverse proxy | — | FR-URI-02 | M | 1 | `spiegel-adapter-in-rest` by default, or the proxy ([ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)) |
| `ns` vocabulary pages | yes | — | FR-URI-03, FR-RA-05 | M | 2 | `spiegel-application` |
| Skolem IRIs | **missing** | — | FR-URI-04 | M | 2 | `spiegel-application` |
| ELI paths | **missing** | — | FR-URI-05 | S | 2 | `spiegel-application` |
| Several domains in one deployment | yes (runtime-generated routes) | extended (C) | FR-MT-01, FR-MT-02 | M | 2 | `spiegel-application`, `spiegel-bootstrap` |
| Profile-dependent queries | intended, **not in effect** | extended (C) | FR-RA-03, FR-CN-03 | M | 2 | `spiegel-application` |
| Context-specific HTML | partly, per domain | extended (C) | FR-HTML-03 | S | 2 | `spiegel-adapter-in-rest` |
| Authentication and access levels | yes, five levels | extended (C) | FR-AC-01 to 03, NFR-SEC-02 | M | 2 | `spiegel-adapter-in-rest`, `spiegel-application` |
| Public `/sparql`; phase 1 adds the editor island, while federation and VoID autocomplete remain phase 2 | yes | — | FR-SPARQL-01 to 04 | M | 2 | `spiegel-adapter-in-rest`, `spiegel-adapter-out-virtuoso`; phase-1 island: [spec 096](../../specs/096-sparql-editor-island/spec.md), [ADR 0124](../../adr/0124-sparql-editor-island-design.md) |
| Properties, values and types as links to their IRIs | yes (XSLT `set-label`, `set-content`) | — | FR-HTML-10 | M | 1 | `spiegel-adapter-in-rest` |
| Labels for terms of external vocabularies and resources of other domains | only if the vocabulary is in the domain's store | — | FR-HTML-11 | S | 1 | `spiegel-adapter-in-rest`, `spiegel-bootstrap` (extracts in the configuration, [ADR 0021](../../adr/0021-labels-of-external-vocabularies.md)); cross-domain extracts phase 1: extraction tool in `spiegel-tools`, [ADR 0122](../../adr/0122-cross-domain-resource-labels-design.md), [spec 094](../../specs/094-cross-domain-resource-labels/spec.md); lookups (phase 2) remain gated |
| Multilingual HTML (data labels and interface texts) | no; fixed label order, Dutch interface texts in the XSLT | — | FR-HTML-12 | S | 2 | `spiegel-adapter-in-rest` |
| Machine-readable HTML (subject IRI, alternate links, embedded JSON-LD) | partly (`ld-subject` convention) | — | FR-HTML-04 | S | 1 | `spiegel-adapter-in-rest` |
| Standard SPARQL result formats | partly (SPARQL JSON for the old components) | — | FR-SPARQL-02 | M | 2 | `spiegel-adapter-in-rest` |
| Browsing relations, trees, collections | in the browser | — | FR-HTML-05 | M | 2 | `spiegel-adapter-in-rest`, `spiegel-bootstrap` (inverse relations as paged lists: [ADR 0050](../../adr/0050-inverse-relations-are-paged-lists-like-large-properties.md), feature 023; thesaurus hierarchies: [ADR 0057](../../adr/0057-thesaurus-hierarchies-are-bounded-queries-cached-per-boot.md), feature 030; collections: [ADR 0049](../../adr/0049-a-collection-endpoint-serves-skos-collections-with-their-members.md), feature 022) |
| Data-dependent presentation blocks | XSLT rules by type and predicate | — | FR-HTML-06 | S | 2 | `spiegel-adapter-in-rest` |
| Map for resources with a geometry — WKT and CRS-tagged coordinate-pair points implemented; other geometry forms remain follow-ups | one point (`ld-map`) | — | FR-HTML-07 | S | 2 | `spiegel-adapter-in-rest` ([ADR 0086](../../adr/0086-maps-geometries-crs.md), [ADR 0119](../../adr/0119-coordinate-pair-geometry-design.md)) |
| Departmental design system and content without JavaScript; the phase-1 editor island preserves the server-rendered no-JavaScript form | no (`omgeving-ld`, Vue 2) | — | NFR-UI-01, NFR-UI-04 | M | 1 | `spiegel-adapter-in-rest`; editor island evidence: [spec 096](../../specs/096-sparql-editor-island/spec.md) |
| Accessibility and CSP; the phase-1 island uses strict CSP, a shadow root and a keyboard hatch, with zero axe violations in Chrome/Firefox and Safari/real screen readers still unmeasured | not assessed | — | NFR-UI-02, NFR-UI-03 | M | 1 | `spiegel-adapter-in-rest`; editor island evidence: [spec 096](../../specs/096-sparql-editor-island/spec.md) |
| Keyword search | yes (`bif:contains`) | — | FR-SRCH-01 | S | 2 | `spiegel-application` (`SearchPort`), out-adapter (`SparqlSearchPort`) on the data source's own full-text index — landed in feature 035: [ADR 0062](../../adr/0062-keyword-search-goes-through-a-port-with-a-configurable-full-text-query.md), [spec 035](../../specs/035-search/spec.md); no external search backend |
| Non-RDF sources through mappings (RML, R2RML) | no | extended (C) | FR-DS-02 | C | later | `spiegel-adapter-out-virtuoso` (Ontop endpoint); none if materialised ([ADR 0009](../../adr/0009-ontop-for-relational-sources.md)); direct declarative file/JDBC adapters (CSV, JSON, PostgreSQL, Trino) landed for resource descriptions and the application's own lookups only — no arbitrary SPARQL — features 043/045/046/049/050: [ADR 0080](../../adr/0080-direct-file-and-jdbc-sources-in-spiegel.md), [spec 043](../../specs/043-csv-source/spec.md), [spec 045](../../specs/045-json-source/spec.md), [spec 046](../../specs/046-postgres-source/spec.md), [spec 049](../../specs/049-trino-source/spec.md), [spec 050](../../specs/050-file-iri-reload/spec.md) |
| Full-text search across sources | no | won't (W) | FR-SRCH-02 | C | later | `spiegel-application` (`CrossSourceSearchService` merging `SearchPort`s) — landed in feature 054: [ADR 0082](../../adr/0082-cross-source-search.md), [spec 054](../../specs/054-cross-source-search/spec.md); no external search backend |
| Elasticsearch source | no | won't (W) | FR-DS-03 | W | — | — |
| The configured queries define the description | yes | — | FR-RA-06 | M | 1 | `spiegel-adapter-out-sparqlendpoint`, tenant configuration |
| Paging of large properties, in HTML and RDF alike | no | — | FR-RA-07 | M | 1 | `spiegel-application`, `spiegel-adapter-in-rest`, tenant configuration |
| Links to other distributions (OGC API, WFS, map viewers) | no | — | FR-HTML-13 | S | 2 | `spiegel-application`, `spiegel-adapter-in-rest` |
| Sitemap, `robots.txt`, canonical and alternate links | not checked | — | FR-HTML-16 | S | 1 | `spiegel-adapter-in-rest`, tenant configuration |
| schema.org and Open Graph for search engines and link previews | not checked | — | FR-HTML-17 | S | 1 | `spiegel-adapter-in-rest` |
| Images of a resource shown on its page | no | — | FR-HTML-14 | S | 2 | `spiegel-adapter-in-rest`, `spiegel-bootstrap` |
| Discovery of event streams (LDES) | no | — | FR-ES-01 | S | 2 | `spiegel-adapter-in-rest`, `spiegel-application` ([ADR 0023](../../adr/0023-event-stream-discovery-and-versions.md)) |
| Assisted (LLM) query building | no | won't (W) | — | W | — | — |
| Reconciliation | present, not routed | — | — | — | — | retired unless needed |
| Linked Data Fragments | present, not routed | — | — | — | — | retired unless needed |
| Data dump | placeholder | — | — | — | — | covered by event streams (ADR 0006) |
| Caching | two layers, per script | — | NFR-OPS-03, NFR-SEC-03 | S | 1 | `spiegel-bootstrap` |
| Concurrency limit per store | yes (5 concurrent, queue of 500) | — | NFR-OPS-02 | M | 1 | `spiegel-adapter-out-virtuoso` |
| Rate limiting per client (`429`) | no | — | NFR-OPS-08 | S | 1 | `spiegel-adapter-in-rest`, `RateLimitPort` ([ADR 0022](../../adr/0022-edge-concerns.md)) |
| Personal data: store's responsibility for the data; minimised in logs, counters and metrics; caching per access level | not assessed | — | NFR-PRIV-01 to 03 | M | 1 | `spiegel-bootstrap`, `spiegel-adapter-in-rest`, loading chain |
| Response time, throughput and availability targets | not defined | — | NFR-PERF-01 to 05 | M | 1 | `spiegel-bootstrap`, all adapters |
| Ceiling on the size of a description | no | — | NFR-OPS-09 | M | 1 | `spiegel-application`, `spiegel-adapter-out-virtuoso` |
| Open CORS | yes | — | NFR-OPEN-01 | M | 1 | `spiegel-adapter-in-rest`, not at the proxy ([ADR 0022](../../adr/0022-edge-concerns.md)) |

## Reading the "X-Cite" column

The X-Cite project grades its needs as *basic* (must have) and *extended* (could have). Several items it grades as *could have* (several domains, profiles, authentication) are **must have** for replacing the predecessor. The *Priority* column therefore takes the stricter of the two.
