# Feature 026: The portal discovers domains from the umbrella's catalogue (FR-HTML-08, phase 2)

**Status:** Draft
**Created:** 2026-12-21
**Branch:** `001-dereference-resource-as-rdf` (feature 026)

---

## Problem Statement

FR-HTML-08: the portal's domain list is discovered, not maintained by hand — it comes from the tenant configuration, from the actual publication (a description of each domain in the umbrella domain's open data catalogue), or from both; the source is configurable. Feature 019 implemented the configuration source. This feature adds the catalogue source and the merge.

## Goals

- A tenant setting **`portal-source`** on the umbrella tenant: `configuration` (feature 019 behaviour, the default), `catalogue` or `both`. The validator refuses other values.
- A tenant setting **`portal-query`**: the query that discovers the domains, with a shipped default selecting the `dcat:Dataset`s of the catalogue with optional `?title` and `?description`.
- With `catalogue` or `both`, `PortalEndpointHandler` runs the query **once per boot** on the umbrella tenant's default data source at the **public access level**, bounded (100 domains) and cached (NFR-OPS-03) — the same pattern as the front-page blocks (feature 015). Each row's subject is a domain, labelled by its title and description, linking to the subject URI as its front page.
- With `both`, configured tenants and discovered domains are **merged by URI** (configured first, duplicates collapse).
- A **failing catalogue query** (or no data source) falls back to the configured tenants and shows a note on the HTML page; the RDF answer contains what is available.
- The RDF answer (`dcat:Catalog`) includes the discovered domains like the configured ones.

## Non-Goals

- Domains published by other services as configured extra entries: a later phase.
- The federated SPARQL editor on the portal (ADR 0025): a later phase.
- Refreshing the discovery while serving the previous result: cached per boot.

## User Stories

### Story 1: A new domain appears without editing the portal

**As a** domain publisher
**I want** my domain to appear on the portal when it is published in the umbrella catalogue
**So that** visitors find it without anyone maintaining a list

**Acceptance criteria:**

- [ ] **AC-1.1** Given `portal-source: both` and a catalogue containing a domain When `GET /portal` Then the page lists the configured tenants and the discovered domain with its title, description and link
- [ ] **AC-1.2** Given `portal-source: catalogue` When `GET /portal` Then only the discovered domains are listed
- [ ] **AC-1.3** Given a failing catalogue store and `portal-source: both` When `GET /portal` Then `200` with the configured tenants and a note that the catalogue could not be loaded
- [ ] **AC-1.4** Given `portal-source: both` When `GET /portal` as Turtle Then the `dcat:Catalog` contains the discovered domains
- [ ] **AC-1.5** Given the default (`configuration`) Then the behaviour is exactly feature 019

## Technical Design

- `TenantConfiguration.portalSource`/`portalQuery` (appended after `sitemapQueries`, with `PORTAL_SOURCE_*` constants and `DEFAULT_PORTAL_QUERY`) and `TenantProperties` mirrors, mapped in `ApplicationConfig`, validated in `ConfigurationValidator`.
- `PortalEndpointHandler` gains a nullable `DataSourceBinding` (the umbrella tenant's default, wired in `EndpointRouteRegistrar.registerPortal`); `domainsOf()` merges configured tenants and `discoveredDomains()` by URI; discovery is cached in a volatile field per boot; `discoveryFailed` feeds a note in `portal.html`.
- The RDF `portalModel` iterates the same merged domain list.

## Test Strategy

- `PortalDiscoveryIntegrationTest` (4 tests): `both` lists configured + discovered; `catalogue` lists only discovered; failing store falls back with the note; the Turtle answer includes the discovered domain.
- Existing `PortalIntegrationTest` and `SchemaOrgAndOpenGraphIntegrationTest` keep passing (default source `configuration`).
