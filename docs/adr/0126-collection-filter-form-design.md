# 0126. The query collection page offers an HTML filter/sort form; list-parameter refusals answer a friendly HTML error page to browsers and the unchanged problem+json to machines

- **Status:** Accepted (implemented in feature 098, branch `feature/098-collection-filter-form`; base `ec43262`)
- **Date:** 2026-12-24

## Context

[ADR 0115](0115-collection-filter-and-sort-design.md) (feature 087) delivered filtering and sorting
on a query collection as **parameters** — `_filter.<name>`, `_sort`, `_search` — valid on every
format, and left its open point 1, **an HTML filter/sort form on the collection page**, for a later
phase. That phase is this ADR. Three gaps in the feature 087 behaviour forced decisions, and the
product owner settled all of them on 2026-12-24:

1. **A repeated `_sort` was silently accepted** — `ListRequest.ofQueryCollection` used
   `request.getParameter("_sort")`, which returns the first value, with no `getParameterValues`
   check (unlike `_filter.<name>`). A client sending `_sort=date&_sort=label` got the first sort
   without any error.
2. **`_search` passed through unconditionally** on every query collection — the spec 087 resolution
   of ADR 0115 open point 4, which the product owner has now **reversed**: search must require an
   explicitly enabled search filter, so queries that ignore `?search` do not fill the cache with
   keyword variants and a silently dropped keyword cannot mislead the client.
3. **Invalid list parameters answered `400 application/problem+json` with a technical English
   detail even to a browser** — `ContentNegotiationProblemHandler` never negotiated HTML, unlike
   `ProblemDetailAdvice`, which uses `HtmlErrorPages.prefersHtml`.

Two parallel tracks bound the edit surface. The completed direct-handler URI track
(`fix/client-uri-validation-400`) owns the edits to `CollectionEndpointHandler.queryResource` and
`toSpResource` and to ADR 0115/spec 087 themselves; the data-source-order track owns emission-order
rendering (`HydraListPage`, `DescriptionCache`, the graph/mapper/repository chain). This ADR
therefore keeps `queryResource` and `toSpResource` untouched, implements the search gate entirely
in `ListRequest.ofQueryCollection`, does not edit ADR 0115 or spec 087 (exact proposed amendments
for the integrator are recorded below), and makes no assumption about within-page member order.

## Decision

1. **An HTML filter/sort form on the query collection page, plain GET and no JavaScript**
   (NFR-UI-04). A `collection` endpoint with a configured `query` and a `filter-sort` group renders
   a **Filter and sort** section above the members list; each capability appears only when
   configured: the filter inputs iff `filters` is non-empty, the sort selector iff `sorts` is
   non-empty, the keyword input iff `search-enabled` is true. Subject-bound collections and query
   collections without the group render **no form**. The form is one `<form method="get">` whose
   action is the suffix-stripped document URI without query string (form-action self, the same
   action the document search form of feature 041 uses); its fields **are** the canonical list
   parameters (`_filter.<name>`, `_sort`, `_search`), so no hidden inputs are needed and the
   address bar, the Hydra links, the format alternates, `Content-Location`, the `Link` headers and
   the cache key keep working exactly as for hand-crafted URLs. A submit carries no `_page`, so any
   change restarts at page 1. There is no client-side validation; the server's lexical checks are
   the contract, and `type="number"`/`type="date"`/`type="search"` are progressive hints only.
2. **Accessible, explicit labels** (WCAG 2.1 AA, NFR-UI-02; ADR 0117 structure). Every control has
   an explicit `<label for="…">`; ids are `filter-<name>`, `sort`, `search` (the validator's name
   pattern `[A-Za-z][A-Za-z0-9_-]*` is id-safe). The section carries an `<h2
   id="filter-sort-heading">` and the form `aria-labelledby="filter-sort-heading"`. The sort
   **direction is conveyed in the option text** (e.g. "Datum (aflopend)" / "Datum (oplopend)"),
   not by the value alone. Current values prefill the controls: the raw filter values, the
   effective sort (`list.sort()` — the requested name or the applied default) and the keyword.
3. **A repeated `_sort` is refused** with 400 — multi-field sort remains a non-goal. The check sits
   in the named, individually tested method `ListRequest.checkSingleValue`, the same seam a later
   multi-value/multi-field feature would relax (see Consequences).
