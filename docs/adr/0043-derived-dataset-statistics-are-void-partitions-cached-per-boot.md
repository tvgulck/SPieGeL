# 0043. The derived structure of a domain is published as VoID class/property partitions and a triple count, queried once per boot at the public access level and cached

- **Status:** Accepted (implemented in feature 016, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-META-01 requires the dataset description to include the structure of the data as VoID class and property partitions; FR-HTML-15 requires the derived structure (kinds of resources, properties, counts) as RDF, computed in the loading chain or cached (NFR-OPS-03), and only from graphs at the caller's access level. Deriving partitions is costly on a large store, so it cannot run per request.

## Decision

- A per-tenant **`DatasetStatistics`** component queries the tenant's default data source once per boot: the total triple count, the class partitions (`void:ClassPartition` with `void:class`/`void:entities`, top 100 by count) and the property partitions (`void:PropertyPartition` with `void:property`/`void:triples`, top 100). Every query is policy-checked (ADR 0011) and run at the **public access level** with the binding's time-out and result ceiling; the result is cached in memory for the boot.
- The statistics are added to the dataset description at `/.well-known/void` and to the RDF answer of the front page `/` (feature 013); one instance per tenant is shared by both handlers, so the store is queried once per boot per tenant.
- When the data source is absent or fails, the description is served without the derived statistics — the fixed facts from configuration always remain.

## Consequences

- Clients and LLM applications can read the domain's shape as VoID without exploring the store; harvesters (the umbrella catalogue) get it from the standard well-known URI.
- The description's cost stays flat per boot; a store outage degrades the description, not the endpoint.
- Declared structure (SHACL/Data Cube) and per-graph statistics remain follow-ups, as does showing the partitions on the HTML front page.
