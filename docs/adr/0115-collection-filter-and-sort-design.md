# 0115. Filtering and sorting on a query collection are configured per endpoint, bound as query variables, and invalid parameters answer 400

- **Status:** Accepted (implemented in feature 087, branch `feature/087-collection-filter-sort-implementation`; amends [ADR 0069](0069-query-collection.md))
- **Date:** 2026-12-23

## Context

[Open question 45](../analysis/06-open-questions.md#architecture-and-operations) asked what a collection endpoint offers (FR-EP-06). [ADR 0069](0069-query-collection.md) answered that a configured query selects the members and that the listing reuses the paged lists and Hydra links of [ADR 0015](0015-paged-lists-as-resources.md) (feature 042), and decided **no client-side filtering or sorting**: the configured query alone decides what the collection contains. The product owner has now decided to prepare the remaining point — whether a client can filter and sort.

Today a query collection answers `_page` only. A visitor who wants the emissions of one year, or the list by date rather than by IRI, must page through everything or go to `/sparql`. The document endpoint's paged lists already filter by keyword (`_search`, [ADR 0068](0068-list-search.md)), but that filter is shipped template logic over one property or predicate. A query collection's members come from the tenant's own query, so its filters and sort fields must be **configured per endpoint** and **bound into that query** — SPieGeL never rewrites queries ([ADR 0011](0011-query-policy.md)).

## Decision

- **Scope: query collections only.** A `collection` endpoint with a configured `query` (feature 042) may declare the filters and sort fields its clients may use; there are no shipped defaults — the tenant declares exactly the fields its query supports. Subject-bound collections (feature 022, [ADR 0049](0049-a-collection-endpoint-serves-skos-collections-with-their-members.md)) keep working unchanged — their large member lists already have a filtering path through the document endpoint's paged lists with `_search` (ADR 0015, ADR 0068) — and `_property`/`_inverse` still do not apply to a query collection.
- **Configuration.** The endpoint takes one optional group **`filter-sort`**, appended at the END of `EndpointProperties` and `EndpointConfiguration` per the insertion-position rule: `filters` (name → `variable` + `datatype`: `string` (default), `integer`, `date`, `iri`), `sorts` (name → `variable` + `direction`: `asc` (default), `desc`), and a `default-sort` naming a configured sort — **required when `sorts` is configured**, so that an effective sort always exists for the `?sort` placeholder. The validator accepts the group only on a query collection, requires every `variable` to be a valid SPARQL variable name, and requires `default-sort` to name a configured sort.
- **Parameters.** Reserved query parameters in the style of ADR 0015, decision 3: `_filter.<name>=<value>` per configured filter, `_sort=<name>` (the configured direction) or `_sort=-<name>` (reversed), and `_search=<keyword>` passed through as on the document lists. `_page` is unchanged.
- **Mapping to query variables.** A filter value travels in the `SpResource` variables under its configured `variable` name, with its datatype, and `SparqlEndpointRepository` binds it as the matching RDF term: a plain literal (`string`, like `search` in ADR 0068), a typed literal (`integer`, `date`) or an IRI (`iri`; prefixed names are expanded with the tenant's prefix map, as `_property` values are). The sort travels as the reserved variable `sort`: the tenant's query writes `ORDER BY ?sort`, and the repository substitutes that token **textually** before parsing — the same mechanism as the bare-integer paging window — with the clause built from the validated configuration (`?date`, `DESC(?date)`). `_search` travels as the existing `search` variable, bound as a plain literal; the tenant's query opts in by referencing `?search`. Client input never reaches query text: filter values are substituted as escaped terms through the existing parameterized substitution, and the sort clause is assembled only from configuration and a closed direction keyword.
- **Interaction with paging and the list search.** Filters, sort and keyword stand **inside the member-selection subquery, before the paging window**, so the page and the has-more marker page over the same filtered, sorted set — the invariant ADR 0068 guarantees for the shipped templates; on a query collection the tenant's query upholds it, the same documented-contract stance ADR 0069 takes for paging. All parameters are part of the list's **canonical query string** (filters sorted by name, then `_search`, then `_sort`, then `_page`), so the `hydra:first`/`hydra:previous`/`hydra:next` links, the format alternates and the `Link` headers keep them; the cache-key profile string becomes `list:` plus that canonical query string, so every combination gets its own cache entry and entity tag (ADR 0020). The member order the query emits is preserved into the rendered page and the HTML list, so the sort is visible; which members fall on which page follows the query's `ORDER BY` window regardless. FR-SRCH-01's domain search (feature 035) is untouched: `_search` on a query collection is list-scoped label filtering in plain SPARQL, not the full-text port.
- **Invalid parameters answer 400.** An unknown filter or sort name, a value that does not match its datatype's lexical form, a repeated `_filter.<name>`, or a filter/sort parameter on an endpoint that does not configure them: `InvalidRequestException`, answered as the **400 problem** of type `invalid-request` (FR-4), before any query runs — the same answer as a bad `_page` today. A blank filter value means the filter is absent, like a blank `_search`.
- **Records.** Append-only per the insertion-position rule: `EndpointProperties` and `EndpointConfiguration` gain `filterSort` at the END; `ListRequest` gains `sort` and `filters` at the END (after `search`); new group records `FilterSortProperties`/`FilterSortConfiguration` with `FilterProperties`/`SortProperties` and their web-adapter counterparts. `SpResource`, the tenant records, `QueryCatalog` and the use case stay unchanged — the values travel in the existing `variables` map.

## Alternatives considered

- **Keep ADR 0069's "no filtering or sorting".** The status quo; set aside by the product owner's decision to prepare this point of open question 45.
- **Filter and sort subject-bound collections too.** Rejected: their member lists already have a filtering path (the document endpoint's paged lists with `skos:member` declared large, plus `_search`); a second mechanism on the collection URL would diverge from it.
- **SPieGeL wraps the configured query** with its own filter/sort/paging clauses. Rejected: query rewriting, which ADR 0011 rules out, and it would break feature 042's contract that the configured query runs as-is with the paging variables.
- **Bind every filter value as a plain literal** and let the query cast (`xsd:integer(?year)`, `IRI(?substance)`). Rejected as the primary mechanism: it pushes type correctness into every tenant query and makes IRI filters unnatural, because a triple pattern needs an IRI binding.
- **A sort key computed inside the query** from a bound selector literal (`BIND(IF(?sort = "date", …))`). Rejected: ordering across fields of different datatypes is type-unsafe and pushes real complexity into tenant queries.
- **One query variant per sort field** (the ADR 0068 pattern of shipped variants). Rejected: query explosion in the configuration; the `?sort` placeholder keeps one query.
- **Ignore invalid filter/sort parameters**, like unknown `_`-parameters today. Rejected: a silently dropped filter misleads the client about what the list contains; the reserved `_filter.`/`_sort` namespace is strict and answers 400.
- **A search backend for filtering** (Elasticsearch/Solr). Out of scope: no such data source is routed (open question 3), and FR-SRCH-01's port stays feature 035's domain search.

## Consequences

- Open question 45 is fully answered: a client can filter and sort a query collection, per endpoint configuration, by configuration alone — no code change per domain (FR-EP-01, FR-RA-02).
- The query-collection contract grows: the query may reference the configured filter variables, `?search` and the `ORDER BY ?sort` placeholder, and must apply them before the paging window in both the page and the has-more subqueries. SPieGeL documents this contract and does not verify it — the same stance as ADR 0069 for paging; a query that ignores a variable simply does not filter or sort.
- Security rests on construction, not on escaping discipline: filter values reach the store only as escaped terms through the existing parameterized substitution, and the sort clause is assembled from validated configuration, never from raw client input.
- Every filter/sort/search combination is its own cache entry and entity tag; a popular combination is cached, a long tail of unique combinations is not — the same trade-off ADR 0068 accepted for `_search`.
- `HydraListPage.render` preserves the query's member order instead of re-sorting by IRI; the shipped list templates emit IRI order, so their answers do not change, but the change must be pinned by tests. RDF consumers must not rely on triple order: the sorted view is the paged sequence and the HTML/JSON-LD member order, not the graph's triple order.

## Open points for the product owner

1. **An HTML filter/sort form** on the collection page (an input per configured filter, a sort selector)? Proposed: a later phase; this design serves the parameters on every format, and the HTML page already renders the filtered, sorted members.
2. **Multi-field sort** (`_sort=date,-label`) and **multi-value filters** (`_filter.year=2024&_filter.year=2025`)? Proposed: one field, one value now.
3. **Further datatypes** (`dateTime`, `decimal`, `boolean`) and **match types** beyond equality (`contains`, ranges)? Proposed: the closed set `string`/`integer`/`date`/`iri` now; a range is two filters the query compares; `contains` is what `_search` does.
4. **Gating `_search` on query collections**: passed through whenever present (proposed), or only when the endpoint explicitly declares it, so queries that ignore `?search` do not fill the cache with keyword variants?
5. **Validator cross-checks** of the declared variables against the query text (for example that the query actually uses `?sort`)? Proposed: no — the contract is documented, as ADR 0069 documents the paging contract.

## Implementation note (feature 087)

Feature 087 implemented this design on branch `feature/087-collection-filter-sort-implementation`
(base `integration/089-095` @ `a995f7b`), with the open points 1–3 and 5 held as non-goals and
point 4 resolved as the spec chose (`_search` passes through whenever present, opt-in by the
query). What landed, per decision:

- **Configuration.** The optional `filter-sort` group is appended at the END of
  `EndpointProperties` and `EndpointConfiguration` per the insertion-position rule, as new records
  `FilterSortProperties`/`FilterProperties`/`SortProperties` (bootstrap) and
  `FilterSortConfiguration`/`FilterConfiguration`/`SortConfiguration` (web adapter), mapped through
  `ApplicationConfig.toEndpointConfiguration`. `datatype` defaults to `string` and `direction` to
  `asc` in the records' compact constructors. Every canonical-constructor call site repo-wide gained
  the trailing argument (29 sites: 19 `EndpointProperties`, 7 `EndpointConfiguration`, 3
  `ListRequest`; the 5- and 7-argument `EndpointConfiguration` convenience constructors are
  unchanged, so their call sites compile as before).
- **Validator.** `ConfigurationValidator.validateFilterSort` refuses the group on any endpoint that
  is not a `collection` with a non-blank `query` (AC-5.1); enforces the name pattern
  `[A-Za-z][A-Za-z0-9_-]*`, non-colliding filter/sort names, a conservative variable-name pattern
  `[A-Za-z_][A-Za-z0-9_]*` (deliberately free of `:`, so the datatype-prefixed variable keys cannot
  collide with an existing key), the closed `datatype`/`direction` sets, and `default-sort`
  required when `sorts` is configured and naming a configured sort (AC-5.2).
- **Parameters.** `ListRequest` gains `sort` and `filters` at the END (after `search`), and the new
  factory `ofQueryCollection(request, endpoint)` parses `_page`, `_search`, `_filter.<name>` and
  `_sort` against the endpoint's configuration. Unknown names, a repeated `_filter.<name>`, a
  lexical mismatch (`integer` as a long, `date` as an ISO local date, `iri` as a prefixed name or
  absolute IRI) and any `_filter.*`/`_sort` on an endpoint without the group throw
  `InvalidRequestException` before any query runs; a blank value means absent. The reserved
  namespace is strict on a subject-bound collection too (AC-4.3), via
  `CollectionEndpointHandler.rejectFilterSortParameters`.
- **Mapping to query variables.** `CollectionEndpointHandler.queryResource` puts each filter value
  into the variables under its configured variable name with a datatype prefix (`integer:year` →
  `2024`); an `iri` value is first expanded with the tenant's prefix map like a `_property` value
  (unknown prefix → 400). `SparqlEndpointRepository.bindingsOf` binds a datatype-prefixed key as
  the bare name with the matching term (plain literal, `xsd:integer`/`xsd:date` typed literal, or
  IRI resource); keys without a prefix keep today's binding. The sort travels as the reserved
  `sort` variable holding the clause text, which `executeConstructQuery` substitutes textually into
  `ORDER BY ?sort` — after the parameterized substitution (so a filter variable sharing the sort
  variable's name cannot reach inside the introduced clause) and never as a term, with a word
  boundary so a longer variable such as `?sortOrder` is untouched. `_search` travels as the
  existing `search` variable whenever present.
- **Canonical query string and cache.** `ListRequest.query(int)` renders `_filter.*` (names sorted,
  values percent-encoded), then `_search`, then `_sort`, then `_page` (omitted on page 1). The
  cache-key profile string is `list:` plus that canonical query string, so every combination gets
  its own cache entry and entity tag, and a bare request and an explicit `_page=1` share one
  (AC-3.3/3.4). The Hydra links, format alternates, `Content-Location` and `Link` headers carry it.
- **Sort-clause rendering (deliberate reading).** The clause is built from the configured direction
  and the closed reversal keyword: configured `asc` renders as the bare variable (`?date`),
  configured `desc` as `DESC(?date)`, and a leading `-` reverses it (`ASC(?date)` for a reversed
  `desc`, `DESC(?date)` for a reversed `asc`). This is the unique reading consistent with the
  decision's example (`?date`, `DESC(?date)`) and with AC-2.1/`AC-2.2`.

Two points are reported here as open cells rather than silently resolved:

- **AC-2.4 emission order is not implemented.** The design asks `HydraListPage.render` to preserve
  the query's member emission order instead of re-sorting by IRI, on the assumption that the
  shipped templates emit IRI order so their answers would not change. That assumption does not hold
  in this stack: the page graph reaches the handler through the description cache's Commons RDF
  `Graph`, whose `SimpleRDF` implementation is `HashSet`-backed, and Jena's default model does not
  iterate in insertion order either (verified empirically on the pinned Jena 6.2.0 /
  commons-rdf 0.5.0: insertion `[c,a,b]` iterates as `[b,a,c]`). The emission order is therefore
  not available at render time, and removing the IRI sort would replace the deterministic IRI order
  with hash order — changing the shipped templates' answers after all, and changing the document
  endpoint's paged lists, which the feature's goals hold unchanged. `render` and the HTML
  `collectionView` therefore keep their IRI/URI sort (status quo); the sorted view of a query
  collection is the paged sequence — which members fall on which page follows the query's `ORDER
  BY` window. Restoring true emission-order rendering needs an order-preserving graph through the
  repository, cache and mapper chain, outside this feature's ownership; it is a candidate for a
  follow-up feature. `HydraListPageTest` pins the status-quo behavior.
- **Filter/search optionality is the tenant query's contract.** A `FILTER` referencing a filter
  variable rejects every row while the variable is unbound, and `!BOUND(?variable)` does not
  survive the parameterized substitution (the bound variable is replaced by its literal, and
  `BOUND` requires a variable — verified empirically). The tenant writes the optionality into the
  query's shape; this is the same documented-contract stance ADR 0069 takes for paging. That the
  handler omits the variable for a blank or absent filter is pinned by
  `QueryCollectionFilterSortIntegrationTest`.

Verified with `mvn -o -s /tmp/maven-settings-central.xml -Dmaven.legacyLocalRepo=true -pl
spiegel-bootstrap,spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-sparqlendpoint -am test`
on Java 21: REST adapter 562, sparqlendpoint adapter 56, bootstrap 267 (1 skipped), Model 3 and
Application 28 — all green, 0 failures/errors.
