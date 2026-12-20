# Feature 014: The SPARQL editor page and example queries (FR-SPARQL-03/04, phase 1)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 014)

---

## Problem Statement

FR-SPARQL-03 asks for an in-browser way to write, run and share queries: an editor, results as a table with clickable IRIs, and a URL per query. FR-SPARQL-04 asks for example queries as `.rq` files under version control, listed on the front page and the `/sparql` page and opened in the editor through their URL. Until now `/sparql` served only the service description as HTML and raw result formats for queries. This phase delivers the server-rendered editor page, the example-query configuration and the SHACL prefix declarations; the build-time check of examples against the store and the Comunica federated editor of the portal (FR-HTML-08) remain later phases.

## Goals

- **`GET /sparql` without a query, as HTML** (the default when no `Accept` is sent) is the **editor page**: a form with a `query` textarea pre-filled with the first configured example query (or `SELECT * WHERE { ?s ?p ?o } LIMIT 10` when the tenant configures none), the tenant's configured prefixes rendered as insertable `PREFIX` lines, and the list of **example queries**, each with a link to `/sparql?query=…` (URL-encoded) that opens it in the editor. It carries `Content-Language`, `Vary: Accept-Language` when the header decided, `Vary: Accept` when negotiated from the header, `Link: <…/.well-known/void>; rel="describedby"` and `Content-Security-Policy: default-src 'self'`.
- **`GET /sparql?query=…` with an `Accept` header that asks for `text/html`** runs the query (after the query-policy check of ADR 0011, like any caller's query) and answers the **same editor page with the results appended**: SELECT as a table with one column per variable, IRI values as clickable links, ASK as the boolean. Without an `Accept` header the SPARQL protocol default is unchanged: SPARQL JSON.
- **Example queries are configuration** (FR-SPARQL-04): per tenant a list of `{name, file, description}`; each `file` is an `.rq` resource on the classpath, loaded at boot (a missing file fails the boot), validated by the configuration validator (name and file required). The default tenant ships two examples under `examples/`.
- **The front page lists the example queries** (FR-SPARQL-04): each as a link labelled `Example: {name}` to `/sparql?query=…`.
- **The service description publishes the tenant's prefixes** as SHACL `sh:PrefixDeclaration` resources with `sh:prefix` and `sh:namespace` (FR-SPARQL-03), so editors and other clients can read them.
- RDF answers of `/sparql` (service description, CONSTRUCT/DESCRIBE results) are unchanged.

## Non-Goals

- Running the build's example queries against the domain's store (FR-SPARQL-04): a build-time concern, not a runtime feature.
- Per-language descriptions of examples recorded in the `.rq` file itself: the description is configured per example for now (FR-SPARQL-04 leaves the recording open).
- The federated SPARQL editor on the portal querying several domains with Comunica in the browser (FR-HTML-08, ADR 0025).
- A JavaScript editor component with syntax highlighting: the phase serves a plain server-rendered form; Flux islands (FR-HTML-06/13) come later.

## User Stories

### Story 1: Try a query in the browser

**As a** visitor
**I want** an editor at `/sparql` with example queries and my query's URL
**So that** I can explore the domain without installing a client

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with example queries When `GET /sparql` with no `Accept` Then `200 text/html` with the form pre-filled with the first example, the prefix lines and a link per example to `/sparql?query=…`
- [ ] **AC-1.2** When `GET /sparql?query=SELECT…` with `Accept: text/html` Then the query runs (policy-checked) and the page shows the results table with IRI values as links
- [ ] **AC-1.3** When the same request sends no `Accept` Then `application/sparql-results+json`, unchanged
- [ ] **AC-1.4** When `GET /sparql` with `Accept: text/turtle` Then the service description contains `sh:PrefixDeclaration` with the tenant's `sh:prefix`/`sh:namespace`
- [ ] **AC-1.5** When `GET /` (front page) Then the example queries are listed as links to `/sparql?query=…`
- [ ] **AC-1.6** Given an example whose `file` is missing When the application boots Then the boot fails with a clear error

## Technical Design

- `TenantProperties.examples` (`List<ExampleProperties(name, file, description)>`, YAML) → `ApplicationConfig.examplesOf` loads each `.rq` from the classpath into `TenantConfiguration.ExampleQuery(name, description, query)`; `ConfigurationValidator` requires name and file.
- `SparqlEndpointHandler`: the HTML branch of the service description renders the new `sparql` Thymeleaf template (`editorPage`); a SELECT/ASK answered to an `Accept: text/html` request renders the same template with `resultVars`/`resultRows` (IRI cells flagged) or `askResult`. The query text is passed through so the form stays filled. `serviceModel` adds the `sh:PrefixDeclaration` nodes.
- `PageEndpointHandler.linksOf` appends `Example: {name}` links to the first SPARQL endpoint's `?query=` URL.
- `templates/sparql.html`: form, prefix list, examples list, optional results table.

## Test Strategy

- `SparqlEditorIntegrationTest`: editor page by default (form, pre-filled query, PREFIX lines, example URLs, `Content-Language`), HTML results table with a clickable IRI for SELECT, boolean for ASK, SPARQL JSON unchanged without `Accept`, SHACL declarations in the Turtle service description, example links on the front page, `?lang=en`.
- `ConfigurationValidatorTest`: an example without name or file is refused.