4. **Search is gated on an explicitly enabled search filter.** New optional configuration flag
   `search-enabled` (default `false`), appended at the END of `FilterSortProperties` and
   `FilterSortConfiguration` per the insertion-position rule. `_search` is parsed only when the
   endpoint enables it; a present, non-blank keyword on an endpoint without an enabled search
   answers **400** (a blank keyword means absent, as on every list). This **reverses** the spec 087
   resolution of ADR 0115 open point 4 and invalidates the two feature 087 pins
   `theSearchKeywordPassesThroughWheneverPresent` and
   `theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort`, which feature 098 rewrote
   to the gated semantics. The gating lives entirely in `ListRequest.ofQueryCollection`, so
   `queryResource` needs no edit: with no keyword parsed, its existing `list.search() != null`
   guard skips the variable. Subject-bound collections are untouched — `_search` is ignored there
   exactly as today. A group carrying **only** `search-enabled` is allowed (`isEmpty()` semantics
   updated accordingly).
5. **Friendly errors use a separate translated 400 HTML error page, not inline form errors.** New
   `InvalidListParameterException extends InvalidRequestException` (REST `model/exception`),
   carrying a `Reason` enum (`UNKNOWN_FILTER`, `UNKNOWN_SORT`, `REPEATED_FILTER`, `REPEATED_SORT`,
   `INVALID_FILTER_VALUE`, `NOT_CONFIGURED`, `SEARCH_NOT_ENABLED`, `UNKNOWN_PREFIX`) and the same
   technical detail message feature 087 threw. It is thrown from `ListRequest.ofQueryCollection`
   and from `CollectionEndpointHandler.rejectFilterSortParameters` / `expandIriFilterValue`.
   `ContentNegotiationProblemHandler` gains a handler **for the subtype in the same advice** —
   Spring compares exception specificity only within one advice, so the deterministic advice
   routing the unknown-document investigation fixed is untouched:
   - non-HTML clients → **unchanged** `400 application/problem+json`, type `invalid-request`,
     technical detail (the subtype *is* an `InvalidRequestException`; every feature 087 machine
     contract and AC-4.x test is preserved);
   - HTML-preferring clients (`HtmlErrorPages.prefersHtml`) → **400 `text/html`** via
     `HtmlErrorPages.renderWithInterfaceText` (new overload) with the friendly, page-language
     interface text of the reason plus the request id. Status stays 400 in both branches.

   The existing `handleInvalidRequest` for the plain type is **unchanged** — a bad `_page` etc.
   keeps today's problem+json answer. Re-rendering the collection page with inline field errors was
   considered and declined: it conflicts with AC-4.4 (no query runs for invalid parameters),
   invents cache semantics for an error page, and enlarges the edit surface.
6. **Field labels come from configuration, not from InterfaceTexts** (they are tenant-specific).
   Each configured filter and sort carries an optional single-string human-readable **`label`** in
   the YAML, appended at the END of `FilterProperties`/`SortProperties` and
   `FilterConfiguration`/`SortConfiguration`; a blank label counts as absent, and the fallback is
   the technical parameter name. **Multilingual per-field labels are deferred** — they would be a
   new configuration pattern. The form's own fixed texts (heading, Apply, Sort by, Default order,
   the direction words, the friendly error messages) are new `InterfaceTexts` keys in the base and
   `nl` bundles (`fr`/`de` fall back per key per the existing parent-chain rule); the search input
   reuses the existing `listSearch.label`. The friendly messages are deliberately **generic** — no
   client values embedded, so nothing is reflected into the HTML; the technical detail with names
   stays in the problem+json answer for machines. An unknown prefix in an `iri` filter value
   (`UNKNOWN_PREFIX`) is presented with the invalid-value text.
7. **CSP.** The collection HTML response's hardcoded header gains **`form-action 'self'`**
   (`default-src 'self'; script-src 'unsafe-inline'; form-action 'self'`) — `form-action` does not
   fall back to `default-src`, and the form action is the same-origin document URI. Harmless on
   collection pages without a form; a strictness improvement aligned with NFR-UI-03. The form adds
   no inline script and no inline style. **Coordination:** the `feature/map-stylesheet-csp` branch
   touches CSP strings for document pages; this change is confined to the collection handler's own
   header and was flagged to that track.
