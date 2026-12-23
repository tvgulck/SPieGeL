# Feature 061: Hash URIs phase 2 — a document with all its fragments (FR-URI-12, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/061-hash-uri-fragments` (feature 061)

---

## Problem Statement

FR-URI-12 gives a hash-URI document two forms: the document at the URL before the `#` describes **one resource with a fixed fragment** (`/emissie/5` describes `/emissie/5#id`; phase 1, working since feature 001), or **a resource together with the document and every resource whose URI is a fragment of it**, such as an ontology and its terms (phase 2). Which of the two applies is configured per endpoint. The server never receives the fragment, so it cannot answer `404`, `301` or `410` for a single one; a withdrawn term stays in the document with its status (FR-URI-09).

Feature 009 (ADR 0036) wired the per-endpoint mode `describes` end to end and added a first fragment query, but the mode was never exercised against a repository: the fragment query matched on `?resource` (which assumes the resource template equals the document URL), the HTML page did not list the fragments, and open question 47 — how the queries find the fragments, which values a tenant's own query gets, what is kept first at the ceiling — was only partly answered. This feature completes phase 2: the description actually contains the document resource and every fragment, the HTML page lists the fragments with their labels, and tests with a stub repository pin the behaviour, including that no per-fragment `404`/`301`/`410` is attempted.

## Goals

- **The per-endpoint fragment mode sits at the END of `EndpointConfiguration`/`EndpointProperties`** (after `query`), defaulting to today's fixed-fragment behaviour (`describes: resource`); all canonical-constructor call sites swept.
- **In the all-fragments mode (`describes: document-and-fragments`) the description contains the document resource and every resource whose URI starts with the document URI plus `#`**, fetched with the endpoint's configured queries when it has them (ADR 0032), otherwise with the shipped default query — which finds the fragments **by the start of their URI** (open question 47) and runs last, so the resource's own triples are kept first at the ceiling (NFR-OPS-09).
- **The document URI travels as the variable `document`** next to `resource`, from the document and the collection handler, so a tenant's own query gets `?resource` and `?document`.
- **The HTML page lists the fragments with their labels**, each linking to its own URI (the anchor in the same document), in the all-fragments mode only.
- **No per-fragment `404`, `301` or `410` is attempted**: a withdrawn or moved term stays in the document with its status (FR-URI-09) and the document answers `200`.
- **Tests with a stub repository**: the all-fragments mode returns the document plus its terms in RDF and lists them in HTML; the default mode is unchanged; no per-fragment lifecycle answer is attempted.

## Non-Goals

- **Phase 1 changes**: the fixed-fragment resource URI template works as before and is untouched.
- **Per-fragment `301`/`410` answers**: impossible by construction — the server never receives the fragment (FR-URI-12); how a withdrawn term's status is *represented and shown* in the document (the FR-URI-09 detail) remains open.
- **`rdfs:isDefinedBy` as a selection mechanism**: the shipped query selects by the start of the URI; a tenant's configured queries may use `rdfs:isDefinedBy` themselves (ADR 0032), but SPieGeL ships no such query.
- **Further query values** besides `?resource` and `?document` (such as the fragment list itself), per-fragment profiles, and lifecycle detection recorded on the document URI when it differs from the resource URI: open, named in ADR 0089.
- **Skolem and ELI endpoints** (FR-URI-04/05): ordinary endpoints, done in feature 009.

## User Stories

### Story 1: A vocabulary page describes the ontology and all its terms

**As a** consumer of a domain's vocabulary
**I want** the `ns` page to hold the document and every term
**So that** every term is dereferenceable through the one document

**Acceptance criteria:**

- [ ] **AC-1.1** Given a document endpoint with `describes: document-and-fragments`, when `GET /ns/co` is answered in RDF, then the description holds the triples of the document resource `{base}/ns/co` and of every resource whose URI starts with `{base}/ns/co#`
- [ ] **AC-1.2** When the endpoint has no configured queries, then the shipped default queries fetch them, the fragment query matching on the document URI bound as `?document` and running last
- [ ] **AC-1.3** When the endpoint has configured queries, then those decide what the description holds (ADR 0032)

### Story 2: The HTML page lists the terms with their labels

**As a** visitor of the `ns` page
**I want** every term listed with its label, linking to its own URI
**So that** I can see and reach every term of the vocabulary

**Acceptance criteria:**

- [ ] **AC-2.1** Given the all-fragments mode, when the page is rendered as HTML, then a *Fragments* section lists every subject whose URI starts with the document URI plus `#` (except the described resource itself) with its label by the tenant's language priority, each linking to its own URI
- [ ] **AC-2.2** In any other mode, on a list page, or without fragments in the description, the page renders exactly as before

