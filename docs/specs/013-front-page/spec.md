# Feature 013: The domain front page as a `page` endpoint (FR-HTML-02, phase 1)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 013)

---

## Problem Statement

FR-HTML-02 asks for a generated front page per domain, served at `/` on the domain's own host name (request flow step 2 finds the tenant by host, so every tenant gets its own page). Until now a request for `/` had no endpoint. This feature delivers the first phase: a `page` endpoint kind that renders a front page from the tenant's configured dataset metadata, with links to the domain's access points. The discovered content blocks of FR-HTML-09, the configured introduction, example queries and search terms remain later phases.

## Goals

- A new endpoint kind **`page`**, by default at **`/`** (ADR 0031 decision 13: a tenant that configures no endpoints gets the default set, which now includes the page). The default endpoint set is `page` at `/`, `redirect` at `/id/{concept}/{id}`, `document` at `/doc/{concept}/{id}`, `static`, `sparql` at `/sparql` and `ns`.
- **HTML** (the default when the client offers no `Accept`, like every HTML page, feature 005): the page shows the tenant's dataset **title**, **description** and **licence** (from `dataset` in the YAML, feature 006) and a **navigation list of links**: the dataset description (`/.well-known/void`), every SPARQL endpoint, every document endpoint and every redirect endpoint of the tenant, each linking to `base + path`. It carries `Content-Language` and `Vary: Accept-Language` when the language was negotiated from the header (feature 012), `Vary: Accept` when the format was negotiated from the header, `Link: <…/.well-known/void>; rel="describedby"; type="text/turtle"`, a `Content-Security-Policy: default-src 'self'` header, and supports `HEAD`. The `<html lang>` attribute follows the page language.
- **RDF formats**: an RDF request for `/` serves the **dataset description** (the same model as `/.well-known/void`, feature 006), so the front page URI is a described subject too. `Vary: Accept` when negotiated from the header.
- A client that offers none of the six formats gets **406**.
- The page needs **no data source**: it is built from configuration only, so it works even when the tenant has no SPARQL source bound.

## Non-Goals

- Discovered content blocks (FR-HTML-09: DCAT catalogues with datasets, SKOS concept schemes, classes), configured introduction text, example queries and search terms on the front page: later features.
- The portal page on the umbrella domain (FR-HTML-08): later feature.
- Access control on the page: the front page is public like the rest of the tenant's endpoints; per-endpoint access levels are not part of this feature.

## User Stories

### Story 1: Visit a domain

**As a** visitor
**I want** a front page at the domain's root that tells me what the domain is and where to go
**So that** I can start exploring without knowing the URI scheme

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant When `GET /` with no `Accept` Then `200 text/html`, the page shows the tenant's title, description and licence, and links to the dataset description, the SPARQL endpoint(s) and the document endpoint
- [ ] **AC-1.2** Given the same tenant When `GET /` with `Accept: text/turtle` Then `200` with the dataset description (DCAT/VoID), the same model as `/.well-known/void`
- [ ] **AC-1.3** Given the same tenant When `GET /` with `Accept: application/json` (no JSON format offered) Then `406`
- [ ] **AC-1.4** Given a tenant with `languages: [nl, en]` When `GET /?lang=en` Then `Content-Language: en` and `<html lang="en">`
- [ ] **AC-1.5** When `HEAD /` Then the same headers, no body
- [ ] **AC-1.6** Given a tenant with no endpoints configured When any request comes in Then the default page endpoint at `/` exists

## Technical Design

- `EndpointConfiguration.Kind.PAGE`; `ConfigurationValidator.DEFAULT_PAGE` = page at `/` and the default endpoint map (`ApplicationConfig` mirrors it), so the page exists even without explicit YAML.
- `PageEndpointHandler` (web adapter, `endpoint` package) serves one page endpoint: content negotiation with `ContentNegotiator`, language with `LanguageNegotiator`; HTML via the `frontpage` Thymeleaf template, RDF via `DatasetDescriptionHandler.datasetModel(tenant, …)` (made static and shared with `/.well-known/void`).
- `EndpointRouteRegistrar.registerPage` registers the route; the page handler needs no `DataSourceBinding`.
- `templates/frontpage.html`: `vl-page` shell, `h1` title, description paragraph, `nav` with the links, footer with the licence link.

## Test Strategy

- `FrontPageIntegrationTest`: default HTML at `/` with title/description/licence and the links, `Link: describedby`, Turtle at `/` equal to the `/.well-known/void` model, 406 on an unoffered format, `?lang=en` language headers, `HEAD`, and the default endpoint set containing the page.
- `ConfigurationValidatorTest`: `page` is an accepted kind; a tenant with no endpoints gets the default page.
