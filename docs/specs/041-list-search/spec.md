# Feature 041: Keyword search within paged lists (FR-HTML-05, remainder)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/041-list-search` (feature 041)

---

## Problem Statement

FR-HTML-05 asks that long lists stay usable for a visitor: the paged lists of ADR 0015 (feature 004, `_property` and `_inverse`) page through every member of a large property or of the incoming relations, ordered by IRI, but a visitor who looks for one specific member must page through all of them. The domain-level keyword search of feature 035 (FR-SRCH-01) searches across the whole data source through its full-text index; it does not help inside one list. The remainder of FR-HTML-05 is a keyword filter **within** a paged list: `?_property=co:element&_search=benzeen` answers the page of members whose label contains the keyword.

## Goals

- A **`_search` query parameter** on the paged lists of ADR 0015: `GET /doc/…?_property=co:element&_search=benzeen` (and `?_inverse=imjv:stof&_search=…`) filters the members **by their label, case-insensitive CONTAINS**, in the SPARQL list queries, **before the paging window** is applied, so page and has-more marker page over the same filtered set.
- The filter applies to the labels the list already shows (`rdfs:label`, `skos:prefLabel`, `dct:title`, in `nl`, `en` or without a language); a member matches when **one** of those labels contains the keyword, and a member without a label never matches a search.
- The keyword is **untrusted input**: it travels as the variable `search` of the `SpResource` and the SPARQL side binds it as a **plain string literal**, so the existing parameterized substitution (`ParameterizedSparqlString`) escapes it and a keyword cannot inject query syntax — the same substitution style the code already uses for literals.
- The keyword is part of the list's **canonical query string** (percent-encoded), so the `hydra:first`/`hydra:previous`/`hydra:next` pagination links, the format alternates and the `Link` headers keep it; it is part of the **cache key** profile string, so every keyword gets its own cache entry and entity tag.
- The **HTML list page renders a small search form** (method GET, input name `_search`) that preserves the list's own parameters (`_property`/`_inverse`) as hidden fields, shows the current keyword, and submits to the document URI; a submitted search starts at the first page (no `_page` field).
- **No new tenant configuration**: the parameter needs no setting; the search variants are shipped templates, chosen when the request carries a keyword.

## Non-Goals