8. **Records and call sites.** Append-only per the insertion-position rule: `searchEnabled` at the
   END of `FilterSortProperties`/`FilterSortConfiguration`, `label` at the END of
   `FilterProperties`/`SortProperties`/`FilterConfiguration`/`SortConfiguration`;
   `ApplicationConfig.filterSortOf` maps them; every canonical-constructor call site repo-wide
   gained the trailing arguments (18 web-adapter sites in `ListRequestTest` and
   `QueryCollectionFilterSortIntegrationTest`, 29 bootstrap sites in `ConfigurationValidatorTest`
   plus its helper, 5 in `ApplicationConfigFilterSortTest`, and the mapping in `ApplicationConfig`).

## Consequences

- **Recorded future seams (not implemented here):** a later multi-value filter or multi-field sort
  feature relaxes exactly the repeated-parameter checks, isolated in `ListRequest.checkSingleValue`
  — a single-point change. `ListRequest.filters` is `Map<String, String>`; multi-value filters
  would change that component's *type*, which the append-only insertion-position rule does not
  cover — a deliberate future breaking point, flagged here rather than pre-engineered. The
  canonical string's `TreeMap` single-value rendering in `ListRequest.query(int)` is the seam to
  extend then. The template iterates exposed lists and never assembles query strings, so a later
  multi-value UI adds inputs with the same name and a later multi-field UI reuses the
  direction-encoded option atoms (`-name`).
- **Emission order (owned by the parallel data-source-order track).** The form makes no assumption
  about within-page member order and adds no "sorted" labelling of the on-page list. Honest UX
  consequence, flagged to the product owner: today a sort is visible only in the **paged sequence**
  (which members fall on which page), not within the rendered page — the AC-2.4 open cell of ADR
  0115/spec 087. When the order-preserving-graph follow-up lands, the form needs no change.
- **Not implemented (held as non-goals):** multi-field sort, multi-value filters, datatypes beyond
  `string`/`integer`/`date`/`iri`, match types beyond equality, startup query validation against
  the declared variables, and emission-order rendering.
- **The sort selector is prefilled with the applied default** on a bare request (per the design's
  "prefilled with `list.sort()`"), so submitting the unchanged form sends the default explicitly —
  the canonical result is identical either way.
- **`?lang=` is not preserved across a submit** — consistent with `description.html` today; a
  hidden `lang` input is a recorded option, not part of this design.
- Every filter/sort/search combination keeps its own cache entry and entity tag (ADR 0115); the
  form adds no new cache semantics.

## Proposed amendments to ADR 0115 and spec 087 (for the integrator)

The completed URI track owns the edits to `docs/adr/0115-collection-filter-and-sort-design.md` and
`docs/specs/087-collection-filter-sort/spec.md`; feature 098 deliberately did not edit them. The
exact amendments the integrator should apply:

**ADR 0115** — under "Open points for the product owner":

> 1. **An HTML filter/sort form** on the collection page — **resolved by ADR 0126** (feature 098):
>    a plain-GET, no-JavaScript form with explicit labels, current-value prefilling, page-1 reset
>    and the canonical parameters as field names.
> 4. **Gating `_search` on query collections** — **resolved by ADR 0126** (feature 098), reversing
>    the spec 087 resolution: `_search` is parsed only when the endpoint's `filter-sort` group
>    sets `search-enabled: true` (default `false`); a present, non-blank keyword otherwise answers
>    400. The feature 087 pins `theSearchKeywordPassesThroughWheneverPresent` and
>    `theSearchKeywordGetsItsOwnCacheEntriesOnAnEndpointWithoutFilterSort` were rewritten to the
>    gated semantics.

**ADR 0115** — append to the implementation note:

> **Amended by feature 098 (ADR 0126).** A repeated `_sort` is now refused with 400 (previously the
> first value silently won); invalid list parameters answer an HTML-preferring client with a
> friendly, translated 400 error page via the new `InvalidListParameterException` subtype handled
> in the same `ContentNegotiationProblemHandler` advice — the machine answer is unchanged; the
> collection HTML response's CSP gains `form-action 'self'`.

