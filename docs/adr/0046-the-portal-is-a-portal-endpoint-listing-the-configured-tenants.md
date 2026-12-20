# 0046. The portal page is a `portal` endpoint on the umbrella tenant, listing the configured tenants as HTML and as a dcat:Catalog in RDF

- **Status:** Accepted (implemented in feature 019, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-HTML-08 wants a portal page on the umbrella domain listing every published domain — discovered, not maintained by hand — from the tenant configuration, the actual publication (the umbrella's own catalogue), or both, the source being configurable. A new domain must appear without editing the portal (FR-MT-02).

## Decision

- A new endpoint kind **`portal`**, configured only on the umbrella tenant. `PortalEndpointHandler` receives **all tenants** of the deployment and renders them: as HTML a list with each domain's name (dataset title or id), description and a link to its front page; as RDF a `dcat:Catalog` at the portal URI whose `dcat:dataset` entries are the domains with `dct:title`, `dct:description` and `dcat:landingPage`.
- The portal needs no data source: in this phase the source is the tenant configuration, so a tenant added to the YAML appears on the portal at the next boot.

## Consequences

- Adding a domain is a configuration change only; the portal never needs editing.
- Discovery from the umbrella's catalogue and externally published domains as configured entries are explicit follow-up sources; the federated SPARQL editor (ADR 0025) builds on this page.
