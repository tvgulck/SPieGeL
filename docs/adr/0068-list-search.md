# 0068. Keyword search within paged lists is a `_search` parameter, filtered in the list queries before paging

- **Status:** Accepted (implemented in feature 041, branch `feature/041-list-search`)
- **Date:** 2026-12-23

## Context

FR-HTML-05 requires that long lists stay usable. The paged lists of ADR 0015 answer `?_property=…` and `?_inverse=…` with one page of members ordered by IRI, but a visitor who looks for one member must page through all of them. The keyword search of feature 035 (FR-SRCH-01, ADR 0062) searches across the whole data source through its full-text index behind a port; it does not filter one list. The remainder of FR-HTML-05 is a keyword filter within a paged list. The keyword is untrusted input that must never reach a query unescaped, and the filter must compose with paging: the page and the has-more marker must page over the same filtered set, or the pagination links lie.

## Decision

- A paged list answers an optional **`_search` keyword parameter**: `GET /doc/…?_property=co:element&_search=benzeen` filters the members **by their label, case-insensitive `CONTAINS`**, in the SPARQL list queries. A member matches when one of the labels the list already shows (`rdfs:label`, `skos:prefLabel`, `dct:title`, in `nl`, `en` or without a language) contains the keyword; a member without a label never matches. Without `_search` (or with a blank one) the list is unchanged.
- The filter stands **inside the member-selection subquery, before the paging window**: `ListQueries` ships search variants of the property and inverse page and has-more templates next to the plain ones, with the shared fragment `FILTER(CONTAINS(LCASE(?label), ?search))` over the label predicates. `queriesFor` chooses the variants when the resource carries a non-blank `search` variable; the plain templates stay byte-identical. The has-more variants select `DISTINCT ?extra` over the same filter, so a member with several matching labels cannot distort the offset and the marker pages over exactly the filtered set the page pages over.
- The keyword travels as the variable **`search`** of the `SpResource`, and `SparqlEndpointRepository` binds it as a **plain string literal**, so the existing parameterized substitution (`ParameterizedSparqlString`) escapes it as a SPARQL string literal — the same substitution style the code already uses for literals. A keyword cannot inject query syntax by construction; no separate escaping code is needed.
- The keyword is part of the list's **canonical query string** (percent-encoded, because it holds arbitrary text), so the `hydra:first`/`hydra:previous`/`hydra:next` links, the format alternates and the `Link` headers keep it, and part of the **cache-key profile string**, so every keyword gets its own cache entry and entity tag.
- The **HTML list page renders a small search form** (method GET, input name `_search`, the current keyword as its value) with the list's own parameters as hidden fields, submitting to the document URI; a submitted search starts at the first page. The bare `_inverse` overview lists predicates, not labelled members, so it ignores `_search` and renders no form.
- A keyword that matches no member leaves an empty page graph, which the repository reports as not found: the **404 problem**, the same answer as an out-of-range page — the existing list contract is kept rather than inventing an empty-collection answer for search only.
- **No new tenant configuration**: the search variants are shipped templates chosen per request; there is nothing to turn on or tune.

## Consequences

- A visitor filters a long list by keyword without leaving the list, and the pagination links, alternates and cache keep the keyword, so paging and format switching stay inside the filtered set.
- The filter is plain SPARQL 1.1 (`CONTAINS` over `LCASE`), so every store runs it without a full-text index; store-specific full-text search inside lists remains feature 035's port across the data source, not a list concern.
- The keyword is untrusted input, but it reaches the store only as an escaped string literal through the same parameterized substitution as every other binding; a crafted keyword stays data.
- A member matches when *one* of its labels contains the keyword, while the page shows the one chosen label: a member whose non-chosen label matches is listed with its chosen label. This keeps the page and has-more filters identical and simple; chosen-label-only matching would need the label-choice subquery inside the paging window of both queries.
- A search without matches is a 404, like an out-of-range page: consistent with the list contract, but a visitor cannot distinguish "no match" from "no such list" — an empty-collection answer for searches is a candidate for a later phase if it proves confusing.
- `ListRequest` gains a record component (appended at the end, per the configuration-record rule); every canonical-constructor call site passes one more `null`.
