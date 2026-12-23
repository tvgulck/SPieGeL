# 0064. Class expressions are rendered as readable member lists

- **Status:** Accepted (implemented in feature 037, branch `feature/037-class-expressions`)
- **Date:** 2026-12-23

## Context

FR-RA-05 requires vocabulary pages to show class expressions (`owl:unionOf`, `owl:intersectionOf`) as readable lists of classes, not as raw RDF lists. Feature 005 rendered the object of such a statement like any other blank node: the `rdf:first`/`rdf:rest` chain as nested blank-node rows — a reader saw `rdf:first`, `rdf:rest` and `rdf:nil` instead of the member classes. OWL class expressions are the one blank-node structure a vocabulary reader meets often, and its RDF list encoding is syntax, not meaning.

## Decision

1. **Only `owl:unionOf` and `owl:intersectionOf` get the readable rendering.** The predicates are fixed, not a tenant setting: they are the class expressions FR-RA-05 names. Any other predicate keeps today's rendering.
2. **The object must be a well-formed RDF list of named classes.** `HtmlView.listMembers` walks the `rdf:first`/`rdf:rest` chain up to `rdf:nil` with a visited set against cycles; a missing or repeated `rdf:first`/`rdf:rest`, a literal member, a chain that does not end in `rdf:nil`, a cycle, an empty list, or a member that is itself a blank node (e.g. an `owl:Restriction`) all fall back to today's nested blank-node rendering. The readable list is a rendering of a well-known shape, never a new way to fail on data.
3. **Each member is shown by its label and linked**, resolved exactly like any other value (description graph, then the tenant's vocabulary labels, then a prefixed name, else the full IRI — [ADR 0054](0054-external-vocabulary-labels-come-from-configured-extracts-with-prefixed-name-fallback.md)); the members render comma-separated in both `description.html` and the compact layout of [ADR 0055](0055-page-layouts-are-selected-by-type-or-uri-pattern-from-configuration.md).
4. **The RDF answers are unchanged.** This is HTML rendering only: `HtmlView` puts the members under a new `members` key of the value view (always present, `null` when unused) instead of `nested`; every RDF serialisation, the JSON-LD embed of [ADR 0044](0044-html-pages-carry-their-data-as-json-ld-and-alternate-links.md) and the schema.org blocks carry the raw triples, as before.

## Consequences

- A reader of a vocabulary page sees 'A, B' as links where the raw RDF list used to be; the meaning of the page is unchanged, only its readability.
- Every other blank-node structure — addresses, restrictions, ill-formed lists — keeps the nested rendering, so no existing page changes except class expressions over named classes.
- A later feature may extend the same point to other class expressions (`owl:oneOf`, `owl:complementOf`) or render blank-node members recursively.

*Extends [ADR 0027](0027-html-rendered-on-the-server.md) (the HTML rendering), like [ADR 0059](0059-geometry-values-get-a-configured-map-viewer-link.md) did for geometry values.*
