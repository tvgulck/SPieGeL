# Feature 098: HTML filter/sort form on the query collection page, with friendly HTML errors for browsers (ADR 0126)

**Status:** Draft (per repository convention; see the implementation note at the end)
**Created:** 2026-12-24
**Branch:** `feature/098-collection-filter-form` (feature 098)

---

## Problem Statement

[ADR 0115](../../adr/0115-collection-filter-and-sort-design.md) (feature 087) delivered filtering
and sorting on a query collection as **parameters** on every format, and left open point 1 — **an
HTML filter/sort form on the collection page** — for a later phase. A visitor today must hand-craft
`_filter.<name>`/`_sort`/`_search` URLs; a browser that mistypes one gets a raw
`application/problem+json` with a technical English detail. The product owner settled the open
decisions on 2026-12-24: a repeated sort is refused; unsupported filter/sort gets a friendly
message; search requires an explicit `search-enabled`; a disabled-search keyword present means 400
friendly HTML for browsers and the unchanged problem+json for machines; friendly errors use a
separate translated 400 HTML error page, not inline form errors; an optional single-string
human-readable `label` in YAML is appended at the END of the filter/sort records with a
technical-name fallback, multilingual labels deferred. [ADR 0126](../../adr/0126-collection-filter-form-design.md)
records the design; this spec makes it implementation-ready.

Two parallel tracks bound the scope: the completed direct-handler URI track owns the edits to
`CollectionEndpointHandler.queryResource`/`toSpResource` and to ADR 0115/spec 087 themselves; the
data-source-order track owns emission-order rendering. This feature keeps `queryResource` and
`toSpResource` untouched, does not edit ADR 0115 or spec 087 (exact proposed amendments are
recorded in ADR 0126 for the integrator), and does not touch `HydraListPage`, `DescriptionCache` or
the graph/mapper/repository files.

## Goals

- A query collection (a `collection` endpoint with a configured `query`) whose `filter-sort` group
  is configured renders an HTML **filter/sort form** above the members list: one input per
  configured filter, a sort selector offering each configured sort in both directions plus "Default
  order", and a keyword input iff `search-enabled` is true. Subject-bound collections and query
  collections without the group render **no form**.
- The form is a **plain GET form, no JavaScript** (NFR-UI-04): its action is the suffix-stripped
  document URI, its fields are the canonical list parameters themselves (no hidden inputs), a
  submit carries no `_page` (any change restarts at page 1), and the current values prefill the
  controls.
- **Accessible explicit labels** (WCAG 2.1 AA, NFR-UI-02): every control has a `<label for="…">`;
  the sort direction is conveyed in the option text; the section and form carry their accessible
  name via `aria-labelledby`.
- A **repeated `_sort` answers 400** (multi-field sort stays a non-goal); an unsupported filter or
  sort keeps its 400.
- **Search is gated on `search-enabled`** (new, default `false`, appended at the END of the
  filter-sort records): a present, non-blank `_search` on an endpoint without an enabled search
  answers 400; a blank keyword means absent.
- **Friendly errors:** an HTML-preferring client gets a **separate translated 400 HTML error page**
  with the page-language interface text of the refusal reason plus the request id; a machine client
  gets the **unchanged** `400 application/problem+json` with the technical detail — via a new
  `InvalidListParameterException` subtype handled in the **same** `ContentNegotiationProblemHandler`
  advice.
- **Optional single-string `label`** on each configured filter/sort (appended at the END of the
  records), with the technical-name fallback; multilingual labels deferred.
- The collection HTML response's CSP gains **`form-action 'self'`**.

## Non-Goals

- Multi-field sort (`_sort=date,-label`), multi-value filters, datatypes beyond
  `string`/`integer`/`date`/`iri`, match types beyond equality, startup query validation against
  the declared variables, and emission-order rendering (owned by the parallel data-source-order
  track) — ADR 0115 open points 2, 3, 5 and the AC-2.4 open cell.
