# 0060. Externally published domains are configured portal entries

- **Status:** Accepted (implemented in feature 033, branch `feature/033-portal-external-entries`)
- **Date:** 2026-12-22

## Context

FR-HTML-08 (phase 3) wants domains published by other services — for example the newer record-page domains — added to the portal as configured entries. ADR 0046 (feature 019) lists the configured tenants and ADR 0053 (feature 026) adds the domains discovered from the umbrella's own catalogue, but a domain published by another service is neither a tenant of this deployment nor necessarily harvested in that catalogue. Making it a pseudo-tenant would distort the tenant matching and the dataset descriptions; editing the handler per domain would break the discovered-not-maintained principle.

## Decision

- The umbrella tenant configures **`portal-entries`**: a list of entries, each with a **`name`**, an optional **`description`** and the **`url`** of the external domain's front page — one group record **appended at the END** of `TenantConfiguration` and `TenantProperties`, per the insertion-position rule of features 027–029.
- `PortalEndpointHandler.domainsOf()` includes the entries **in every source mode** (`configuration`, `catalogue`, `both`), **merged by URI** like the other domains: an entry whose `url` is already listed does not double that domain — the existing entry (a configured tenant or a discovered catalogue domain) wins.
- The entries flow to the HTML list and the RDF `dcat:Catalog` like any other domain; an invalid entry (no name or url) fails the boot at the mapping in the bootstrap.

## Consequences

- A domain published by another service appears on the portal by configuration alone, without becoming a tenant and without a catalogue harvest; a new entry appears at the next boot.
- The merge keeps one entry per URI, so a domain that is both a tenant and a configured entry is listed once, with the tenant's own name and description.