### Story 3: A withdrawn term stays in the document

**As a** consumer of a term that was withdrawn
**I want** the document to keep answering with the term and its status
**So that** no per-fragment `404`, `301` or `410` is ever attempted

**Acceptance criteria:**

- [ ] **AC-3.1** Given a description that holds a removal status on a term's subject, when the document is requested, then it answers `200` with the term still in it (FR-URI-09)
- [ ] **AC-3.2** Given a move recorded on a term's subject, then the document answers `200`, not `301`
- [ ] **AC-3.3** The default mode (`describes: resource`) is unchanged in RDF and HTML

## Technical Design

- **`EndpointConfiguration` / `EndpointProperties`**: the `describes` component moves to the **END** of both records (after `query`), per the insertion-position rule; the javadoc, the two compact constructors of `EndpointConfiguration` and the bootstrap mapping in `ApplicationConfig` follow. All canonical call sites swept: 3 `EndpointConfiguration` sites (`ApplicationConfig`, `HashUriAndUriPolicyIntegrationTest`, `QueryCollectionIntegrationTest`) and 20 `EndpointProperties` sites (4 in `ConfigurationValidator`, 16 in `ConfigurationValidatorTest`/`QueryCollectionCatalogTest` — most pass `null` in the moved positions and are textually unchanged). The default stays `resource`; the YAML key and its validation are unchanged.
- **`DocumentEndpointHandler.toSpResource`** puts the document's own public URL (without format suffix) into the variables as **`document`**, next to the existing `describes`; **`CollectionEndpointHandler`** does the same in both of its `SpResource` builders, so no path can set the mode without the document URI.
- **`DefaultQueries.FRAGMENT_TRIPLES`** (shipped default, all-fragments mode) is one query that fetches the document resource's own triples and every fragment's triples, matching `STRSTARTS(STR(?fragment), CONCAT(STR(?document), "#"))` — open question 47 settled by the start of the URI, no `rdfs:isDefinedBy` required. It runs last in `DEFAULT_QUERIES_WITH_FRAGMENTS`, so the resource's own triples survive the ceiling first (NFR-OPS-09). This refines ADR 0036's `?resource`-based formula: for an `ns` endpoint the two URIs coincide; when a vocabulary has a URI of its own they differ, and the fragments hang off the document URL as ADR 0031 (decision 4) decided.
- **`ConfigDrivenQueryCatalog`** returns `DEFAULT_QUERIES_WITH_FRAGMENTS` only when `describes` is `document-and-fragments` **and** the `document` variable travels with the resource — the query can never run with an unbound `?document`, which would match every triple of the store. Configured per-endpoint profile queries still win (ADR 0032).
- **`DocumentEndpointHandler.htmlResponse`** adds a `fragments` block to the view (default empty from `HtmlView.of`): in the all-fragments mode, every subject of the model whose URI starts with the document URI plus `#`, except the described resource itself, sorted by URI, each with its label (`HtmlView.labelOf`, the tenant's language priority) and a link to its own URI. List pages and other modes get the empty list.
- **`description.html` and `description-compact.html`** render the block as a *Fragments* nav section, hidden when empty.
- **Lifecycle**: `GetResourceService.checkLifecycle` already acts only on triples whose subject is the described resource, so fragment subjects never trigger `301`/`410`; no code was needed, and the tests pin it.

## Test Strategy

- **`HashUriFragmentsIntegrationTest`** (REST adapter, nested `TestApp` with `@Import`, a stub `ResourceRepository` behind the real `GetResourceService`): the stub mirrors the repository contract — the query catalog behind a real repository reads the `describes` variable and adds the shipped fragment query exactly in the all-fragments mode, so the stub returns the document plus its terms (including a withdrawn term with its removal status and a moved term) in that mode and only the resource's own triples otherwise. Four tests: the all-fragments mode returns the document plus its terms in RDF (and the `describes`/`document` variables travel to the repository); the HTML page lists the fragments with their labels; the default mode is unchanged in RDF and HTML; and no per-fragment `404`/`301`/`410` is attempted — the document answers `200` with the withdrawn and moved terms still in it.
- **`ConfigDrivenQueryCatalogTest.documentAndFragmentsAddsTheFragmentQuery`**: the fragment query is added exactly in that mode (with the `document` variable present) and matches on `?document`; a plain document gets no fragment query.
- The full build runs green: 586 tests (582 before this feature, plus the 4 new ones).