- Multilingual per-field labels (a new configuration pattern, deferred).
- Inline form errors on a re-rendered collection page (declined: conflicts with AC-4.4 of spec 087
  and invents cache semantics for an error page).
- Edits to ADR 0115 or spec 087 (owned by the completed URI track; exact proposed amendments are
  recorded in ADR 0126), and edits to `queryResource`, `toSpResource`, `HydraListPage`,
  `DescriptionCache` or the graph/mapper/repository files.
- Preserving `?lang=` across a form submit (consistent with `description.html` today; a hidden
  `lang` input is a recorded option).

## User Stories

### Story 1: Filter and sort a query collection from the HTML page

**As a** visitor of the domain
**I want** a form on the collection page to filter and sort the list
**So that** I do not have to hand-craft query parameters

**Acceptance criteria:**

- [ ] **AC-1.1** Given a query collection with a `filter-sort` group, when the page is requested as
  HTML, then a **Filter and sort** section renders above the members list with one input per
  configured filter, a sort selector and — iff `search-enabled` — a keyword input
- [ ] **AC-1.2** The form is a plain `method="get"` form whose action is the suffix-stripped
  document URI without query string; its fields are named `_filter.<name>`, `_sort` and `_search`;
  no hidden inputs and no `_page` field are present
- [ ] **AC-1.3** The controls are prefilled with the current values: the raw filter values, the
  effective sort (the requested name or the applied default) and the keyword
- [ ] **AC-1.4** The sort selector offers the empty value ("Default order") plus `<name>` and
  `-<name>` per configured sort, with the direction conveyed in the option text
- [ ] **AC-1.5** A subject-bound collection and a query collection without `filter-sort` render no
  form

### Story 2: Accessible labels and page-language texts

**As a** visitor using assistive technology
**I want** every form control to have an explicit label and the page texts in my language
**So that** I can understand and operate the form

**Acceptance criteria:**

- [ ] **AC-2.1** Every `input`/`select` control has an associated `<label for="…">` (ids
  `filter-<name>`, `sort`, `search`); the form carries `aria-labelledby="filter-sort-heading"`
- [ ] **AC-2.2** The form's fixed texts (heading, Apply, Sort by, Default order, direction words)
  are interface texts of the negotiated page language (base + `nl` bundles; `fr`/`de` fall back per
  key)
- [ ] **AC-2.3** A configured filter/sort shows its optional single-string `label`; without one, the
  technical parameter name is the fallback
- [ ] **AC-2.4** The page passes the shared structural accessibility assertions
  (`HtmlStructureAsserts.assertAccessiblePage`) and the new `assertFormLabels`

### Story 3: Strict, friendly validation

**As a** visitor who mistypes a parameter
**I want** a clear, friendly error in my language
**So that** I notice my mistake instead of reading an unfiltered list

**Acceptance criteria:**

- [ ] **AC-3.1** A repeated `_sort` answers 400 (previously the first value silently won); a
  repeated `_filter.<name>` keeps its 400
- [ ] **AC-3.2** An unknown filter/sort name, a lexically invalid value, a list parameter on an
  endpoint without the group, and a `_search` keyword on an endpoint without an enabled search each
  answer 400 before any query runs
- [ ] **AC-3.3** An HTML-preferring client gets a **400 `text/html`** error page with the friendly,
  page-language interface text of the refusal reason plus the request id; the messages embed no
  client values
- [ ] **AC-3.4** A machine client gets the **unchanged** `400 application/problem+json` of type
  `invalid-request` with the technical detail — the subtype is an `InvalidRequestException`
- [ ] **AC-3.5** A bad `_page` and every other plain `InvalidRequestException` keep today's
  problem+json answer for all clients

### Story 4: Configure the form per endpoint

**As a** publisher of the domain
**I want** to declare `search-enabled` and the field labels in the YAML configuration
**So that** my domain gets the form it needs without a code change (FR-EP-01, FR-RA-02)

