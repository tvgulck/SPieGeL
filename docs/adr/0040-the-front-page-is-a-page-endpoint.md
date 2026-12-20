# 0040. The domain front page is a `page` endpoint, default at `/`; as HTML it is rendered from configuration, as RDF it serves the dataset description

- **Status:** Accepted (implemented in feature 013, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-HTML-02 asks for a generated front page per domain at `/` on the domain's own host name, and the request flow (step 2) resolves the tenant by host, so every tenant can have its own page. ADR 0031 decision 13 already reserved a default page at `/` for tenants that configure no endpoints, but no endpoint kind could serve it. FR-META-01 wants the dataset description linked from the front page.

## Decision

- There is a new endpoint kind **`page`**. The default endpoint set includes it at `/` (`ConfigurationValidator.DEFAULT_PAGE`, mirrored in `ApplicationConfig`), so every tenant has a front page without configuration; a tenant can also configure one explicitly or remove it by overriding the endpoints map.
- The page is **served by `PageEndpointHandler`** with the same content negotiation as every resource: HTML (Thymeleaf `frontpage` template, default when no `Accept` is offered) or one of the five RDF formats.
- **As HTML** the page is generated from the tenant configuration only: dataset title, description and licence plus a navigation of links to the dataset description (`/.well-known/void`, also sent as `Link: rel="describedby"`), the SPARQL endpoints, the document endpoints and the redirect endpoints. It carries `Content-Language` (feature 012 language negotiation) and `Content-Security-Policy: default-src 'self'`. No data source is queried: the page works without a SPARQL binding.
- **As RDF** the front page URI serves the **dataset description** (feature 006), so `/` is a described subject and machine clients can dereference it.

## Consequences

- Every domain host answers at `/` with a page, human- and machine-readable, without any data source.
- The discovered content blocks (FR-HTML-09), introduction, example queries and search terms of FR-HTML-02 are explicit later phases; the page endpoint is their natural home.
- The portal page (FR-HTML-08) will be another `page` endpoint on the umbrella tenant.
