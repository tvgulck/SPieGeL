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
- **Interaction with paging and the list search.** Filters, sort and keyword stand **inside the member-selection subquery, before the paging window**, so the page and the has-more marker page over the same filtered, sorted set — the invariant ADR 0068 guarantees for the shipped templates; on a query collection the tenant's query upholds it, the same documented-contract stance ADR 0069 takes for paging. All parameters are part of the list's **canonical query string** (filters sorted by name, then `_search`, then `_sort`, then `_page`), so the `hydra:first`/`hydra:previous`/`hydra:next` links, the format alternates and the `Link` headers keep them; the cache-key profile string becomes `list:` plus that canonical query string, so every combination gets its own cache entry and entity tag (ADR 0020). The member order the query emits is preserved into the rendered page and the HTML list, so the sort is visible; which members fall on which page follows the query's `ORDER BY` window regardless. **(Amended by the feature 087 implementation:** emission-order rendering proved not implementable within the feature's ownership — the page graph reaches the handler through the description cache's `HashSet`-backed Commons RDF `Graph`, and Jena's default model does not iterate in insertion order either, so the emission order is not available at render time. `HydraListPage.render` and the HTML `collectionView` therefore keep their deterministic IRI/URI sort; the sort is visible in the paged sequence — which members fall on which page follows the query's `ORDER BY` window. See the implementation note and spec 087 AC-2.4.**) **(Superseded for verified, opted-in sources by feature 099 / ADR 0127; the default fallback remains.**) FR-SRCH-01's domain search (feature 035) is untouched: `_search` on a query collection is list-scoped label filtering in plain SPARQL, not the full-text port.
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
- `HydraListPage.render` preserves the query's member order instead of re-sorting by IRI; the shipped list templates emit IRI order, so their answers do not change, but the change must be pinned by tests. RDF consumers must not rely on triple order: the sorted view is the paged sequence and the HTML/JSON-LD member order, not the graph's triple order. **(Amended by the feature 087 implementation:** this consequence is deviated from — `render` keeps its deterministic IRI sort, because the emission order does not survive the `HashSet`-backed cache graph or Jena's default model (verified empirically) and removing the sort would change the shipped templates' answers and the document lists. The sorted view is the paged sequence; `HydraListPageTest` pins the status-quo behavior. Restoring emission-order rendering is a candidate follow-up requiring an order-preserving graph through the repository/cache/mapper chain.**) **(Superseded for verified, opted-in sources by feature 099 / ADR 0127, which uses an explicit carrier rather than changing every graph; the default fallback remains.**)

## Open points for the product owner

1. **An HTML filter/sort form** on the collection page — **resolved by ADR 0126** (feature 098): a plain-GET, no-JavaScript form with explicit labels, current-value prefilling, page-1 reset and the canonical parameters as field names.
2. **Multi-field sort** (`_sort=date,-label`) and **multi-value filters** (`_filter.year=2024&_filter.year=2025`)? Proposed: one field, one value now.
3. **Further datatypes** (`dateTime`, `decimal`, `boolean`) and **match types** beyond equality (`contains`, ranges)? Proposed: the closed set `string`/`integer`/`date`/`iri` now; a range is two filters the query compares; `contains` is what `_search` does.
4. **Gating `_search` on query collections** — **resolved by ADR 0126** (feature 098), reversing the spec 087 resolution: `_search` is parsed only when the endpoint's `filter-sort` group sets `search-enabled: true` (default `false`); a present, non-blank keyword otherwise answers 400. The feature 087 pins `theSearchKeywordPassesThroughWheneverPresent` and `theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort` were rewritten to the gated semantics.
5. **Validator cross-checks** of the declared variables against the query text (for example that the query actually uses `?sort`)? Proposed: no — the contract is documented, as ADR 0069 documents the paging contract.
6. **Emission-order rendering (AC-2.4)** — **resolved for verified, opted-in sources by ADR 0127** (feature 099): explicit carrier, query-collection-only rendering and existing fallback elsewhere. *(Amended 2026-12-25 (emission B1): rendering is no longer query-collection-only — document lists joined the capture gate and gained the consumer seam; see the emission B1 amendment below and the per-path baseline/suffix matrix in [ADR 0127](0127-verified-emission-order-for-query-collections.md).)* Unverified sources remain at the feature 087 behaviour by default; this is a deliberate scope amendment, not a claim that every backend preserves `CONSTRUCT` order.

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
  `ORDER BY ?sort` in the same before-parsing step as the paging window (so no client term is in
  the text yet and the substitution can never rewrite a client string literal) and never as a term,
  with a word boundary so a longer variable such as `?sortOrder` is untouched. `_search` travels as
  the existing `search` variable whenever present.
