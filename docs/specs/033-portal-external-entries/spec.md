# Feature 033: Externally published domains as configured portal entries (FR-HTML-08, phase 3)

**Status:** Draft
**Created:** 2026-12-22
**Branch:** `feature/033-portal-external-entries` (feature 033)

---

## Problem Statement

FR-HTML-08: the portal on the umbrella domain lists every published domain, and "domains published by other services (for example the newer record-page domains) can be added as configured entries". Feature 019 lists the configured tenants, feature 026 adds the domains discovered from the umbrella's own catalogue — but a domain published by another service is neither a tenant of this deployment nor necessarily harvested in the umbrella catalogue, so it had no way onto the portal. This feature adds such domains as configured entries (phase 3 of FR-HTML-08).

## Goals

- A tenant setting **`portal-entries`** on the umbrella tenant: a list of entries, each with a **`name`**, an optional **`description`** and the **`url`** of the external domain's front page.
- `PortalEndpointHandler.domainsOf()` includes the entries **in every source mode** (`configuration`, `catalogue`, `both`), **merged by URI** like the other domains: an entry whose `url` is already listed — a configured tenant or a discovered catalogue domain — does not double that domain; the existing entry wins.
- The entries appear in the **HTML list** and in the **RDF `dcat:Catalog`** like any other domain: a `dcat:Dataset` with `dct:title`, the optional `dct:description` and `dcat:landingPage`.
- An invalid entry (no `name`, no `url`) **fails the boot** at the mapping in the bootstrap, like the layout rules of feature 028.

## Non-Goals

- Discovering external domains from anywhere but the configuration: nothing is fetched from the web (NFR-SEC-06).
- The federated SPARQL editor on the portal (ADR 0025): a later phase.
- Editing the portal list at runtime: entries are configuration, so a new entry appears at the next boot.

## User Stories

### Story 1: List a domain published by another service

**As a** publisher of the umbrella portal
**I want** to add a domain published by another service as a configured entry
**So that** visitors find it next to the deployment's own domains without pretending it is a tenant

**Acceptance criteria:**

- [ ] **AC-1.1** Given two configured entries, when `GET /portal` as HTML, then the page lists them next to the configured tenants, each with its name, optional description and a link to its `url`
- [ ] **AC-1.2** When `GET /portal` as Turtle, then the `dcat:Catalog` contains each entry as a `dcat:Dataset` with its title, description and landing page
- [ ] **AC-1.3** When an entry's `url` equals a configured tenant's front page, then the domain is listed once, with the tenant's own name and description
- [ ] **AC-1.4** The entries are listed in every source mode (`configuration`, `catalogue`, `both`)

## Technical Design

- `TenantConfiguration.PortalEntries` (a group record holding `List<PortalEntry>`) and `TenantConfiguration.PortalEntry(name, description, url)` are **appended as ONE component at the END** of `TenantConfiguration`; `TenantProperties.PortalEntriesProperties` / `PortalEntryProperties` likewise at the end of `TenantProperties` — the insertion-position rule of features 027/028/029, so every existing positional argument keeps its meaning. `PortalEntries.EMPTY` when the tenant configures none.
- `ApplicationConfig.portalEntriesOf(tenant)` maps the properties to the web adapter's type; an entry without a name or url fails the boot there.
- `PortalEndpointHandler.domainsOf()` adds the entries after the configured tenants and the discovered catalogue domains with `putIfAbsent`, so the existing entries win on a duplicate URI. Both the HTML template model and the RDF `portalModel` read `domainsOf()`, so the entries flow to both representations unchanged.

## Test Strategy

- `PortalExternalEntriesIntegrationTest` (modelled on `PortalIntegrationTest`): with two configured entries the portal HTML and the Turtle `dcat:Catalog` list them alongside the tenants; a duplicate URI of a configured tenant does not double the entry — one link in the HTML, one `dcat:dataset` link in the RDF, and the tenant's own title wins.
