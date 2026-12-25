# Feature 087: Filtering and sorting on the query collection endpoint (FR-EP-06)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/087-collection-filter-sort` (feature 087)

---

## Problem Statement

FR-EP-06: a collection endpoint offers a list of resources that does not belong to one subject. [Open question 45](../../analysis/06-open-questions.md#architecture-and-operations) left three things open; [ADR 0069](../../adr/0069-query-collection.md) (feature 042) answered two — a configured query selects the members, and the listing reuses the paged lists and Hydra links of [ADR 0015](../../adr/0015-paged-lists-as-resources.md) — and decided the third, *whether a client can filter and sort*, as **no**. [ADR 0115](../../adr/0115-collection-filter-and-sort-design.md) (Proposed) now designs that remainder: filters and sort fields **configured per query-collection endpoint** and **bound into the tenant's query as variables**, with invalid parameters answered 400. This spec makes that design implementation-ready.

It is written against the mainline (features 022, 041 and 042 integrated); features 080–086 run in separate worktrees and are not touched. The mainline interfaces the design builds on are named under [Assumed interfaces](#assumed-interfaces-mainline) so the implementation agent can verify them once the worktrees merge.

## Goals

- A query collection (a `collection` endpoint with a configured `query`, feature 042) may configure one optional group **`filter-sort`**: `filters` (name → `variable` + `datatype`), `sorts` (name → `variable` + `direction`), and a `default-sort` naming a configured sort — required when `sorts` is configured, so an effective sort always exists for the `?sort` placeholder. No shipped defaults: the tenant declares exactly the fields its query supports.
- Clients filter with **`_filter.<name>=<value>`**, sort with **`_sort=<name>`** (configured direction) or **`_sort=-<name>`** (reversed), and may combine both with **`_search`** and **`_page`** in one request.
- A filter value binds to its configured query variable as the matching RDF term (plain literal, typed literal or IRI); the sort substitutes the reserved **`ORDER BY ?sort`** placeholder textually from validated configuration; `_search` reuses the `search` variable of [ADR 0068](../../adr/0068-list-search.md), opt-in by the query.
- Filter, sort and keyword stand **before the paging window** (the tenant's query upholds this, as ADR 0069 documents for paging), are part of the **canonical query string** and the **cache key**, and survive in the `hydra:first`/`previous`/`next` links, the format alternates, `Content-Location` and the `Link` headers.
- Invalid filter/sort parameters answer the **400 problem** of type `invalid-request` (FR-4) before any query runs.
- Subject-bound collections (feature 022), the document endpoint's paged lists (ADR 0015/0068) and the domain search of FR-SRCH-01 (feature 035) are unchanged.

## Non-Goals

- New parameters on subject-bound collections or on the document endpoint's paged lists; `_property`/`_inverse` still do not apply to a query collection.
- Multi-field sort (`_sort=date,-label`), multi-value filters, datatypes beyond `string`/`integer`/`date`/`iri` and match types beyond equality — open points 2–3 of ADR 0115.
- Store-specific full-text search inside collections: `_search` on a query collection is plain SPARQL in the tenant's query, not the FR-SRCH-01 `SearchPort`.
- Verifying the tenant's query against the declared variables (for example that it actually uses `?sort`): the contract is documented, not verified — the ADR 0069 stance for paging.
- Any change to the features in flight in other worktrees (080–086).

## User Stories

### Story 1: Filter a query collection by a configured field

**As a** visitor of the domain
**I want** to filter the list by one of the fields the endpoint configures
**So that** I see only the members I am interested in, without paging through everything

**Acceptance criteria:**

- [ ] **AC-1.1** Given a query collection with filter `year` (`variable: year`, `datatype: integer`), when `GET /collection/emissions?_filter.year=2024`, then the answer is the page of members the query selects with `?year` bound to the typed integer literal `2024`
- [ ] **AC-1.2** The filter stands before the paging window: the page and the has-more marker page over the same filtered set, because the query references the variable in both subqueries before their `LIMIT`/`OFFSET`
- [ ] **AC-1.3** Given a filter with `datatype: iri`, when the value is a prefixed name, then it is expanded with the tenant's prefix map like a `_property` value; an unknown prefix answers 400
- [ ] **AC-1.4** When `_filter.year=` is blank, then the filter is absent and the unfiltered list is answered (like a blank `_search`)
- [ ] **AC-1.5** Given a crafted value containing quotes and query syntax, then it stays inside one escaped literal and the query still parses — injection-safe by construction, as ADR 0068 argues for `_search`

### Story 2: Sort a query collection by a configured field

**As a** visitor of the domain
**I want** to sort the list by a configured field, in either direction
**So that** the members I want come first

**Acceptance criteria:**

- [ ] **AC-2.1** Given sort `date` (`variable: date`, `direction: desc`), when `GET /collection/emissions?_sort=date`, then the query runs with its `ORDER BY ?sort` placeholder substituted as `DESC(?date)`
- [ ] **AC-2.2** When `_sort=-date`, then the configured direction is reversed (`ASC(?date)`)
- [ ] **AC-2.3** When `_sort` is absent, then the configured `default-sort` applies; on an endpoint without `sorts`, no `sort` variable is passed and the query's own order stands
- [ ] **AC-2.4** On a verified data source with `emission-order: true`, the HTML page and the JSON-LD member array show the members in the order the query emitted them through the explicit `ListPageGraph.memberOrder` carrier; which members fall on which page follows the query's `ORDER BY` window. Unverified sources retain the previous fallback (amended by feature 099, ADR 0127 / spec 099)
- [ ] **AC-2.5** The sort clause is assembled only from the validated configuration and a closed direction keyword; a crafted `_sort` value never reaches query text (unknown name → 400, AC-4.1)

### Story 3: Combine filter, sort, search and page in one request

**As a** visitor drilling through a list
**I want** to combine a filter, a sort, a keyword and paging in one URL
**So that** I stay inside the same filtered, sorted set while I turn pages and pick formats

**Acceptance criteria:**

- [ ] **AC-3.1** When `GET /collection/emissions?_filter.year=2024&_sort=-date&_search=benzeen&_page=2`, then one request runs with all four: the filter value as its typed variable, the sort clause as `sort`, the keyword as the plain-literal `search` variable (opt-in by the query), and the paging window derived from `_page` as today
- [ ] **AC-3.2** The canonical query string orders the parameters `_filter.*` (names sorted, values percent-encoded), then `_search`, then `_sort`, then `_page` (omitted on page 1); `hydra:first`/`hydra:previous`/`hydra:next`, the format alternates, `Content-Location` and the `Link` headers keep them
- [ ] **AC-3.3** The cache-key profile string is `list:` plus the canonical query string, so every filter/sort/search/page combination has its own cache entry and entity tag, and a matching `If-None-Match` answers 304 without a query (ADR 0020)
- [ ] **AC-3.4** A bare request and an explicit `_page=1` share one cache entry and one list URI

### Story 4: Invalid filter and sort parameters answer 400

**As a** client
**I want** a clear error when I send a filter or sort the endpoint does not offer
**So that** I notice my mistake instead of reading an unfiltered list

**Acceptance criteria:**

- [ ] **AC-4.1** An unknown `_filter.<name>` or `_sort=<name>` answers the 400 problem of type `invalid-request`
- [ ] **AC-4.2** A value that fails its datatype's lexical check (`integer` not a number, `date` not an ISO local date, `iri` not an absolute IRI after expansion) answers 400; a repeated `_filter.<name>` answers 400
- [ ] **AC-4.3** `_filter.*` or `_sort` on an endpoint without `filter-sort` — including a subject-bound collection — answers 400
- [ ] **AC-4.4** No query runs for any of these; the answer is the same 400 problem as a bad `_page` today (`InvalidRequestException`, FR-4)

### Story 5: Configure filtering and sorting per endpoint

**As a** publisher of the domain
**I want** to declare the filters and sort fields of my collection endpoint in the YAML configuration
**So that** my domain gets filtering and sorting without a code change (FR-EP-01, FR-RA-02)

**Acceptance criteria:**

- [ ] **AC-5.1** `filter-sort` validates only on a `collection` endpoint with a non-blank `query`; on any other kind, and on a subject-bound collection, the validator refuses the configuration
- [ ] **AC-5.2** Every filter and sort declares a `variable` matching a conservative SPARQL variable-name pattern; `datatype` is one of `string`/`integer`/`date`/`iri`, `direction` one of `asc`/`desc`; `default-sort` is required when `sorts` is configured and names a configured sort; filter and sort names match `[A-Za-z][A-Za-z0-9_-]*` and do not collide
- [ ] **AC-5.3** An endpoint without `filter-sort` behaves exactly as feature 042 left it, and a document list keeps its `_search` unchanged

## Technical Design

### Assumed interfaces (mainline)

- `EndpointProperties` (bootstrap) and `EndpointConfiguration` (web adapter): records whose last components are `query`, `describes`; `ApplicationConfig.toEndpointConfiguration` maps one to the other; `ApplicationConfig.queryCatalog` registers a collection endpoint's `query` as the profile `list` under `tenantId:path`, winning over a profile `list`.
- `CollectionEndpointHandler.doServeQueryCollection`: parses `ListRequest.ofPage(request)`, builds the `SpResource` in `queryResource` (variables `collection`, `page`, `pageSize`, `describes`, `document` plus the path variables), cache-key profile string `list:_page=N` in `listProfileKey`, and renders with `HydraListPage.render(model, collectionUri, list, documentUri)`.
- `ListRequest(property, inverse, page, search)`: factories `of`/`ofPage`; canonical `query(int page)` (`_property`/`_inverse`, then `_search` percent-encoded, then `_page` when > 1); `uri(documentUri, page)` returns the document URI itself when the query string is empty.
- `SparqlEndpointRepository`: `bindingsOf` binds every `SpResource` variable through `variableTerm` (`page`/`pageSize` as typed integers, `search` as a plain literal, everything else as an IRI) and derives the paging window (`listLimit`, `listOffset`, `pageSizeLimit`, `hasMoreLimit`, `hasMoreOffset`, `countCeiling`); `executeConstructQuery` first substitutes the window variables textually as bare integers (`substituteWindowVariables`), then substitutes the remaining bindings with `ParameterizedSparqlString` before parsing.
- `HydraListPage.render`: consumes the `hydra:member` triples and the has-more marker, re-roots the members at the list URI — currently re-sorted by IRI — and builds the `hydra:PartialCollectionView` from `list.uri(documentUri, page)`.
- `ConfigurationValidator`: refuses a `query` on non-`collection` kinds and waives the resource-template requirement for a query collection.
- `InvalidRequestException` → 400 problem of type `invalid-request` (FR-4) via `ContentNegotiationProblemHandler`.
- `SpResource(namespace, pad, localid, resourceType, variables, configid)`; `QueryCatalog.lookupQueries(SpResource, Profile)`.

### Configuration shape

One optional group on the endpoint, appended at the END of both endpoint records per the insertion-position rule:

```yaml
endpoints:
  emissions:
    kind: collection
    path: /collection/emissions
    query: |
      CONSTRUCT { ... } WHERE { ... }        # feature 042, unchanged
    filter-sort:
      filters:
        year:
          variable: year
          datatype: integer                  # string (default) | integer | date | iri
        substance:
          variable: substance
          datatype: iri
      sorts:
        date:
          variable: date
          direction: desc                    # asc (default) | desc
        label:
          variable: label
      default-sort: date                       # required when sorts are configured
```

New records: `FilterSortProperties` (`filters`, `sorts`, `defaultSort`) with `FilterProperties` (`variable`, `datatype`) and `SortProperties` (`variable`, `direction`) in the bootstrap, and their web-adapter counterparts `FilterSortConfiguration`/`FilterConfiguration`/`SortConfiguration`. `EndpointProperties` gains `filterSort` after `describes`; `EndpointConfiguration` gains `filterSort` after `describes`; `ApplicationConfig.toEndpointConfiguration` maps it through. `ApplicationConfig.queryCatalog` is unchanged: the configured query stays the profile `list`; filter and sort values are request-time bindings, not catalog entries.

### Query variables

The contract of the configured query grows — documented, not verified, as ADR 0069 documents the paging contract:

| Variable | Bound by | Term |
|---|---|---|
| `<filter.variable>` (e.g. `?year`) | the `_filter.<name>` value | per `datatype`: plain literal (`string`), `xsd:integer`/`xsd:date` typed literal, or IRI (`iri`) |
| `?search` | `_search` | plain literal (ADR 0068); the query opts in by referencing it |
| `?sort` | the effective sort | **textual substitution before parsing** (`?date`, `DESC(?date)`), never a term binding |
| `?collection`, `?page`, `?pageSize`, `?listLimit`, `?listOffset`, `?pageSizeLimit`, `?hasMoreLimit`, `?hasMoreOffset` | unchanged (ADR 0015/0069) | as today |

Example fragment of a configured query:

```sparql
CONSTRUCT {
  ?collection hydra:member ?member .
  ?member ?labelPredicate ?label .
}
WHERE {
  {
    SELECT DISTINCT ?member ?date ?label
    WHERE {
      ?member a imjv:Emission ;
              imjv:year ?yearValue ;
              imjv:date ?date ;
              rdfs:label ?label .
      FILTER(?yearValue = ?year)                       # filter variable, bound typed
      FILTER(CONTAINS(LCASE(?label), ?search))         # optional keyword, opt-in
    }
    ORDER BY ?sort                                     # reserved placeholder
    LIMIT ?listLimit OFFSET ?listOffset
  }
  # label choice as in the shipped templates; a companion has-more subquery
  # applies the same filter and sort before ?hasMoreLimit/?hasMoreOffset
}
```

Filter and sort must stand before the paging window in **both** the page subquery and the has-more subquery, so the marker pages over the same filtered, sorted set — the invariant ADR 0068 guarantees for the shipped templates.

### Handler changes (web adapter)

- `ListRequest` gains two components appended at the END after `search`: `String sort` (the requested sort name with optional leading `-`, or the applied default) and `Map<String, String> filters` (name → value). New factory `ListRequest.ofQueryCollection(request, endpoint)`: parses `_page` as `ofPage` does, plus `_filter.<name>` and `_sort`, validated against the endpoint's `filterSort` configuration; unknown names, repeated filters and lexical mismatches throw `InvalidRequestException`. `query(int page)` renders the canonical query string: `_filter.<name>=<value>` (names sorted, values percent-encoded), then `_search`, then `_sort`, then `_page` when > 1. Every canonical-constructor call site gains trailing arguments, as feature 041 did for `search`.
- `CollectionEndpointHandler.doServeQueryCollection` uses the new factory. `queryResource` puts each filter value into the variables under its configured variable name **with a datatype prefix** (`integer:year` → `2024`), the keyword as `search`, and the effective sort clause as `sort` (`?date` / `DESC(?date)`, built from the configured variable — validated at boot — and the closed direction keyword; `_sort` absent → `default-sort` (required when `sorts` is configured); on an endpoint without `sorts`, no `sort` variable). `listProfileKey` becomes `"list:" + list.query()`.
- `HydraListPage.render` preserves the order in which the query emitted the members instead of re-sorting by IRI (the shipped ADR 0015 templates emit IRI order, so their answers are unchanged); the HTML `collectionView` renders a query collection's members in that order instead of re-sorting by URI. Subject-bound collections keep their IRI order (`addCollection` unchanged).

### Service changes (out adapter)

- `SparqlEndpointRepository.bindingsOf`/`variableTerm`: a variable key that starts with a reserved datatype prefix (`string:`, `integer:`, `date:`, `iri:`) binds the bare name after the prefix with the matching term — plain literal, typed literal or IRI resource; keys without a prefix keep today's binding. The prefix is written by the web adapter from the configuration, never from raw client input, and the validator's conservative variable-name pattern keeps configured names free of `:`, so the encoding cannot collide with an existing key.
- `executeConstructQuery`: the reserved variable `sort` is substituted **textually** like the window variables (`?sort` → the clause text) before `ParameterizedSparqlString` runs, and is excluded from the term substitution. The clause text reaches the repository only as the handler built it from validated configuration.
- `ListQueries` and `QueryCatalog` are unchanged: the shipped templates and `queriesFor` serve the document lists; a query collection's configured query wins in the catalog as today.

### Validation

- **Configuration time** (`ConfigurationValidator`): `filter-sort` only on a `collection` endpoint with a non-blank `query`; filter and sort names match `[A-Za-z][A-Za-z0-9_-]*` and do not collide; every `variable` matches a conservative SPARQL variable-name pattern; `datatype` ∈ {`string`, `integer`, `date`, `iri`}; `direction` ∈ {`asc`, `desc`}; `default-sort` required when `sorts` is configured, naming a configured sort.
- **Request time** (handler, before any query): unknown filter or sort name; `_filter.*`/`_sort` without a matching configuration; a repeated `_filter.<name>`; a value that fails its datatype's lexical check (`integer` parses as a long, `date` as an ISO local date, `iri` as an absolute IRI after prefix expansion). Each throws `InvalidRequestException` → the 400 problem `invalid-request` (FR-4). A blank filter value or blank `_sort` means absent.

### Configuration records needing append-only components

Per the insertion-position rule (new components at the END of the record):

| Record | Change |
|---|---|
| `EndpointProperties` (bootstrap) | append `filterSort` after `describes` |
| `EndpointConfiguration` (web adapter) | append `filterSort` after `describes` |
| `ListRequest` (web adapter) | append `sort`, `filters` after `search` |
| `FilterSortProperties`/`FilterProperties`/`SortProperties` and web-adapter counterparts | new records |
| `SpResource`, `TenantProperties`/`TenantConfiguration`, `QueryCatalog`, `GetResourceUseCase` | **unchanged** — filter and sort values travel in the existing `variables` map |

## Test Strategy

- `ConfigurationValidatorTest` (bootstrap): `filter-sort` on a `document` endpoint and on a subject-bound collection refused; on a query collection accepted; a filter without `variable`, a bad `datatype`/`direction`, `sorts` without `default-sort`, an unknown `default-sort`, and an invalid variable or parameter name refused.
- `ListRequestTest` (web adapter): `ofQueryCollection` parses `_filter.*`/`_sort`/`_search`/`_page`; unknown name, repeated filter and bad lexical value throw `InvalidRequestException`; a blank filter value is absent; the canonical query string orders and percent-encodes as specified; `uri(documentUri, page)` keeps every parameter.
- `QueryCollectionFilterSortIntegrationTest` (web adapter, MockMvc with a stub `GetResourceUseCase` as in `QueryCollectionIntegrationTest`): the filter value travels as the typed variable, the sort clause as `sort`, `_search` as `search`; the 400 cases of story 4 answer the problem without a query; the pagination links, alternates and `Content-Location` carry the canonical query string; cache key and entity tag differ per combination and a matching `If-None-Match` answers 304; a bare request and `_page=1` share an entry; the HTML page lists the members in the query's order; a subject-bound collection and a document `_search` list next to it are unchanged.
- `SparqlEndpointRepositoryTest` (out adapter): datatype-prefixed keys bind the bare name with the right term; the `sort` token is substituted textually before parsing and not as a term; a malicious filter value (`x" . ?s ?p ?o . #`) stays inside one escaped literal and the query still parses; executed against an in-memory ARQ dataset, a filtered and sorted page constructs exactly the matching members, and the has-more marker over the same set.
- `HydraListPageTest`: `render` preserves the query's member emission order; the shipped-template order is unchanged.
- The full build stays green: `ListRequest`'s appended components leave every existing call site passing trailing `null`/empty map, and the shipped list templates are byte-identical.

## Implementation note (feature 087)

Implemented on branch `feature/087-collection-filter-sort-implementation` (base
`integration/089-095` @ `a995f7b`). The spec's own status stays `Draft` per repository convention;
implementation status is tracked in ADR 0115 (`Accepted`). Verified with
`mvn -o -s /tmp/maven-settings-central.xml -Dmaven.legacyLocalRepo=true -pl
spiegel-bootstrap,spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-sparqlendpoint -am test`
on Java 21 — the `-am` reactor covers every module of the project: **REST adapter 563 tests,
sparqlendpoint adapter 61, bootstrap 278 (1 skipped), Model 3, Application 28, filereader 39,
JSON 101, XML 50, CSV 46, PostgreSQL 44 (1 skipped), Trino 65 (2 skipped) — 1278 tests in total,
all green, 0 failures/errors**. New tests against the merge-base: `ListRequestTest` (21),
`QueryCollectionFilterSortIntegrationTest` (25), `HydraListPageTest` (3),
`ApplicationConfigFilterSortTest` (3), +22 in `ConfigurationValidatorTest` (104 in total) and +11 in
`SparqlEndpointRepositoryTest` (17 in total), 85 new in total.

**Acceptance-criteria status.** AC-1.1–AC-1.5 (filter binding, before the paging window, iri
expansion with the tenant prefix map and unknown-prefix 400, blank means absent, injection-safe by
construction), AC-2.1–AC-2.3 and AC-2.5 (sort clause `DESC(?date)`/`ASC(?date)`, default-sort,
no sort variable without sorts, clause built only from validated configuration), AC-3.1–AC-3.4
(combined request, canonical query string in the Hydra links/alternates/`Content-Location`/`Link`
headers, per-combination cache entry and entity tag with 304 revalidation, bare request and
`_page=1` share one entry), AC-4.1–AC-4.4 (unknown name, lexical mismatch, repeated filter, and
`_filter.*`/`_sort` without configuration — including a subject-bound collection — answer the 400
problem before any query runs) are met. **AC-5.1 and AC-5.2 (validator rules) are met. AC-5.3 is
met with two documented deviations** from its strict reading ("an endpoint without `filter-sort`
behaves exactly as feature 042 left it"), both pinned by tests and documented under Deliberate
readings below: (i) `_search` passes through on a query collection without `filter-sort`, where
feature 042 ignored it (the spec's chosen resolution of ADR 0115 open point 4), and (ii)
`_filter.*`/`_sort` on a feature-042 query collection without `filter-sort` now answer 400 instead
of being ignored — mandated by AC-4.3, so AC-4.3 and a strict AC-5.3 reading conflict; the
behaviour change is deliberate and disclosed here rather than hidden.

**Independent-review fixes, first round (applied before any merge).** A review of the first
implementation found two issues, both reproduced with focused regression tests before the fix and
pinned green by them — **7 of the 8 new tests of this round fail on the vulnerable pre-fix code**;
the eighth, `aClauseShapedValueInTheSortBindingIsStillSubstituted`, is a feature-preservation test
that passes before and after by design (an earlier wording of this note claimed all reproduction
tests failed; corrected per the second review):

- **HIGH — reserved-variable injection.** A configured filter with `variable: sort` was accepted by
  the validator; its raw client value bypassed the parameterized substitution (the `sort` variable
  is excluded from term bindings) and was spliced unescaped into the query text by the sort-clause
  substitution, allowing attacker-restructured SPARQL (reproduced: the filter value
  `x" . ?s ?p ?o . #` reached the query text raw). Fixed in two layers: the validator now refuses
  any filter/sort `variable` that reuses a reserved contract variable (`sort`, `search`,
  `resource`, `collection`, `page`, `pageSize`, `document`, `describes` and the paging-window
  variables), refuses a filter and a sort sharing one variable name, and refuses a dangling
  `default-sort` without `sorts`; and `SparqlEndpointRepository.substituteSortVariable` only
  splices a value matching the closed clause shape `?var` / `ASC(?var)` / `DESC(?var)` (defense in
  depth — the guard's exact reach is documented honestly under the second round below).
- **MEDIUM — client literals rewritten.** The sort-clause substitution ran as a textual `?sort`
  regex over the rendered query, so a client string literal containing `?sort` was silently
  corrupted (reproduced: the filter value `"what ?sort is this"` came back as
  `"what DESC(?date) is this"`). Fixed by moving the substitution to *before*
  `ParameterizedSparqlString` renders the client values — the spec's "same mechanism as the window
  variables" — so no client literal is present in the query text yet.

**Independent-review fixes, second round (four LOW findings, all closed before central
integration).** The second review verified both first-round fixes as genuine (red-first) and found
four LOW findings:

- **LOW-2 — path-template variable names (fixed at start-up).** A path-template variable of a
  document or collection endpoint lands in the request's variable map under its own name with the
  client-controlled path segment as its value, bound into the endpoint's queries. Two ORDER BY
  routes were demonstrated: a path variable named `sort` reaches the repository's textual
  sort-clause substitution (the route this feature introduced), and a path variable sharing a sort
  variable's name lets the parameterized substitution re-substitute the spliced clause's variable
  with the client-controlled segment. `ConfigurationValidator.validatePathVariables` now refuses,
  on document and collection endpoints (the only kinds that bind path variables into queries), any
  path-template variable name that reuses a reserved contract name or shares one with the
  endpoint's own filter/sort variables. **Compatibility checked:** no configuration in this
  repository — the shipped `application.yml`/`application-dev.yml` and every test configuration,
  including the feature 088 ontop tests — uses a colliding name, so the rule refuses no currently
  valid configuration (`nonCollidingPathVariablesKeepPassing` pins that). Both routes are pinned
  red-first (the five new refusal tests failed on the pre-fix validator with an empty violation
  list). `property`/`inverse` were deliberately not reserved in this round, on a justification the
  follow-up review proved half inaccurate (corrected in the follow-up note below): they cannot
  collide on a query collection, but a document-endpoint collision is not a pre-existing overwrite
  outside this diff — it hijacks the list query template selection and bypasses the tenant's policy
  checks.
- **LOW-3 — two filters sharing one variable name (fixed at start-up).** Two filters declaring the
  same `variable` bind the same SPARQL variable and one value would silently overwrite the other;
  the validator now refuses the sharing, mirroring the filter/sort check (pinned red-first by
  `twoFiltersSharingAVariableNameAreRefused`).
- **LOW-1 — clause-shape guard (wording corrected; guard kept as a shape regex).** The first-round
  wording overclaimed in both directions: a variable-shaped raw value (`?x`, `ASC(?x)`, `DESC(?x)`)
  does match the shape regex and is spliced, and a shape-failing value is not spliced but leaves
  the `?sort` placeholder in the query text as an unbound variable (the query still parses and runs
  unsorted) — it is not "left out of the query text entirely". Strengthening the guard to a
  comparison against the clauses the validated configuration can produce was assessed and declined:
  the repository sees only the binding value, so the allowed set would have to be threaded through
  the `SpResource`/port signatures across module boundaries — a scope expansion not justified now
  that LOW-2 closes every client-controlled route to the `sort` key at start-up. The guard stays a
  shape regex keeping arbitrary syntax out of the query text, as defense in depth; the actual
  behaviour is pinned honestly by
  `aShapeFailingSortValueLeavesThePlaceholderUnboundAndTheQueryParses` and
  `aVariableShapedValueInTheSortBindingIsSpliced`.
- **LOW-4 — documentation accuracy (corrected).** The AC-status paragraph above now states AC-5.1
  and AC-5.2 met and AC-5.3 met with the two documented deviations (instead of claiming all three
  met); the red-first count is corrected to 7 of 8 (above); the shape-guard wording is corrected
  (this bullet and LOW-1); and the `_search` deviation is pinned by tests — its pass-through was
  already pinned by `theSearchKeywordPassesThroughWheneverPresent` (PLAIN_PATH half), the
  misleading "behaves exactly as feature 042 left it" comment on
  `theQueryCollectionWithoutFilterSortKeepsWorkingUnchanged` is corrected, and
  `theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort` newly pins the deviation's
  cache consequence.

**Follow-up after central integration (the residual LOW-5 of the second re-review, fixed).** The
second re-review left one residual LOW finding and showed the LOW-2 bullet's `property`/`inverse`
justification to be inaccurate for document endpoints (corrected above). Probe-confirmed with the
real handler and the real `ListQueries`: a document endpoint whose path template names a variable
`property` or `inverse` was accepted, and on a bare `_inverse` request the client-controlled path
segment survives in the request's variable map under that contract name — the handler overwrites
the key only when the `_property`/`_inverse` request parameter is present and non-empty — so
`ListQueries.queriesFor` selects the property-list templates (`property` takes precedence) or the
inverse-list templates instead of the incoming-predicates overview, and the
large-properties/inverse-properties policy checks, which inspect only the request parameters, never
see the segment (the probe's segment, in neither policy list, was answered 200 instead of the 404
problem). Fixed at start-up: `ConfigurationValidator.validatePathVariables` now refuses a path
variable named `property` or `inverse` on document and collection endpoints, through a separate
`LIST_REQUEST_VARIABLES` set deliberately not merged into `RESERVED_VARIABLES` — filter and sort
variables named `property`/`inverse` collide with nothing (datatype-prefixed filter keys; a query
collection's own query wins over the shipped list templates) and stay valid. Compatibility
re-scanned before choosing the rule: no shipped or test configuration uses either name as a path
variable, so the rule refuses no currently valid configuration. Pinned red-first by five new
`ConfigurationValidatorTest` tests — `aPathVariableNamedPropertyIsRefused`,
`aPathVariableNamedInverseIsRefused`, `aPathVariableNamedPropertyOnACollectionIsRefused`,
`aPathVariableNamedInverseOnACollectionIsRefused` and `aCollidingListRequestPathVariableFailsTheBoot`
(all five failed on the pre-fix validator: the four refusal tests with an empty violation list, the
boot-gate test with no throwable) — plus three compatibility pins green before and after by design
(`aDocumentEndpointWithPolicyListsAndNonCollidingPathVariablesKeepPassing`,
`filterAndSortVariablesNamedPropertyOrInverseKeepPassing`,
`aListRequestNameOnAnEndpointThatBindsNoQueryVariablesKeepPassing`). Verified on Java 21 with
`mvn -o -s /tmp/maven-settings-central.xml -Dmaven.legacyLocalRepo=true test`: the full reactor at
the follow-up base ec22930 ran 1336 tests, all green, 0 failures/errors, 16 skipped; with this fix
1344 tests, all green, 0 failures/errors, 16 skipped (`ConfigurationValidatorTest` 104 → 112). The
other deliberate 087 deviations are unchanged.

- **Follow-up A5 — untranslated `ARQException` now answers 400 (fixed).** The re-review (§7)
  recorded that a client value which cannot be bound into the query template — Jena's injection
  guard refusing the term, for example a `>` in a client path segment bound as an IRI — raised an
  untranslated `ARQException` inside `substituteBindings` and surfaced as a 500 rather than a
  client 400. Fixed on branch `fix/arq-exception-to-400` (central integration `38fb124` and `b592c90`): the repository translates the
  binding-step `ARQException` into `InvalidQueryBindingException` (new, `spiegel-model`) and
  `ContentNegotiationProblemHandler` answers it with the existing `400` `invalid-request` problem;
  only the binding step is wrapped, so a malformed server template (`QueryParseException`, 500) and
  endpoint failures (`SourceException`/`SourceTimeoutException`, 502/504) keep their mappings, and
  the query is never run. Red-first and preservation are pinned by
  `SparqlEndpointRepositoryTest.aPathValueWithAnIriBreakoutCharacterIsReportedAsAnInvalidQueryBinding`,
  `aMalformedServerTemplateIsNotTranslatedIntoAClientError` and `InvalidQueryBindingIntegrationTest`.
  **Residual risk (reported, not fixed):** direct handler probes with the shipped templates,
  which embed every path variable in the resource URI, can fail earlier at `URI.create` in the
  endpoint handler (`IllegalArgumentException` → 500) before the binding layer. On the real embedded
  Tomcat 11 connector, a raw `>` is refused with 400 before the application, and the default
  `StrictHttpFirewall` refuses the percent-encoded `%3E`. The binding-layer mapping is defence-in-depth
  for requests that reach it, not a claim that every shipped HTTP route returns this 400; fixing the
  earlier direct-handler refusal means editing the endpoint handler — a separate follow-up.
- **Follow-up of A5 — the direct-handler `URI.create` residual now answers 400 (fixed).** The residual
  recorded under follow-up A5 — a client path value that made the filled resource URI (or, on a query
  collection, the document URI) unparseable raised an untranslated `IllegalArgumentException` from
  `URI.create` in the endpoint handler, answered 500 — is closed where it occurred:
  `ResourceUriTemplates.parseResourceUri`/`parseDocumentUri` now parse at the three sites
  (`DocumentEndpointHandler.toSpResource`, `CollectionEndpointHandler.toSpResource`,
  `CollectionEndpointHandler.queryResource`) and attribute the failure exactly — client-controlled path
  values and request target versus the trusted resource template and tenant base (a parsed `URI`).
  When the trusted skeleton parses, the request is refused with the existing `InvalidRequestException`
  → the existing `400` `invalid-request` problem (generic detail, request identifier as `instance`);
  when the skeleton itself does not parse — a misconfigured template or base — the original exception
  keeps the `500` `internal-error` mapping, and no `IllegalArgumentException` is blanket-mapped to a
  client error. Unrelated server failures keep their mappings and the binding layer is untouched, so
  Jena's injection guard and the A5 translation still apply to values that do not break the resource
  URI. Red-first: the four new integration tests failed pre-fix with `Status expected:<400> but
  was:<500>` (`IllegalArgumentException: Illegal character in path` at `URI.create` →
  `DocumentEndpointHandler.toSpResource:1070`); the preservation pins (misconfigured template 500,
  unrelated failure 500, source failure 502, thirteen legal sub-delimiter segments 200) were green
  before and after. New tests: `ResourceUriTemplatesTest` (7) and `ClientUriValidationIntegrationTest`
  (10); REST adapter 612→629 on this base; the full Java 21 reactor is green (0 failures/errors).
  Reachability is stated honestly: MockMvc has no connector, and direct probes on the pinned stack show
  the default `StrictHttpFirewall` (Spring Security 7.1.3) refuses every percent-encoded form,
  `%3E` included, while the embedded Tomcat 11.0.27 connector refuses a raw `>` or space in the request
  target with 400 before the application (raw-socket probe) — the tests pin the handler-level mapping
  for requests that reach the handler (MockMvc slices, direct probes, customised containers or
  firewalls), not a claim that a raw `>` reaches a shipped Tomcat application.

  **Remaining residuals:**

  - a value that does not land in the resource URI still flows to the binding layer (A5's 400 for
    guard-refused terms; a value the guard does not refuse, such as a space bound as an IRI, can still
    fail at query parsing as a 500);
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

**Amended implementation — AC-2.4 (emission order) is implemented only for a verified, opted-in
source (feature 099, ADR 0127 / spec 099).** The original criterion assumed that emission order
would survive the repository/cache/mapper chain. It does not survive the hash-backed graph and Jena
model implicitly, so feature 099 carries it explicitly in `ListPageGraph.memberOrder`. A verified
SPARQL source with `emission-order: true` captures named member IRIs once; the query-collection
handler intersects them with actual named page members and applies the prefix to HTML and framed
JSON-LD. Unlisted members keep their existing suffix order, and absent, empty or over-ceiling
carriers retain the previous fallback. The default remains `false`, there is no best-effort mode,
and document lists, subject-bound collections, other RDF formats and embedded islands are unchanged.
The original unconditional AC-2.4 wording is amended accordingly; it is not claimed for unverified
sources. See ADR 0115's implementation note and ADR 0127 for the evidence and its limits.

**Deliberate readings documented here so they are not silent:**

- **Sort-clause rendering.** Configured `asc` renders as the bare variable (`?date`), configured
  `desc` as `DESC(?date)`, and a leading `-` reverses the configured direction (`ASC(?date)` for a
  reversed `desc`). This is the unique reading consistent with ADR 0115's example and AC-2.1/AC-2.2.
- **The applied `default-sort` appears in the canonical query string** (the `sort` component holds
  the requested name with optional `-`, or the applied default), so a bare request on an endpoint
  with sorts has the list URI `...?_sort=<default>` and shares one cache entry with the explicit
  equivalent — the reading of AC-3.3/AC-3.4 that gives every effective combination exactly one
  entry.
- **`_search` passes through whenever present** (open point 4 of ADR 0115, as the spec chose), opt-in
  by the query referencing `?search`. **Review assessment versus AC-5.3:** a query collection
  *without* `filter-sort` now also binds `?search` where feature 042 ignored it — a deliberate
  deviation from a strict reading of AC-5.3 ("behaves exactly as feature 042 left it"). It is
  harmless for existing feature-042 configurations (their queries never reference `?search`, which
  was never bound) and only adds capability for queries that opt in; the cache key includes
  `_search`, so keyword variants get their own entries. Gating the pass-through on `filter-sort`
  presence would satisfy AC-5.3 literally and is a candidate refinement. **Pinned by**
  `theSearchKeywordPassesThroughWheneverPresent` (both halves, including the query collection
  without `filter-sort`) and `theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort`
  (keyword variants get their own cache entries).
- **AC-4.3 strictness on a subject-bound collection** is implemented as the reserved-namespace 400
  the ADR decides; the collection's own serving is otherwise unchanged, and the document endpoint's
  paged lists are untouched (`ListRequest.of` is unchanged). **Review assessment of AC-4.3 on
  non-collection endpoints:** the reserved-namespace 400 is enforced on collection endpoints —
  query and subject-bound — the latter explicitly named by AC-4.3. Non-collection endpoints
  (document, static) keep their existing behavior of ignoring `_filter.*`/`_sort`: the Goals hold
  the document endpoint's paged lists unchanged and `DocumentEndpointHandler` is outside this
  feature's ownership. This is a deliberate reading of AC-4.3's "an endpoint without `filter-sort`"
  as scoped to the collection endpoints the feature touches; extending the strict 400 to document
  endpoints is a candidate follow-up. **(Amended 2026-12-25:** implemented —
  `DocumentEndpointHandler.doDescribe` refuses `_sort` and `_filter.*` with the same
  `InvalidListParameterException` (`Reason.NOT_CONFIGURED`) before `ListRequest.of` runs; pinned by
  `DocumentFilterSortRejectionIntegrationTest` (4 tests). Static and other non-collection endpoints
  are untouched.**) **Disclosed behaviour change versus feature 042:** on a
  feature-042 query collection without `filter-sort`, `_filter.*`/`_sort` are now refused with 400
  where feature 042 ignored them — mandated by AC-4.3, and therefore a deliberate deviation from a
  strict AC-5.3 reading (the two criteria conflict); pinned by
  `aFilterOnAnEndpointWithoutFilterSortAnswers400WithoutAQuery` and
  `aSortOnAnEndpointWithoutFilterSortAnswers400WithoutAQuery`.
- **`default-sort` without `sorts` (review assessment).** Fixed in the validator: a `default-sort`
  that names no configured sort is now refused even when `sorts` is empty (previously it was
  silently ignored) — AC-5.2 requires it to name a configured sort. Pinned by
  `ConfigurationValidatorTest.aDefaultSortWithoutSortsIsRefused`.
- **Filter/search optionality** in the tenant's query is the documented contract (ADR 0069 stance):
  a `FILTER` on an unbound variable rejects every row, and `!BOUND(?variable)` does not survive the
  parameterized substitution, so the tenant writes the optionality into the query's shape.

**Amended by feature 098 (ADR 0126 / spec 098).** The HTML filter/sort form (open point 1) is implemented; `_search` on a query collection now requires `search-enabled: true` (open point 4 reversed) — the AC-5.3 deviation (i) documented above no longer holds: a query collection without an enabled search refuses a present keyword with 400 instead of binding it. AC-4.2 grows a repeated-`_sort` refusal. Invalid list parameters answer browsers with a friendly translated 400 HTML page; the machine problem+json contract is unchanged.

**Amended by feature 099 (ADR 0127 / spec 099).** AC-2.4 is implemented for a verified SPARQL source with `emission-order: true`: named member order is captured once in `ListPageGraph.memberOrder`, preserved by the cache, intersected with actual named page members and applied only to query-collection HTML and framed JSON-LD. Unlisted members keep their existing suffix order; absent, empty and over-ceiling carriers use the previous fallback. The default is false, no best-effort mode exists, and document lists, subject-bound collections, other RDF formats and embedded islands are unchanged. The QLever 0.7.0 evidence applies only to the tested version/dataset/query family; the auxiliary proxy transport remains unverified and no real source is enabled by this specification.

**Amended by emission B1 (2026-12-25, design analysis §2.1 / ADR 0127).** The feature 099 amendment paragraphs above state that document lists are unchanged and that the captured order is applied only to query-collection HTML and framed JSON-LD; emission B1 changes both for document lists. The capture gate now also admits `resourceType == "document"` on the `list` profile, and `DocumentEndpointHandler` applies the captured order through the same `CollectionEndpointHandler.memberOrderOf` intersection seam to the document-list HTML member list and the framed JSON-LD member array, so AC-2.4's emission-order rendering extends to document-list pages on a verified, opted-in source. The two HTML paths do not share one baseline: query-collection HTML keeps its existing deterministic URI-sort baseline with a stable captured prefix, while document-list HTML keeps its pre-existing `HtmlView`/Jena iteration baseline with no new baseline sort (stable captured prefix), so absent/empty-carrier output stays byte-identical; framed JSON-LD keeps model-iteration suffix order on both paths; other formats and descriptions are unchanged. This is a deliberate B1 reading, not a claim that all HTML paths already had the same baseline — the per-path baseline/suffix matrix is recorded in [ADR 0127](../../adr/0127-verified-emission-order-for-query-collections.md) and the [design analysis](../../analysis/05-architecture/emission-order-beyond-query-collections-design.md). Subject-bound collections, other RDF serialisations, embedded islands and a per-endpoint catalogue remain unbuilt; the opt-in default `false` and the per-source verification gate are unchanged.