- **Security hardening (feature 087 independent review).** The validator reserves the
  query-collection contract's variable names — `sort` (security-critical: the repository substitutes
  that placeholder textually and excludes it from the parameterized substitution, so a filter value
  bound under that name would reach the query text unescaped), `resource`, `collection`, `page`,
  `pageSize`, `search`, `document`, `describes` and the paging-window variables — as filter/sort
  variable names, and refuses a filter variable and a sort variable that share a name (the same
  SPARQL variable, which would let the parameterized substitution re-substitute the introduced
  clause's variable). As defense in depth, `substituteSortVariable` only splices a value matching
  the clause shape (`?var` or `ASC(?var)`/`DESC(?var)`). Both issues were reproduced with focused
  regression tests before fixing (a raw value spliced into `FILTER(?o = x" . ?s ?p ?o . #)`, and a
  client literal `"what ?sort is this"` rewritten to `"what DESC(?date) is this"`) and are pinned by
  them. The guard's exact reach is documented honestly under LOW-1 below: it is a shape regex, not
  a comparison against the configured clauses, and a shape-failing value leaves the `?sort`
  placeholder in the text as an unbound variable rather than removing it.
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

Assessments requested by the feature 087 independent review, documented as deliberate readings
rather than hidden:

- **AC-4.3 non-collection behavior.** The reserved-namespace 400 is enforced on collection
  endpoints — query collections (via `ListRequest.ofQueryCollection`) and subject-bound collections
  (via `CollectionEndpointHandler.rejectFilterSortParameters`), the latter explicitly named by
  AC-4.3. Non-collection endpoints (document, static, etc.) retain their existing behavior of
  ignoring `_filter.*`/`_sort`: the spec's Goals hold the document endpoint's paged lists unchanged,
  and `DocumentEndpointHandler` is outside this feature's ownership. This is a deliberate reading of
  AC-4.3's "an endpoint without filter-sort" as scoped to the collection endpoints the feature
  touches; extending the strict 400 to document endpoints is a candidate follow-up. **(Amended
  2026-12-25:** that follow-up is implemented — `DocumentEndpointHandler.doDescribe` now refuses
  `_sort` and `_filter.*` with the same `InvalidListParameterException` (`Reason.NOT_CONFIGURED`)
  before `ListRequest.of` runs, so document endpoints answer the 400 `invalid-request` problem
  (HTML clients get the friendly error page) instead of silently ignoring the parameters. Static
  and other non-collection endpoints are untouched. Pinned by
  `DocumentFilterSortRejectionIntegrationTest` (4 tests: `_sort`, `_filter.*`, the HTML error page
  and the unchanged plain request). The Goals tension is resolved in favour of the strict
  namespace: a silently dropped filter misleads the client more than a new 400 on a parameter no
  document client was using.**)
- **`_search` pass-through versus AC-5.3.** `_search` passes through on every query collection
  whenever present (the spec's chosen resolution of open point 4), so a query collection *without*
  `filter-sort` now also binds `?search` where feature 042 ignored it — a deliberate deviation from
  a strict reading of AC-5.3 ("behaves exactly as feature 042 left it"). It is harmless for existing
  feature-042 configurations (their queries never reference `?search`, which was never bound) and
  only adds capability for queries that opt in; the cache key includes `_search`, so keyword variants
  get their own entries (the ADR 0068 trade-off). Gating the pass-through on `filter-sort` presence
  would satisfy AC-5.3 literally and is a candidate refinement.
- **`default-sort` without `sorts`.** Fixed in the validator: a `default-sort` that names no
  configured sort is now refused even when `sorts` is empty (previously it was silently ignored) —
  AC-5.2 requires it to name a configured sort. Pinned by
  `ConfigurationValidatorTest.aDefaultSortWithoutSortsIsRefused`.

Second independent review (four LOW findings, all closed before central integration):

- **LOW-2 — path-template variable names (fixed at start-up).** A path-template variable of a
  document or collection endpoint lands in the request's variable map under its own name, with the
  client-controlled path segment as its value, and those variables are bound into the endpoint's
  queries. The review demonstrated two ORDER BY routes: a path variable named `sort` reaches the
  repository's textual sort-clause substitution (the route this feature introduced; before, the key
  was bound as an IRI term through the parameterized substitution), and a path variable sharing a
  sort variable's name lets the parameterized substitution re-substitute the spliced clause's
  variable with the client-controlled segment. `ConfigurationValidator.validatePathVariables` now
  refuses, on document and collection endpoints (the only kinds that bind path variables into
  queries — verified: only their handlers build the `SpResource` whose variables reach the
  repository), any path-template variable name that reuses a reserved contract name or shares one
  with the endpoint's own filter/sort variables. Compatibility was checked before choosing the
  rule: no configuration in this repository — the shipped `application.yml` and
  `application-dev.yml` and every test configuration, including the feature 088 ontop tests — uses
  a colliding name (path variables in use: `concept`, `id`, `file`, `path`, `base`, `uri`, `extra`,
  `x`, `y`, `z`, `a`), so the rule refuses no currently valid configuration;
  `ConfigurationValidatorTest.nonCollidingPathVariablesKeepPassing` pins that. `property` and
  `inverse` were deliberately left out of the reserved set in this round, on a justification the
  follow-up review proved half inaccurate (corrected in the follow-up section below): on a query
  collection they indeed cannot collide (filter keys always carry a datatype prefix and the list
  queries are not consulted), but on a document endpoint a collision is not a pre-existing
  overwrite of one client-controlled value by another through the parameterized substitution — it
  hijacks the list query template selection and bypasses the tenant's policy checks. Both
  demonstrated
  routes are pinned red-first by `aPathVariableNamedSortIsRefused`,
  `aPathVariableWithAReservedContractNameIsRefused`, `aPathVariableSharingASortVariableIsRefused`
  and `aPathVariableSharingAFilterVariableIsRefused` (all five new refusal tests failed on the
  pre-fix validator with an empty violation list).
- **LOW-3 — two filters sharing one variable name (fixed at start-up).** Two filters declaring the
  same `variable` bind the same SPARQL variable; `QuerySolutionMap.add` replaces, so one value
  would silently overwrite the other and a client that asked for two filters would get one. The
  validator now refuses the sharing, mirroring the filter/sort check — pinned red-first by
  `ConfigurationValidatorTest.twoFiltersSharingAVariableNameAreRefused`.
- **LOW-1 — clause-shape guard (wording corrected; guard kept as a shape regex).** The guard's
  javadoc, this ADR and the spec overclaimed in both directions: a variable-shaped raw value
  (`?x`, `ASC(?x)`, `DESC(?x)`) does match the shape regex and is spliced, and a shape-failing
  value is not spliced but leaves the `?sort` placeholder in the query text as an unbound variable
  (the query still parses and runs unsorted) — it is not "left out of the query text entirely".
  Strengthening the guard to a comparison against the clauses the validated configuration can
  produce was assessed and declined: the repository sees only the binding value, so the allowed set
  would have to be threaded through the `SpResource`/port signatures across module boundaries — a
  scope expansion not justified now that LOW-2 closes every client-controlled route to the `sort`
  key at start-up validation. The guard stays a shape regex whose job is keeping arbitrary syntax
  out of the query text, as defense in depth for a configuration mapped without the validator. The
  actual behaviour is pinned honestly by
  `SparqlEndpointRepositoryTest.aShapeFailingSortValueLeavesThePlaceholderUnboundAndTheQueryParses`
  and `aVariableShapedValueInTheSortBindingIsSpliced`.
- **LOW-4 — documentation accuracy (corrected).** The spec's AC-status paragraph claimed
  AC-5.1–AC-5.3 "are met" while its own readings section documented the `_search` deviation; it now
  states AC-5.1 and AC-5.2 met and AC-5.3 met with the two documented deviations, and discloses the
  `_filter.*`/`_sort` 400 on feature-042 query collections without `filter-sort` (mandated by
  AC-4.3 — the two criteria conflict under a strict reading) as the behaviour change it is. The
  red-first claim is corrected to 7 of the 8 new tests of the first review round: the eighth,
  `aClauseShapedValueInTheSortBindingIsStillSubstituted`, is a feature-preservation test that
  passes before and after by design. The `_search` pass-through on a query collection without
  `filter-sort` was already pinned by `theSearchKeywordPassesThroughWheneverPresent` (its
  PLAIN_PATH half, since the first implementation commit); the misleading "behaves exactly as
  feature 042 left it" comment on `theQueryCollectionWithoutFilterSortKeepsWorkingUnchanged` is
  corrected, and `theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort` newly pins
  the deviation's cache consequence (keyword variants get their own cache entries).

Verified with `mvn -o -s /tmp/maven-settings-central.xml -Dmaven.legacyLocalRepo=true -pl
spiegel-bootstrap,spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-sparqlendpoint -am test`
on Java 21 — this `-am` reactor covers every module of the project: REST adapter 563, sparqlendpoint
adapter 61, bootstrap 278 (1 skipped), Model 3, Application 28, filereader 39, JSON 101, XML 50,
CSV 46, PostgreSQL 44 (1 skipped), Trino 65 (2 skipped) — 1278 tests in total, all green,
0 failures/errors. The first review round added 5 validator tests (98 in
`ConfigurationValidatorTest`) and 3 repository tests (15 in `SparqlEndpointRepositoryTest`); **7 of
those 8 fail on the vulnerable pre-fix code** — the eighth,
`aClauseShapedValueInTheSortBindingIsStillSubstituted`, is a feature-preservation test that passes
before and after by design (an earlier wording of this note and of the fix commit claimed all
reproduction tests failed; corrected here per the second review). The second review round added 6
validator tests (104 in `ConfigurationValidatorTest`, of which the 5 new refusal tests failed
red-first on the pre-fix validator), 2 repository honesty pins (17 in
`SparqlEndpointRepositoryTest`) and 1 REST regression test (25 in
`QueryCollectionFilterSortIntegrationTest`; REST module 563 in total).

Follow-up after central integration (the residual LOW-5 of the second re-review, fixed):

- **LOW-5 — list-request contract names as path variables (fixed at start-up).** The second
  re-review verified the four round-2 findings closed but left one residual LOW finding and showed
  the LOW-2 bullet's `property`/`inverse` justification to be inaccurate for document endpoints.
  Probe-confirmed mechanism (real `DocumentEndpointHandler` and real `ListQueries`): the validator
  accepted a document endpoint whose path template names a variable `property` or `inverse`; the
  handler seeds the path variables into the request's variable map first and overwrites the
  `property`/`inverse` keys only when the `_property`/`_inverse` request parameter is present and
  non-empty, so on a bare `_inverse` request the client-controlled path segment survives under the
  contract name; `ListQueries.queriesFor` then selects the property-list templates (`property`
  takes precedence) or the inverse-list templates instead of the incoming-predicates overview, and
  the large-properties/inverse-properties policy checks — which inspect only the request
  parameters — never see the segment (the probe's segment, declared in neither policy list, was
  answered 200 instead of the 404 problem). The old justification described neither the
  template-selection hijack nor the policy-check bypass; its query-collection half was accurate.
  `ConfigurationValidator.validatePathVariables` now also refuses, on document and collection
  endpoints, a path variable named `property` or `inverse`, through a separate
  `LIST_REQUEST_VARIABLES` set deliberately not merged into `RESERVED_VARIABLES`: filter and sort
  variables named `property`/`inverse` collide with nothing (datatype-prefixed filter keys; a query
  collection's own query wins over the shipped list templates) and stay valid. Compatibility was
  re-scanned before choosing the rule: no configuration in this repository uses either name as a
  path variable (shipped `application.yml`/`application-dev.yml`: `concept`, `id`, `file`, `path`;
  test configurations: `concept`, `id`, `file`, `path`, `page`, `sort`, `date`, `year`, `a`, `z` —
  the last six only in the intentional-violation tests, `a` and `z` in
  `ConfigurationValidatorTest.overlappingEndpointsWithEqualPrecedenceAreRefused`), so the rule
  refuses no currently valid configuration. Pinned
  red-first by `ConfigurationValidatorTest.aPathVariableNamedPropertyIsRefused`,
  `aPathVariableNamedInverseIsRefused`, `aPathVariableNamedPropertyOnACollectionIsRefused`,
  `aPathVariableNamedInverseOnACollectionIsRefused` and
  `aCollidingListRequestPathVariableFailsTheBoot` — all five failed on the pre-fix validator (the
  four refusal tests with an empty violation list, the boot-gate test with no throwable) — and by
  the compatibility pins
  `aDocumentEndpointWithPolicyListsAndNonCollidingPathVariablesKeepPassing`,
  `filterAndSortVariablesNamedPropertyOrInverseKeepPassing` and
  `aListRequestNameOnAnEndpointThatBindsNoQueryVariablesKeepPassing`, green before and after by
  design. Verified with `mvn -o -s /tmp/maven-settings-central.xml -Dmaven.legacyLocalRepo=true
  test` on Java 21 — the full reactor at the follow-up base ec22930 ran 1336 tests, all green,
  0 failures/errors, 16 skipped; with this fix 1344 tests, all green, 0 failures/errors, 16
  skipped (`ConfigurationValidatorTest` 104 → 112, bootstrap module 296 → 304; the totals differ
  from the 1278 of the round-2 note because central integration brought in further work, among it
  the feature 088 ontop tests). The other deliberate 087 deviations are unchanged.

**Follow-up A5 (security re-review residual) — an unbindable request value now answers 400, not
500.** The re-review (§7) recorded that a client value which cannot be bound into the query
template — Jena's injection guard refusing the term, for example a `>` in a client path segment
bound as an IRI — raised an untranslated `org.apache.jena.sparql.ARQException` inside
`substituteBindings` and surfaced as a 500 rather than a client 400. Fixed on branch
`fix/arq-exception-to-400` (central integration `integration/arq-exception-400`, `38fb124` and `b592c90`): `SparqlEndpointRepository.executeConstructQuery` now translates the
`ARQException` raised by the parameterized binding step into `InvalidQueryBindingException` (new,
`spiegel-model`), and `ContentNegotiationProblemHandler` answers it with the existing `400`
problem type `invalid-request` (FR-4, ADR 0016). Only the binding step is wrapped, so a malformed
server-side query template still fails at parsing as a `QueryParseException` (500) and a failure of
the endpoint itself is still translated to `SourceException`/`SourceTimeoutException` (502/504) —
no unrelated server failure is swallowed; Jena's guard still refuses the term and the query is
never parsed or run. Red-first: `SparqlEndpointRepositoryTest.aPathValueWithAnIriBreakoutCharacterIsReportedAsAnInvalidQueryBinding`
failed on the pre-fix repository with the raw `ARQException`, and
`InvalidQueryBindingIntegrationTest.aPathSegmentWithAnIriBreakoutCharacterAnswers400InvalidRequest`
failed with a 500 before the advice mapping existed; preservation is pinned by
`aMalformedServerTemplateIsNotTranslatedIntoAClientError` (repository) and
`aRawArqExceptionReachingTheWebLayerStillAnswers500`, `aServerTemplateParseFailureStillAnswers500`
and `aSourceFailureStillAnswers502` (web). This follow-up adds 2 repository tests
(`SparqlEndpointRepositoryTest` 17→19, sparqlendpoint adapter 61→63) and a 4-test
`InvalidQueryBindingIntegrationTest` (REST adapter 597→601 at central integration `b592c90`); the full
Java 21 reactor is green (0 failures/errors). **Residual risk, reported not fixed:** direct handler probes with the
shipped document/collection templates, which embed every path variable in the resource URI, can
fail earlier at `URI.create` in the endpoint handler (`IllegalArgumentException` → 500) before the
binding layer is reached. On the real embedded Tomcat 11 connector, a raw `>` is refused with 400
before the application; the default `StrictHttpFirewall` also refuses the percent-encoded form
`%3E`. The binding-layer mapping fixed here is therefore defence-in-depth for configurations and
requests that reach it, including a resource URI that stays clean, not a claim that every shipped
HTTP route returns this 400. Addressing the earlier direct-handler `URI.create` refusal means
editing the endpoint handler — a separate follow-up.

**Follow-up of A5 (the direct-handler `URI.create` residual above) — a client path value that breaks
the resource URI now answers 400, not 500.** The residual is closed where the `IllegalArgumentException`
occurred: `ResourceUriTemplates` gains `parseResourceUri` and `parseDocumentUri`, and the three
`URI.create` sites that mixed client-controlled values with trusted configuration —
`DocumentEndpointHandler.toSpResource` and `CollectionEndpointHandler.toSpResource` (the filled
resource URI) and `CollectionEndpointHandler.queryResource` (the document URI, the tenant's base plus
the raw request target) — now parse through them. The attribution is exact, not a blanket mapping:
when the filled URI does not parse while the trusted skeleton — the resource template with every path
variable replaced by a safe placeholder and `{base}` by the tenant's base, or the tenant's base alone
for the document URI — does parse, the client's path values are necessarily the cause (the fill is a
pure string substitution), and the request is refused with the existing `InvalidRequestException`,
answered by `ContentNegotiationProblemHandler` as the existing `400` problem type `invalid-request`
with a generic detail (the raw value stays out of the response) and the request identifier as
`instance`. When the skeleton itself does not parse — a misconfigured resource template or base — the
original `IllegalArgumentException` propagates and keeps the `500` `internal-error` mapping; unrelated
server failures keep theirs, and the binding layer is untouched, so Jena's injection guard and the A5
translation still apply to values that do not break the resource URI. Red-first: the four new
integration tests failed on the pre-fix handler with `Status expected:<400> but was:<500>` (the
surefire report shows `IllegalArgumentException: Illegal character in path` at `URI.create` →
`DocumentEndpointHandler.toSpResource:1070` → the catch-all advice), while the preservation pins — a
misconfigured template still 500, an unrelated failure still 500, a source failure still 502, and
thirteen legal sub-delimiter path segments still 200 — were green before and after. This follow-up
adds `ResourceUriTemplatesTest` (7 tests) and `ClientUriValidationIntegrationTest` (10 tests), REST
adapter 612→629 on this base; the full Java 21 reactor is green (0 failures/errors). **Reachability,
verified and not overclaimed:** the tests exercise the direct handler through MockMvc, which has no
connector; a raw-URI post-processor restores a request target the default `StrictHttpFirewall` allows
through. Direct probes on the pinned stack show the firewall (Spring Security 7.1.3) refuses every
percent-encoded form, `%3E` included, while it allows raw illegal characters — which the embedded
Tomcat 11.0.27 connector refuses with 400 before the application (raw-socket probe: raw `>` and raw
space answer 400, the app never reached; `%3E` passes the connector and is then stopped by the
firewall). The 400 mapped here is therefore defence-in-depth for requests that reach the handler —
MockMvc slices, direct handler probes, containers or front-ends that forward such values — not a claim
that a raw `>` reaches a shipped Tomcat application. **Remaining residuals:**

- a client value that does not land in the resource URI still flows to the binding layer, where the A5
  translation answers guard-refused terms 400 but a value the guard does not refuse (a space bound as
  an IRI) can still fail at query parsing as a 500;
- the document URI is not `URI.create`-parsed at `DocumentEndpointHandler.toSpResource` or at the
  subject-bound `CollectionEndpointHandler.toSpResource`; it flows to the binding layer and Jena at
  both sites;
- parseable values are returned unchanged. On stacks that deliver them, decoded `?` or `#`, `%`-escape
  splicing across a value/template boundary and literal template syntax such as `{base}` can still
  change URI structure or fill semantics; an exotic template can also make the `pad` calculation fail
  when the parsed raw path contains no `/`. These remain binding-layer and template-arithmetic
  concerns, so this follow-up is not complete client-value sanitisation;
- the document-URI trusted skeleton contains only the tenant's base and a minimal path, not the
  endpoint's static path prefix or servlet context path. An illegal character in that trusted static
  configuration can therefore be misattributed to the client (400 instead of 500); correcting the
  asymmetry requires the endpoint's static path context.

**Amended by feature 098 (ADR 0126).** A repeated `_sort` is now refused with 400 (previously the first value silently won); invalid list parameters answer an HTML-preferring client with a friendly, translated 400 error page via the new `InvalidListParameterException` subtype handled in the same `ContentNegotiationProblemHandler` advice — the machine answer is unchanged; the collection HTML response's CSP gains `form-action 'self'`.

**Amended by feature 099 (ADR 0127 / spec 099).** AC-2.4 emission-order rendering is now implemented for a verified SPARQL data source that explicitly sets `emission-order: true`. The repository captures named member IRIs once in `ListPageGraph.memberOrder`; the cache preserves that carrier; the query-collection handler intersects it with actual named page members and applies it only to HTML and framed JSON-LD. Unlisted members keep their existing suffix order, and absent/empty/over-ceiling carriers retain the previous fallback. The default remains `false`, there is no best-effort mode, and document lists, subject-bound collections, other RDF formats and embedded islands are unchanged. The original unconditional AC-2.4 wording is therefore amended rather than claimed for every source. QLever 0.7.0 evidence is limited to the tested version/dataset/query family; the auxiliary proxy transport remains unverified.

**Amended by emission B1 (2026-12-25, design analysis §2.1 / ADR 0127).** The feature 099 amendment above stated that document lists are unchanged and that the captured order is applied only to query-collection HTML and framed JSON-LD; emission B1 changes both for document lists. The capture gate in `SparqlEndpointRepository` now also admits `resourceType == "document"` on the `list` profile, and `DocumentEndpointHandler` applies the captured order through the same `CollectionEndpointHandler.memberOrderOf` intersection seam to the document-list HTML member list and the framed JSON-LD member array. The two HTML paths do not share one baseline: query-collection HTML keeps its existing deterministic URI-sort baseline with a stable captured prefix, while document-list HTML keeps its pre-existing `HtmlView`/Jena iteration baseline with no new baseline sort (stable captured prefix), so absent/empty-carrier output stays byte-identical; framed JSON-LD keeps model-iteration suffix order on both paths; other formats and descriptions are unchanged. This is a deliberate B1 reading, not a claim that all HTML paths already had the same baseline — the per-path baseline/suffix matrix is recorded in [ADR 0127](0127-verified-emission-order-for-query-collections.md) and the [design analysis](../analysis/05-architecture/emission-order-beyond-query-collections-design.md). Subject-bound collections, other RDF serialisations, embedded islands and a per-endpoint catalogue remain unbuilt; the opt-in default `false` and the per-source verification gate are unchanged.

**Amended by the tech-uri residual follow-ups (`fa61b8a`, `e3ca8bd`).** The four remaining
residuals listed above are closed or reclassified:

- **A client value that does not land in the resource URI (residual a) — closed at the repository
  (`e3ca8bd`).** Both template-parse sites of `SparqlEndpointRepository` now attribute a parse
  failure: the template is re-parsed with safe placeholder bindings of the same term kinds, and only
  when that skeleton parses is the failure translated to `InvalidQueryBindingException` (400
  invalid-request); a skeleton that itself fails keeps the `QueryParseException` (500), so a
  malformed server template is never mistaken for a client error. Red-first pinned in
  `SparqlEndpointRepositoryTest`.
- **The document URI not parsed at the two `toSpResource` sites (residual b) — closed at the handler
  (`fa61b8a`).** The document URI is now parsed at every site that lets it travel into the binding
  layer as the `document` variable; a client-controlled request target that makes it unparseable
  answers 400 at the handler. Red-first pinned in `ClientUriValidationIntegrationTest` (a `/partial`
  endpoint whose resource template embeds only `{id}`).
- **Parseable values returned unchanged (residual c) — partially closed (`fa61b8a`).** The split is
  now lossless by construction (`ResourceUriTemplates.split`): `namespace` is the scheme and the
  authority as sent, so a port survives the round trip, and `localid` is taken from the parsed URI —
  what follows the last `/` of the path, with query and fragment — so a `/` inside the query can no
  longer truncate it, and a bare authority no longer crashes the pad calculation (it is refused:
  client values upstream with `NO_PATH`, trusted templates as a misconfiguration). What remains is
  the template fill itself, which is pure string substitution by design: a decoded `?` or `#` in a
  client path value still changes the structure of the filled resource URI, a `%`-escape can still
  be spliced across a value/template boundary, and a literal `{base}` inside a client value is still
  replaced by the tenant's base. The parse guards now attribute any failure those cause, and the
  split represents the result losslessly, but the splicing itself is unchanged and remains a
  documented residual of the fill.
- **The document-URI trusted skeleton asymmetry (residual d) — closed (`fa61b8a`).** The skeleton
  now contains the tenant's base, the servlet context path and the endpoint's path template with
  placeholders, so an illegal character in that trusted static configuration keeps the 500
  server-error mapping instead of being misattributed to the client as a 400.

One deliberate reading is recorded with the split change: decision 11 of [ADR
0031](0031-configure-endpoints-by-kind.md) says `namespace` is "the scheme and host", but its
losslessness clause ("together they are the resource's URI") prevails for port-bearing URIs, so the
implementation now carries the authority as sent, port included. See ADR 0031's amendment note.

**Amended by the narrowed raw PATH_TEMPLATE template-fill approval (product owner, 2026-12-25,
narrowed the same day).** The pure string template-fill residual — the part of residual c above
that `fa61b8a` left open, the fill itself — is **approved for a narrowed fix**, not silently
closed; the earlier same-day broad approval (raw values for every variable in one substitution pass
over the original template) is withdrawn. Raw filling applies **only to clear whole-segment,
single-capture placeholders** such as `{concept}`, `{id}` and `{id:[0-9]+}`: the successful decoded
route match is authoritative, raw request-path segments are aligned with the decoded route segments
by position and decoded content, the original raw segments are captured verbatim for those
variables, and matrix suffixes are handled identically to the decoded route capture. **Complex
forms (`{a}-{b}`, `{*path}` and all other complex shapes) remain byte-identical to the legacy
decoded behaviour as an explicit documented residual** — residual c stays open for them. No new
400/refusal class and no silent decoded fallback for an approved simple shape when raw alignment
fails; alignment that cannot be proven without a new refusal is a blocker to report, not ship. For
the approved simple shapes, raw spelling — an encoded unreserved (`%41`), UTF-8 octets (`%C3%A9`),
hex case (`%3f` versus `%3F`) — can change resource URI strings, the `namespace`/`pad`/`localid`
split, cache keys, ETags and spelling-sensitive comparisons; the `URI_PARAMETER` resolver is
unchanged. The distinct residuals closed in `fa61b8a`/`e3ca8bd` — the port-bearing `namespace`, the
query/fragment-aware `localid`, the bare-authority refusal and the parse-failure attribution — stay
closed as recorded above and are not reopened. No SSRF, network exploitability or authorization
bypass is claimed as demonstrated, no hybrid matcher is described as shipped, and no multi-capture
refusal is claimed; the final parent evidence of 2026-12-25 — focused reactor 352 tests and full offline Java 21
reactor 1,942 tests (independently summed from 198 TEST-*.xml headers), both BUILD SUCCESS with 0
failures and 0 errors, the URI worker's 61/61 direct JUnit evidence remaining DIRECT only, and the
independent uri-fill-reviewer turn 11 confirming no blockers, no high and no medium beyond the
documented residuals, which stay open — is recorded in the amendment of 2026-12-25 in
[ADR 0031](0031-configure-endpoints-by-kind.md).
