# Feature 019: The portal page on the umbrella domain (FR-HTML-08, phase 1)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 019)

---

## Problem Statement

FR-HTML-08: the umbrella domain's host (e.g. `https://data.omgeving.vlaanderen.be/`) has a portal page listing every published domain with its name, a short description and a link to its own front page (FR-HTML-02). The list is discovered, not maintained by hand: it comes from the tenant configuration, from the actual publication, or from both — the source is configurable. This phase implements the configuration source: a new `portal` endpoint kind that lists all tenants of the deployment. Domains published by other services as configured entries, discovery from the umbrella's own catalogue, and the Comunica federated SPARQL editor (ADR 0025) are later phases.

## Goals

- A new endpoint kind **`portal`**, configured only on the umbrella tenant (not in the default set), e.g. `path: /portal`.
- **HTML** (default when no `Accept`): the `portal` template lists every tenant of the deployment — name (its dataset title or its id), description, and a link to `base + /`. It carries `Content-Language`, `Vary` headers like the front page, `Link: describedby` to `/.well-known/void`, CSP, and supports `HEAD`.
- **RDF formats**: the same list as a `dcat:Catalog` at the portal URI, whose `dcat:dataset` entries are the domains (each typed `dcat:Dataset`, with `dct:title`, `dct:description` when configured, and `dcat:landingPage` to its front page).
- The portal needs no data source.

## Non-Goals

- Domains published by other services as configured extra entries: later phase.
- Discovery from the umbrella domain's own open data catalogue: later phase.
- The federated SPARQL editor on the portal querying the listed domains with Comunica in the browser (ADR 0025): later phase.

## User Stories

### Story 1: Find every published domain

**As a** visitor on the umbrella domain
**I want** a list of all published domains with a link to each
**So that** I can reach the right domain without knowing its name

**Acceptance criteria:**

- [ ] **AC-1.1** Given a deployment with tenants `algemeen` and `imjv` and a `portal` endpoint on `algemeen` When `GET /portal` with no `Accept` Then `200 text/html` listing both domains with name, description and front-page link
- [ ] **AC-1.2** When `GET /portal` with `Accept: text/turtle` Then `200` with a `dcat:Catalog` whose datasets are the domains, each with `dcat:landingPage`
- [ ] **AC-1.3** Given a new tenant added to the configuration When the portal is requested Then it appears without editing the portal

## Technical Design

- `EndpointConfiguration.Kind.PORTAL` (adapter) and `EndpointProperties.Kind.PORTAL` (YAML), accepted by the validator; not in the default endpoint set.
- `PortalEndpointHandler` gets the tenant, the endpoint and **all tenants** (`WebAdapterConfiguration.tenants()`) from the registrar; HTML via the `portal` Thymeleaf template, RDF via a DCAT catalog model. No `DataSourceBinding` needed.
- `templates/portal.html`: `vl-page` shell, title, list of domain links with descriptions.

## Test Strategy

- `PortalIntegrationTest`: two tenants, portal on the umbrella — HTML lists both domains with links and descriptions and `Content-Language`; Turtle answer is a `dcat:Catalog` with both domains and `dcat:landingPage`.
