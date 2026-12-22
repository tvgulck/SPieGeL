# 0053. The portal discovers domains from the umbrella's own catalogue, with a configurable source (configuration, catalogue or both)

- **Status:** Accepted (implemented in feature 026, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-21

## Context

FR-HTML-08 wants the portal's domain list discovered rather than maintained by hand, from the tenant configuration, the actual publication (the umbrella's open data catalogue), or both — the source configurable. ADR 0046 (feature 019) implemented the configuration source only.

## Decision

- The umbrella tenant configures **`portal-source`**: `configuration` (default, ADR 0046 behaviour), `catalogue` or `both`, plus **`portal-query`** with a shipped default that selects the catalogue's `dcat:Dataset`s with optional title and description.
- With `catalogue` or `both`, the portal handler runs the query **once per boot** on the umbrella's default data source at the public access level, bounded and cached (the front-page-block pattern of ADR 0042); discovered domains merge with the configured tenants **by URI**.
- A failing catalogue query degrades to the configured tenants with a note on the page; the RDF `dcat:Catalog` carries whatever domains are available.

## Consequences

- Publishing a domain in the umbrella catalogue makes it appear on the portal without editing any list; the configuration source remains as a fallback and for domains published elsewhere.
- Discovery is per boot, so a new catalogue entry appears after a restart; background refresh is a later operational concern.
