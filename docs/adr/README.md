# Architecture decision records

An architecture decision record (ADR) captures one significant decision: its context, the decision itself and its consequences. ADRs are numbered and never deleted. A decision that is reversed gets a new ADR that supersedes the old one.

Use [`template.md`](template.md) for new records.

| No. | Title | Status |
|---|---|---|
| [0001](0001-record-architecture-decisions.md) | Record architecture decisions | Accepted |
| [0002](0002-documentation-as-markdown-with-mkdocs.md) | Documentation as Markdown, published with MkDocs | Accepted |
| [0003](0003-build-with-jenkins.md) | Build with the departmental Jenkins | Accepted |
| [0004](0004-technology-baseline.md) | Technology baseline | Accepted |
| [0005](0005-flux-design-system-for-html.md) | Use the Flux design system for HTML | Accepted |
| [0006](0006-resources-and-event-streams.md) | Publish resources and event streams as complementary forms | Accepted |
| [0007](0007-uri-as-shared-identifier.md) | Use the URI as the shared identifier in every distribution | Accepted |
| [0008](0008-neo4j-not-a-data-source.md) | Do not use Neo4j as a data source for SPieGeL | Accepted |
| [0009](0009-ontop-for-relational-sources.md) | Translate relational sources with Ontop, materialise other sources with RML | Accepted |
| [0010](0010-jena-graph-types-in-the-core.md) | Use Jena's graph types in the core, keep SPARQL out of it | Accepted |
| [0011](0011-query-policy.md) | Check callers' queries against a query policy before they run | Accepted |
| [0012](0012-tenant-configuration-as-rdf.md) | Describe tenants in RDF, with one generic template and exceptions | Superseded by [0028](0028-tenant-configuration-in-yaml.md) |
| [0013](0013-tenant-configuration-delivery.md) | Deliver tenant configuration as a versioned artefact | Accepted |
| [0014](0014-placement-of-linked-data-components.md) | Keep Linked-Data-specific components in SPieGeL, contribute generic ones to Flux | Accepted |
| [0015](0015-paged-lists-as-resources.md) | Serve large and follow-up data as paged Hydra lists | Accepted |
| [0016](0016-problem-details-for-errors.md) | Answer errors to machines with problem details (RFC 9457) | Accepted |
| [0017](0017-framed-json-ld-with-a-frozen-context.md) | Serve framed JSON-LD with a generated, frozen context | Accepted |
| [0018](0018-personal-data-in-requests-and-caches.md) | Minimise personal data from requests; leave personal data in the data to the store | Accepted |
| [0019](0019-findability.md) | Advertise entry points to search engines, with schema.org for datasets and terms | Accepted |
| [0020](0020-cache-key-and-entity-tag.md) | Key the cache by profile, and tag responses with data and configuration version | Accepted |
| [0021](0021-labels-of-external-vocabularies.md) | Take labels of external vocabularies from reviewed extracts in the configuration | Accepted |
| [0022](0022-edge-concerns.md) | Keep TLS and flood protection at the edge; move the 303, CORS and real rate limits into SPieGeL | Accepted |
| [0023](0023-event-stream-discovery-and-versions.md) | Link resources to their event streams from configuration, and serve versions as ordinary resources | Accepted |
| [0024](0024-json-ld-from-sparql-construct.md) | Compact JSON-LD from CONSTRUCT and DESCRIBE with the tenant's context, unless another form is asked for | Accepted |
| [0025](0025-federated-query-in-the-portal.md) | Offer federated queries in the portal, run by Comunica in the visitor's browser | Accepted |
| [0026](0026-system-boundary.md) | Draw SPieGeL's boundary by what answers requests, what runs in CI, what holds data, and what runs at the consumer | Accepted |
| [0027](0027-html-rendered-on-the-server.md) | Render HTML on the server, as one more format of the same description, with islands for interaction | Accepted |
| [0028](0028-tenant-configuration-in-yaml.md) | Configure tenants in YAML, bound by Spring in spiegel-bootstrap | Accepted |
| [0029](0029-route-resources-to-repositories-outside-the-core.md) | Route each resource to one repository by tenant and URI template, outside the core | Accepted |
| [0030](0030-coding-conventions.md) | Build on Spring's own features, use records for data and Lombok for logging | Accepted |
| [0031](0031-configure-endpoints-by-kind.md) | Configure endpoints by kind, and register them as Spring MVC routes | Accepted |
| [0032](0032-configured-queries-define-a-description.md) | Let the configured queries define the description of a resource | Accepted |
| [0033](0033-dataset-description-and-operations.md) | Dataset description from configuration at the well-known URI, licence on every response, health over the data sources, metrics per tenant | Accepted |
| [0034](0034-negotiate-the-profile-per-request.md) | Negotiate the profile of a description per request: `_profile`, then `Accept-Profile`, then the endpoint's default | Accepted |
| [0035](0035-the-sparql-endpoint-and-its-query-policy-in-the-web-adapter.md) | The `sparql` endpoint kind: service description without a query, policy-checked caller's queries on the endpoint's data source | Accepted |
| [0036](0036-the-uri-policy-is-configuration-ns-fragments-skolem-eli.md) | The URI policy is configuration on the existing endpoint kinds; documents with hash URIs are found by the start of their URI | Accepted |
| [0037](0037-authentication-and-access-levels-in-the-web-adapter.md) | Bearer-token authentication in the web adapter, access level derived from roles per tenant, level in the cache key and private responses | Accepted |
| [0038](0038-moves-and-removals-are-data-on-the-resource-answered-with-301-and-410.md) | A move or removal is data on the resource itself; the document endpoint answers 301 or 410 | Accepted |
| [0039](0039-page-language-negotiation.md) | The HTML page language is negotiated per request and labels follow the tenant's language priority; the language is not part of the cache | Accepted |
| [0040](0040-the-front-page-is-a-page-endpoint.md) | The domain front page is a `page` endpoint, default at `/`; as HTML it is rendered from configuration, as RDF it serves the dataset description | Accepted |
| [0041](0041-the-sparql-editor-is-server-rendered-html-on-the-sparql-endpoint.md) | The SPARQL editor is server-rendered HTML on the `/sparql` endpoint itself; example queries are `.rq` files in the tenant configuration, and the prefixes are published as SHACL declarations | Accepted |
| [0042](0042-front-page-blocks-are-configured-queries-run-public-and-cached-per-boot.md) | Front-page content blocks are configured queries, run at the public access level on the endpoint's data source, bounded, and cached for the boot | Accepted |
| [0043](0043-derived-dataset-statistics-are-void-partitions-cached-per-boot.md) | The derived structure of a domain is published as VoID class/property partitions and a triple count, queried once per boot at the public access level and cached | Accepted |
| [0044](0044-html-pages-carry-their-data-as-json-ld-and-alternate-links.md) | Every HTML page carries its data in machine-readable form: the subject IRI in the markup, `link rel="alternate"` per RDF format, and the description embedded as JSON-LD | Accepted |
| [0045](0045-sitemap-and-robots-per-tenant-with-a-production-flag.md) | Every tenant serves a sitemap and a robots.txt; the sitemap lists entry-point document URIs discovered once per boot, and a production flag decides whether robots.txt allows indexing | Accepted |
| [0046](0046-the-portal-is-a-portal-endpoint-listing-the-configured-tenants.md) | The portal page is a `portal` endpoint on the umbrella tenant, listing the configured tenants as HTML and as a dcat:Catalog in RDF | Accepted |
| [0047](0047-per-access-level-store-credentials-via-secret-store-keys.md) | Each access level maps to its own read-only store credentials per data source, resolved by key from the platform's secret store and sent as a Basic Authorization header | Accepted |
| [0048](0048-schema-org-and-open-graph-on-every-html-page.md) | Every HTML page carries Open Graph tags and a separate schema.org JSON-LD block | Accepted |
| [0049](0049-a-collection-endpoint-serves-skos-collections-with-their-members.md) | A collection endpoint serves a SKOS collection with its members: the description graph plus a `hydra:Collection` at the request URI in RDF, a label-and-members page in HTML | Accepted |
| [0050](0050-inverse-relations-are-paged-lists-like-large-properties.md) | Inverse relations are paged lists like large properties: `_inverse` is gated on the tenant's `inverse-properties`, and the HTML document page shows a bounded count and a link per declared predicate | Accepted |
| [0051](0051-images-are-rendered-server-side-with-configured-renditions-and-csp-hosts.md) | Images are rendered server-side with configured renditions and CSP hosts | Accepted |
| [0052](0052-the-data-version-is-configured-and-flows-into-description-sitemap-and-etag.md) | The data version is configured tenant metadata and flows into the dataset description (pav:version/pav:createdOn), the sitemap lastmod and the entity tag | Accepted |
| [0053](0053-the-portal-discovers-domains-from-the-catalogue-with-a-configurable-source.md) | The portal discovers domains from the umbrella's own catalogue, with a configurable source (configuration, catalogue or both) | Accepted |
| [0054](0054-external-vocabulary-labels-come-from-configured-extracts-with-prefixed-name-fallback.md) | External vocabulary labels come from configured extracts, with prefixed-name fallback | Accepted |
| [0055](0055-page-layouts-are-selected-by-type-or-uri-pattern-from-configuration.md) | Page layouts are selected by type or URI pattern from configuration | Accepted |
| [0056](0056-event-streams-and-dumps-are-declared-as-data-services-in-the-dataset-description.md) | Event streams and dumps are declared as data services in the dataset description | Accepted |
| [0057](0057-thesaurus-hierarchies-are-bounded-queries-cached-per-boot.md) | Thesaurus hierarchies are bounded queries, cached per boot | Accepted |
| [0058](0058-rendering-rules-match-on-datatype-or-predicate-with-shipped-defaults.md) | Rendering rules match on datatype or predicate, with shipped defaults | Accepted |
| [0059](0059-geometry-values-get-a-configured-map-viewer-link.md) | Geometry values get a configured map viewer link | Accepted |
| [0060](0060-externally-published-domains-are-configured-portal-entries.md) | Externally published domains are configured portal entries | Accepted |
| [0061](0061-example-queries-are-verified-against-the-store-when-the-build-opt-in-is-set.md) | Example queries are verified against the store when the build opt-in is set | Accepted |
| [0062](0062-keyword-search-goes-through-a-port-with-a-configurable-full-text-query.md) | Keyword search goes through a port with a configurable full-text query | Accepted |
| [0063](0063-distribution-links-are-configured-per-type-or-pattern-and-exposed-to-machines.md) | Distribution links are configured per type or pattern and exposed to machines | Accepted |
| [0064](0064-class-expressions-are-rendered-as-readable-member-lists.md) | Class expressions are rendered as readable member lists | Accepted |
| [0065](0065-the-events-endpoint-serves-the-configured-event-query-as-a-stream-page.md) | The events endpoint serves the configured event query as a stream page | Accepted |
| [0066](0066-head-content-length.md) | HEAD responses carry the exact Content-Length of the GET | Accepted |
| [0067](0067-genid-skolem.md) | Blank nodes are published as stable Skolem genid IRIs, dereferenceable by configuration | Accepted |
| [0068](0068-list-search.md) | Keyword search within paged lists is a `_search` parameter, filtered in the list queries before paging | Accepted |
| [0069](0069-query-collection.md) | A collection endpoint with its own query lists the query's results as a paged hydra:Collection | Accepted |
| [0070](0070-csv-source.md) | A CSV file is published as Linked Data through a declarative column-to-predicate mapping | Accepted |
| [0071](0071-event-publisher.md) | Detected moves and removals are published through an outbound event-publisher port, with an optional HTTP POST to a configured inbox | Accepted |
| [0072](0072-json-source.md) | A JSON file is published as Linked Data through a declarative pointer-to-predicate mapping | Accepted |
| [0073](0073-postgres-source.md) | A PostgreSQL table is published as Linked Data through a declarative column-to-predicate mapping | Accepted |
| [0074](0074-head-rest-endpoints.md) | HEAD on the remaining endpoints carries the exact Content-Length of the GET | Accepted |
| [0075](0075-cache-refresh.md) | Background cache refresh ahead of expiry, with stale-if-error | Accepted |
| [0076](0076-trino-source.md) | A Trino table is published as Linked Data through a declarative column-to-predicate mapping | Accepted |
| [0077](0077-file-iri-reload.md) | IRI-valued columns and reload without restart for the file sources | Accepted |
| [0078](0078-ldes-tree-events.md) | The events stream is exposed as a Linked Data Event Stream with TREE hypermedia controls, additively | Accepted |
| [0079](0079-comunica-editor.md) | A per-tenant Comunica federated query editor, loaded from a pinned CDN URL | Accepted |
| [0080](0080-direct-file-and-jdbc-sources-in-spiegel.md) | File and JDBC sources are also read directly in SPieGeL, next to Ontop and RML | Accepted (amends [0009](0009-ontop-for-relational-sources.md)) |
| [0081](0081-interactive-maps.md) | An interactive map island next to the map viewer link, loaded from a pinned library URL | Accepted |
| [0082](0082-cross-source-search.md) | Cross-source search merges several configured data sources in one request | Accepted |
| [0083](0083-comunica-phase4.md) | The Comunica editor lists configured example queries and allows self-hosting the pinned build | Accepted |
| [0084](0084-cache-refresh-phase2.md) | Cache refresh phase 2: retry with backoff and jitter, and refresh-ahead for the derived dataset statistics | Accepted |
| [0085](0085-xml-source.md) | An XML file is published as Linked Data through a declarative XPath-to-predicate mapping | Accepted |
| [0086](0086-maps-geometries-crs.md) | All geometry types and coordinate reference systems on the map island | Accepted |
| [0087](0087-front-page-refresh.md) | Cache refresh phase 3: background refresh of the front-page blocks and the portal discovery | Accepted |
| [0088](0088-withdrawn-resources.md) | A withdrawn or ended resource keeps its description, with a status banner and a successor link | Accepted (amends [0038](0038-moves-and-removals-are-data-on-the-resource-answered-with-301-and-410.md)) |
| [0089](0089-hash-uri-fragments.md) | Hash URIs phase 2 — a document with all its fragments, found by the start of their URI | Accepted |
| [0090](0090-async-event-publisher.md) | Asynchronous event delivery with bounded retry, phase 2 of the event publisher | Accepted |
| [0091](0091-postgres-connection-pooling.md) | PostgreSQL connections come from a small JDK-only pool with module-local defaults | Accepted |
| [0092](0092-trino-connection-pooling.md) | Trino connections are pooled in a small JDK-only pool with module-local documented defaults | Accepted |
| [0093](0093-csv-large-file-reader.md) | A CSV file beyond the in-memory threshold is streamed instead of held in memory | Accepted |
| [0094](0094-json-large-file-reader.md) | A JSON file beyond the in-memory threshold is streamed through a byte-offset index instead of held in memory | Accepted |
| [0095](0095-head-remaining-endpoints.md) | Verify the exact Content-Length of HEAD on the remaining endpoints | Accepted |
| [0096](0096-withdrawn-resources-phase3.md) | Withdrawn resources phase 3 — the status banner on every description view, a per-term banner in hash-URI documents, and the successor's document URL | Accepted |
| [0097](0097-cache-refresh-parallel.md) | Parallel and prioritised cache refresh, phase 4 of the background refresh | Accepted |
| [0098](0098-pool-connection-eviction.md) | Connections idle too long or past their maximum lifetime are evicted from both JDK-only pools | Accepted |
| [0099](0099-operator-config-and-pool-metrics.md) | The pool, file-reader and refresh settings become operator configuration, and both pools gain Micrometer metrics | Accepted |
| [0100](0100-multilingual-interface-texts.md) | The interface texts of the HTML pages follow the negotiated page language, from module-local resource bundles with the current words as the fallback | Accepted |
| [0101](0101-per-endpoint-data-source-routing.md) | One repository per configured data source, with per-endpoint routing | Accepted |
| [0102](0102-interface-texts-phase2.md) | The remaining fixed labels of the description templates are interface texts of the negotiated page language too, through the same bundles and the same fallback | Accepted |
| [0103](0103-file-reader-convergence.md) | The mirror file readers converge on one threshold-based reading mechanism, and large classpath: resources are streamed too | Accepted |
| [0104](0104-trino-id-casts.md) | A numeric Trino id column declares an explicit cast in the mapping | Accepted |
| [0105](0105-web-refresh-parallel.md) | Parallel and prioritised web-adapter refreshes, phase 5 of the background refresh | Accepted |
| [0106](0106-dutch-interface-texts.md) | The default language renders Dutch: the nl bundle of the interface texts ships, and the pages negotiated in nl show Dutch words on purpose | Accepted |
| [0107](0107-json-on-disk-subject-index.md) | The streaming strategy's subject index lives on disk, so memory no longer grows with the number of distinct subjects | Accepted |
| [0108](0108-xml-source-phase2.md) | IRI-valued XPath mappings, the document's xml:lang, and a streaming reader for large XML files | Accepted |
| [0109](0109-sparql-streaming-results.md) | SPARQL results stream to the client within the existing timeout and result bounds | Accepted |
| [0110](0110-trino-test-on-borrow.md) | The Trino pool gains an optional validation query on borrow (testOnBorrow), off by default | Accepted |
| [0111](0111-ldes-tree-stream-metadata.md) | The event stream declares its TREE collection metadata and member shape, additively | Accepted |
| [0112](0112-remaining-template-texts.md) | The remaining template families render their interface texts in the negotiated language | Accepted |
| [0113](0113-cross-endpoint-successor-mapping.md) | Cross-endpoint successor mapping, with document endpoints only | Accepted |
| [0114](0114-shared-file-reader-module.md) | Shared file-reader module for the CSV and JSON sources | Accepted |
| [0115](0115-collection-filter-and-sort-design.md) | Collection filter and sort design, configured per query-collection endpoint | Accepted (amends [0069](0069-query-collection.md)) |
| [0116](0116-ontop-r2rml-per-request-design.md) | Ontop/R2RML per request through the existing SPARQL source port | Accepted |
| [0117](0117-accessibility-checks-and-language-fixes.md) | Accessibility checks and language fixes, starting with structural MockMvc assertions | Accepted |
| [0118](0118-admin-endpoints-not-public.md) | Diagnostic and administration endpoints bind to loopback on a separate management port | Accepted |
| [0119](0119-coordinate-pair-geometry-design.md) | Coordinate-pair geometry literals, with an explicit CRS and no guessing | Accepted |
| [0120](0120-licence-per-access-level-design.md) | Licence per access level, with the tenant licence as fallback | Accepted |
| [0121](0121-alternative-resource-uri-resolvers-design.md) | Alternative resource-URI resolvers, phased from an allowlisted uri parameter | Accepted |
| [0122](0122-cross-domain-resource-labels-design.md) | Cross-domain resource labels, starting with configured label extracts | Accepted |
| [0123](0123-performance-baseline-plan.md) | A phased performance-baseline measurement plan, with results explicitly unmeasured | Accepted |
| [0124](0124-sparql-editor-island-design.md) | A self-built SPARQL editor island on a pinned, self-hosted library | Accepted |
| [0125](0125-trino-temporal-uuid-casts.md) | Temporal and uuid Trino id columns declare explicit casts and use validated string binding | Accepted |
| [0126](0126-collection-filter-form-design.md) | The query collection page offers an HTML filter/sort form; list-parameter refusals answer a friendly HTML error page to browsers and the unchanged problem+json to machines | Accepted |
| [0127](0127-verified-emission-order-for-query-collections.md) | List-page emission order (query collections and document lists) is captured and rendered only for a verified, opted-in SPARQL data source | Accepted |