**Spec 087** — under "Non-Goals", remove "an HTML filter/sort form" from the open-points list and
append to the implementation note:

> **Amended by feature 098 (ADR 0126 / spec 098).** The HTML filter/sort form (open point 1) is
> implemented; `_search` on a query collection now requires `search-enabled: true` (open point 4
> reversed) — the AC-5.3 deviation (i) documented above no longer holds: a query collection without
> an enabled search refuses a present keyword with 400 instead of binding it. AC-4.2 grows a
> repeated-`_sort` refusal. Invalid list parameters answer browsers with a friendly translated 400
> HTML page; the machine problem+json contract is unchanged.

## Implementation note (feature 098)

Implemented on branch `feature/098-collection-filter-form` (base `ec43262`). New files:
`InvalidListParameterException`, `docs/adr/0126-collection-filter-form-design.md`,
`docs/specs/098-collection-filter-form/spec.md`. Edited: `ListRequest`,
`CollectionEndpointHandler` (form model, CSP and error regions only — `queryResource` and
`toSpResource` untouched), `ContentNegotiationProblemHandler`, `HtmlErrorPages`, `InterfaceTexts`,
`collection.html`, the six configuration records, `ApplicationConfig`, `interface-texts.properties`
and `interface-texts_nl.properties`, and the test files `ListRequestTest`,
`QueryCollectionFilterSortIntegrationTest`, `HtmlStructureAsserts` (new `assertFormLabels`),
`ConfigurationValidatorTest`, `ApplicationConfigFilterSortTest`.

**Red-first evidence.** Eight behavioural tests were run against the pre-fix code (base `ec43262`
with only the new tests added; they compile against the pre-fix API) and all eight failed with the
predicted modes while all 46 pre-existing tests in the two classes passed: `ListRequestTest`
`aRepeatedSortIsRefused`, `aRepeatedSortWithTheSameValueIsStillRefused`,
`aSearchKeywordOnAnEndpointWithoutFilterSortIsRefused` ("Expecting code to raise a throwable");
`QueryCollectionFilterSortIntegrationTest` `aRepeatedSortAnswers400ForABrowser` and
`aRepeatedSortStillAnswersTheProblemJsonForAMachineClient` ("Status expected:<400> but was:<200>"
— the strongest case, silently accepted pre-fix), `anUnknownSortAnswersAFriendlyHtmlErrorForABrowser`
("Content type [application/problem+json] is not compatible with [text/html]"),
`theHtmlPageRendersTheFilterSortForm` (no `<form>` in the page) and
`theHtmlPageWithTheFormSendsFormActionSelf` (header lacked `form-action`). Tests referencing the
new record components or the new subtype are compile-level red on the pre-fix code — red by
construction, labelled honestly; the form-absence and machine-contract tests are pins that passed
vacuously or genuinely pre-fix, labelled as such in spec 098.

**Documentation accuracy (corrected during implementation).** The design report claimed that pages
without the group render "byte-identical to before". Verified empirically during implementation:
they render **no form section**, but their HTML differs from before feature 098 by the whitespace
lines of the conditionally removed `th:if` section (two whitespace-only lines) — Thymeleaf removes
the element node, not the sibling whitespace text nodes. No test pins exact page bytes (all
assertions are substring/structure based), which is why the full build stays green. The code
comments and this ADR state the accurate behaviour; the design report's stronger wording is
corrected here rather than repeated.

Verified with `mvn -s /tmp/maven-settings-central.xml -Dmaven.legacyLocalRepo=true verify` on Java
21 — the full 17-module reactor: **1417 tests, 0 failures, 0 errors, 16 skipped** (REST adapter
649, bootstrap 318, sparqlendpoint 63, Trino 76 (6 skipped), JSON 101, XML 50, CSV 46, PostgreSQL
44 (1 skipped), filereader 39, Application 28, Model 3; Virtuoso and Elasticsearch have no tests) —
and `mkdocs build --strict` (clean). New tests: 43 (REST 37: `ListRequestTest` 21→34,
`QueryCollectionFilterSortIntegrationTest` 25→49, of which 2 are the rewritten `_search` pins;
bootstrap 6: `ConfigurationValidatorTest` 112→116, `ApplicationConfigFilterSortTest` 3→5).