- The bare `_inverse` **overview** (incoming predicates with counts): its members are predicates, not labelled resources, so it ignores `_search` and has no search variant.
- Full-text or store-specific search inside lists (that is feature 035's `SearchPort` across the data source); the list filter is a plain `CONTAINS` over `LCASE`, which every SPARQL 1.1 store supports.
- Searching descriptions or titles next to labels, highlighted matches, suggestions, or result counts.
- An empty result page: a keyword that matches no member leaves an empty page graph, which the repository reports as not found — the same 404 as an out-of-range page (the existing list contract of ADR 0015).
- Filtering the collection endpoint of feature 022 (unpaged `skos:member` lists) and the front-page blocks.

## User Stories

### Story 1: Filter a long list by keyword

**As a** visitor of a domain
**I want** to filter a long paged list by a keyword in the members' labels
**So that** I find the member I am looking for without paging through everything

**Acceptance criteria:**

- [ ] **AC-1.1** Given a `_property` list, when `GET /doc/…?_property=co:element&_search=benzeen`, then the answer is the hydra collection of the members whose label contains `benzeen`, case-insensitively, paged over the filtered set
- [ ] **AC-1.2** Given an `_inverse=imjv:stof` list, when the same request carries `_search`, then the referring resources are filtered by their label the same way
- [ ] **AC-1.3** Given a member without a label, then it never matches a search; without `_search` the list is unchanged
- [ ] **AC-1.4** Given a keyword that matches no member, then the answer is the 404 problem, like an out-of-range page

### Story 2: Keep the search through paging and formats

**As a** visitor paging through a filtered list
**I want** the pagination links and the format alternates to keep my keyword
**So that** I stay inside the filtered list when I turn the page or pick another format

**Acceptance criteria:**

- [ ] **AC-2.1** Given a filtered list with a next page, then `hydra:next` (and `hydra:first`/`hydra:previous`) carry the percent-encoded `_search` keyword
- [ ] **AC-2.2** Given a filtered list, then the format alternates and `Link` headers keep the `_search` parameter
- [ ] **AC-2.3** Given two requests with different keywords, then they have different cache entries and entity tags

### Story 3: Search from the HTML page

**As a** visitor reading the HTML list page
**I want** a small search form on the page
**So that** I can filter the list without building the URL by hand

**Acceptance criteria:**

- [ ] **AC-3.1** Given an HTML `_property` or `_inverse=<predicate>` list page, then it renders a form with `method="get"`, an input named `_search` holding the current keyword, and hidden fields for the list's own parameters
- [ ] **AC-3.2** Given a filtered HTML list page, then only the matching members are listed
- [ ] **AC-3.3** Given a plain description request with `_search` but no `_property`/`_inverse`, then the parameter is ignored and no form is rendered

### Story 4: Never inject query syntax

**As a** operator of a domain
**I want** the keyword to reach the store only as an escaped string literal
**So that** a crafted keyword cannot alter the list query

**Acceptance criteria:**

- [ ] **AC-4.1** Given a keyword containing quotes and query syntax, when the list query is built, then the keyword stays inside one string literal and the query still parses
- [ ] **AC-4.2** Given a blank `_search`, then it is no search at all (the plain list templates are chosen)

## Technical Design

- `ListRequest` (web adapter, `endpoint`): new last record component `String search` — the trimmed `_search` keyword, `null` when absent or blank; `isSearchable()` tells a `_property` or `_inverse=<predicate>` list from the bare overview. `query(int page)` appends `_search=` (percent-encoded with `URLEncoder`) between the list selector and `_page`, so `uri(documentUri, page)` — used by `HydraListPage` for the pagination links and by the handler for the alternates — keeps the keyword.
- `DocumentEndpointHandler`: puts the variable `search` into the `SpResource` (only for searchable lists), appends `:_search=<keyword>` to the cache-key profile string in `listProfileKey`, and fills the view keys `searchKeyword`, `listProperty`, `listInverse`, `listSearchable` in `htmlResponse`.
- `ListQueries` (out-adapter, `service`): `SEARCH_VARIABLE = "search"`; search variants `PROPERTY_PAGE_SEARCH`, `PROPERTY_HAS_MORE_SEARCH`, `INVERSE_PAGE_SEARCH`, `INVERSE_HAS_MORE_SEARCH` next to the plain templates, with the shared fragment `labelSearchFilter(memberVariable)`: `?member ?labelPredicate ?label . FILTER(?labelPredicate IN (rdfs:label, skos:prefLabel, dct:title)) FILTER(LANG(?label) IN ("nl", "en", "")) FILTER(CONTAINS(LCASE(?label), ?search))`, placed **inside the member-selection subquery, before `ORDER BY`/`LIMIT`/`OFFSET`**. The has-more variants select `DISTINCT ?extra` over the same filter, so a member with several matching labels cannot distort the offset. `queriesFor(variables)` chooses the search variants when `search` is present and non-blank; the overview keeps its single template. The plain templates are byte-identical to before.
- `SparqlEndpointRepository.variableTerm`: the `search` variable becomes a **plain literal** (`ResourceFactory.createPlainLiteral`) instead of an IRI resource, so `ParameterizedSparqlString` substitutes it as an escaped SPARQL string literal — injection-safe by construction.
- `HtmlView`: declares the form keys empty (`searchKeyword`, `listProperty`, `listInverse`, `listSearchable`) so every template can rely on them; `description.html` renders the form inside the list section, guarded by `listSearchable`, with hidden `_property`/`_inverse` inputs and the `_search` input.
- No `TenantConfiguration`/`TenantProperties` change: nothing to configure.

## Test Strategy

- `ListQueriesTest` (out-adapter): the search variants contain `FILTER(CONTAINS(LCASE(?label), ?search))` before the paging window and parse as ARQ with the keyword bound; `queriesFor` chooses them (blank keyword and bare overview do not); a malicious keyword (`x" . ?s ?p ?o . #`) stays inside one escaped literal and the query still parses; **executed against an in-memory ARQ dataset**, the page query constructs only the matching members (case-insensitive, unlabelled members excluded, labels emitted) and the has-more query finds the N+1th row of the filtered set exactly.
- `SparqlEndpointRepositoryTest`: the `search` variable is bound as a plain literal with the keyword as its lexical form, and the search templates parse once the bindings are substituted.
- `ListSearchIntegrationTest` (web adapter, MockMvc, stub use case that filters like the store): the keyword travels as the `search` variable; the collection URI carries it percent-encoded; case-insensitive matching; the pagination links keep it; an inverse list filters too; a search without matches is the 404 problem; the HTML page contains the form (method GET, hidden `_property`, input `_search` with the current keyword) and only the filtered members; the embedded JSON-LD keeps the keyword in `hydra:next`; `_search` without list parameters is a plain description request.
- Existing tests keep passing unchanged: the plain list templates are untouched and `ListRequest`'s new component is appended at the end, with every canonical-constructor call site passing one more `null`.