**Acceptance criteria:**

- [ ] **AC-4.1** `search-enabled` (default `false`) and the optional `label` are appended at the END
  of the filter-sort records per the insertion-position rule and mapped through
  `ApplicationConfig.filterSortOf`
- [ ] **AC-4.2** The validator's group gating is unchanged: `filter-sort` (with or without
  `search-enabled`) is accepted only on a query collection; a group carrying only `search-enabled`
  is allowed; a blank label counts as absent
- [ ] **AC-4.3** The collection HTML response carries `Content-Security-Policy: default-src 'self';
  script-src 'unsafe-inline'; form-action 'self'`

## Technical Design

### Configuration shape (append-only)

```yaml
filter-sort:
  filters:
    year:
      variable: year
      datatype: integer
      label: Jaar                # NEW, optional single string; fallback = the parameter name
  sorts:
    date:
      variable: date
      direction: desc
      label: Datum               # NEW, optional
  default-sort: date
  search-enabled: true           # NEW, default false; appended at the END of the group
```

`FilterSortProperties`/`FilterSortConfiguration` gain `boolean searchEnabled` at the END;
`FilterProperties`/`SortProperties` and `FilterConfiguration`/`SortConfiguration` gain `String
label` at the END (blank normalised to `null` in the compact constructors).
`FilterSortConfiguration.isEmpty()` now also requires `!searchEnabled`. Every canonical-constructor
call site repo-wide gained the trailing arguments.

### Request parsing (`ListRequest.ofQueryCollection`)

- New `checkSingleValue(request, name, reason)` refuses a repeated `_filter.<name>` (feature 087)
  and `_sort` (new) — the named seam a later multi-value/multi-field feature relaxes.
- New `searchOfQueryCollection(request, filterSort)` parses `_search` only when `search-enabled` is
  true; a present, non-blank keyword otherwise throws `InvalidListParameterException`
  (`SEARCH_NOT_ENABLED`). The gate lives entirely here, so `queryResource` needs no edit.
- Every list-parameter refusal throws `InvalidListParameterException` (new subtype of
  `InvalidRequestException`) with a `Reason`: `UNKNOWN_FILTER`, `UNKNOWN_SORT`, `REPEATED_FILTER`,
  `REPEATED_SORT`, `INVALID_FILTER_VALUE`, `NOT_CONFIGURED`, `SEARCH_NOT_ENABLED`, `UNKNOWN_PREFIX`.
  `CollectionEndpointHandler.rejectFilterSortParameters` and `expandIriFilterValue` throw the
  subtype too. The technical detail messages are unchanged.

### Error presentation (`ContentNegotiationProblemHandler`, same advice)

- New `@ExceptionHandler(InvalidListParameterException.class)`: non-HTML clients get the unchanged
  400 problem+json; HTML-preferring clients (`HtmlErrorPages.prefersHtml`) get a 400 `text/html`
  page via the new `HtmlErrorPages.renderWithInterfaceText` overload, which resolves the reason's
  interface-text key in the negotiated page language. The advice gains a constructor-injected
  `SpringTemplateEngine` (the same pattern as `ProblemDetailAdvice`). Spring compares exception
  specificity only within one advice, so the deterministic cross-advice routing is untouched; the
  plain `handleInvalidRequest` is unchanged.
- Reason → text key: `UNKNOWN_FILTER`→`listError.unknownFilter`, `UNKNOWN_SORT`→`listError.unknownSort`,
  `REPEATED_FILTER`→`listError.repeatedFilter`, `REPEATED_SORT`→`listError.repeatedSort`,
  `INVALID_FILTER_VALUE` and `UNKNOWN_PREFIX`→`listError.invalidValue`,
  `NOT_CONFIGURED`→`listError.notConfigured`, `SEARCH_NOT_ENABLED`→`listError.searchNotEnabled`.

