# Feature 037: Class expressions as readable member lists (FR-RA-05)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/037-class-expressions` (feature 037)

---

## Problem Statement

FR-RA-05: vocabulary pages show class expressions (`owl:unionOf`, `owl:intersectionOf`) as readable lists of classes, not as raw RDF lists. Until now the HTML pages (feature 005) rendered the object of an `owl:unionOf`/`owl:intersectionOf` statement like any other blank node: the raw `rdf:first`/`rdf:rest` chain as nested blank-node rows — a reader saw `rdf:first`, `rdf:rest` and `rdf:nil` instead of the member classes.

## Goals

- A value whose predicate is **`owl:unionOf`** or **`owl:intersectionOf`** (`<http://www.w3.org/2002/07/owl#unionOf>` / `#intersectionOf`) and whose object is a **well-formed RDF list** — an `rdf:first`/`rdf:rest` chain ending in `rdf:nil`, possibly through blank nodes — renders on the HTML page as a **readable, comma-separated list of member links**: each member shown by its **label**, resolved exactly like any other value (description graph, then the tenant's vocabulary labels, then a prefixed name, else the full IRI — FR-HTML-11), and **linked** to the member's URI.
- **Every other blank-node structure keeps today's nested rendering**: a list that is ill-formed (missing or repeated `rdf:first`/`rdf:rest`, a chain that does not end in `rdf:nil`, a cycle), empty, or has a member that is itself a blank node (e.g. an `owl:Restriction`) falls back to the nested rows, as does any blank node under any other predicate.
- **The RDF answers are unchanged**: this is HTML rendering only; the raw list stays in every RDF representation.

## Non-Goals

- No new tenant setting: the class-expression predicates are fixed (`owl:unionOf`, `owl:intersectionOf`), not configured.
- No rendering of class expressions other than `owl:unionOf`/`owl:intersectionOf` (e.g. `owl:oneOf`, `owl:complementOf`): a later feature may add them.
- No recursive rendering of nested class expressions inside a member: a member that is itself a blank node keeps the nested rendering of the whole value.
- No change to the RDF serialisations, the JSON-LD embed (FR-HTML-04) or the schema.org/Open Graph blocks (FR-HTML-17): they carry the raw triples, as before.

## User Stories

### Story 1: Read a class expression as a list of classes

**As a** reader of a vocabulary page
**I want** `owl:unionOf`/`owl:intersectionOf` shown as a readable list of the member classes
**So that** I understand the class expression without knowing RDF list encoding

**Acceptance criteria:**

- [ ] **AC-1.1** When a class has `owl:unionOf [ rdf:first ex:A ; rdf:rest [ rdf:first ex:B ; rdf:rest rdf:nil ] ]` and `ex:A`/`ex:B` have labels, Then the HTML page shows the labels as links, comma-separated (e.g. 'A, B'), and not the raw `rdf:first`/`rdf:rest` blank-node nesting
- [ ] **AC-1.2** When a class has `owl:intersectionOf` with an RDF list object, Then the same readable member list is rendered
- [ ] **AC-1.3** When a value is a normal blank node (e.g. an address), Then it still renders nested, as today
- [ ] **AC-1.4** When the RDF list is ill-formed, empty, cyclic, or has a blank-node member, Then the value keeps today's nested rendering
- [ ] **AC-1.5** When the same resource is requested as Turtle, Then the answer still contains the raw RDF list

## Technical Design

- `HtmlView.valueViews` (web adapter): the blank-node branch first asks `classExpressionMembers(model, statement, …)`; when it returns the members, the value view carries them under a new **`members`** key (always present, `null` when unused, like the other keys — SpEL map access fails on absent keys) instead of `nested`.
- `HtmlView.classExpressionMembers`: returns the members only when the predicate is `owl:unionOf`/`owl:intersectionOf` **and** `listMembers` reads a well-formed, non-empty RDF list **and** every member is a named resource; each member is `{text: label, link: URI}` with the label resolved by the existing `labelOf`.
- `HtmlView.listMembers`: walks the `rdf:first`/`rdf:rest` chain up to `rdf:nil` with a visited set against cycles; returns `null` for anything ill-formed so the caller falls back to the nested rendering.
- `description.html` and `description-compact.html` render `value.members` as `<a href="…">label</a>` links separated by `, ` (a `th:block` guard, so other values are untouched).

## Test Strategy

- `ClassExpressionsIntegrationTest`: a graph with a class having `owl:unionOf [ rdf:first ex:A ; rdf:rest [ rdf:first ex:B ; rdf:rest rdf:nil ] ]` renders 'A, B' (labels) as links, not as blank-node nesting; `owl:intersectionOf` renders the same way; a normal blank node (address) still renders nested; the Turtle answer still carries the raw list.