### Form model and template

- `CollectionEndpointHandler.htmlResponse` gains trailing `ListRequest list` and `String
  documentUri` parameters (both `null` for a subject-bound collection); `collectionView` puts
  `filterSortForm` on the view — `null` when no form renders. The new private
  `filterSortFormOf(list, documentUri, pageLang)` builds the model: `action`, `heading`,
  `applyLabel`, `filters` (id/name/label/type/value per configured filter, sorted by name),
  `sort` (id/name/label/options with `selected`) or `null`, `search` (id/name/label/value) or
  `null`. Input types per datatype: `integer`→`number`, `date`→`date`, else `text`.
- `templates/collection.html` renders the section only when `filterSortForm != null`, above the
  members list; the template only iterates the exposed lists and never assembles query strings.
- The CSP header of the collection HTML response gains `form-action 'self'`.

### Interface texts

New keys (constants in `InterfaceTexts`; base + `nl` bundles mandatory): `filterSort.heading`,
`filterSort.apply`, `filterSort.sortLabel`, `filterSort.defaultOrder`,
`sortDirection.ascending`, `sortDirection.descending`, `listError.unknownFilter`,
`listError.unknownSort`, `listError.repeatedFilter`, `listError.repeatedSort`,
`listError.invalidValue`, `listError.notConfigured`, `listError.searchNotEnabled`. The search input
reuses `listSearch.label`.

## Test Strategy

- `ListRequestTest`: repeated-sort refusal (two cases), the search gate (refused when disabled or
  absent group, parsed when enabled, blank absent), and the subtype + reason of every refusal.
- `QueryCollectionFilterSortIntegrationTest` (MockMvc + stub `GetResourceUseCase`; fixtures:
  emissions with labels + search enabled, plain without the group, nosearch with the group but
  search disabled, subject-bound): form presence/absence, canonical fields and no `_page`, form
  action, prefilling, sort options and direction texts, label fallback, input types, search-input
  gating, page-language rendering, `assertAccessiblePage` + `assertFormLabels`, the CSP
  `form-action 'self'`, friendly HTML versus machine problem+json for every refusal reason, and the
  rewritten `_search` pins.
- `ConfigurationValidatorTest`: `search-enabled` and label pins (mostly preservation — labelled
  honestly).
- `ApplicationConfigFilterSortTest`: mapping pins for `searchEnabled` and the labels.
- Red-first honesty: eight behavioural tests were run red against the pre-fix code (exact failure
  modes recorded in ADR 0126); tests referencing new components are compile-level red by
  construction; form-absence and machine-contract tests are pins, labelled as such.

## Implementation note (feature 098)

Implemented on branch `feature/098-collection-filter-form` (base `ec43262`). The two reversed
feature 087 `_search` pins were rewritten to the gated semantics
(`theSearchKeywordPassesThroughOnlyWhenSearchIsEnabled`,
`theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithSearchEnabled`); the change is a deliberate
amendment of ADR 0115 open point 4 / spec 087 AC-5.3 deviation (i), with the exact proposed
amendments to ADR 0115 and spec 087 recorded in ADR 0126 for the integrator (the completed URI
track owns those files). Verified with `mvn -s /tmp/maven-settings-central.xml
-Dmaven.legacyLocalRepo=true verify` on Java 21 — the full 17-module reactor: **1417 tests, 0
failures, 0 errors, 16 skipped** (REST adapter 649, bootstrap 318, sparqlendpoint 63, Trino 76 (6
skipped), JSON 101, XML 50, CSV 46, PostgreSQL 44 (1 skipped), filereader 39, Application 28, Model
3; Virtuoso and Elasticsearch have no tests) — and `mkdocs build --strict` (clean). New tests: 43
(REST 37, bootstrap 6); the red-first evidence is recorded in ADR 0126 and in the feature report
(`/tmp/collection-filter-form-implementation.md`).
