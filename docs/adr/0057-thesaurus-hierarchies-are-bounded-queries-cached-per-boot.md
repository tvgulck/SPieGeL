# 0057. Thesaurus hierarchies are bounded queries, cached per boot

- **Status:** Accepted (implemented in feature 030, branch `feature/030-thesaurus-hierarchy`)
- **Date:** 2026-12-23

## Context

FR-HTML-05 asks that users can explore beyond one resource, including *the hierarchy of a thesaurus*. Feature 023 delivered the inverse-relations part; the thesaurus hierarchy was still open: a visitor on the HTML document page of a `skos:ConceptScheme` saw only the scheme's own description. A hierarchy can be large, so it must be bounded (NFR-OPS-02, NFR-OPS-03) and must not become a bulk channel — FR-RA-07 already rules that a client that needs everything uses SPARQL, a dump or an event stream. The front-page blocks (feature 015) had established the pattern for exactly this shape of derived content: a configured query run at the public access level on the tenant's data source, bounded, and cached for the boot.

## Decision

- The tenant configuration gains one group of **hierarchy settings** — `enabled` (default `false`), `max-depth` (default 3), `max-nodes` (default 100) — appended as ONE component at the end of `TenantConfiguration` and `TenantProperties`, like the layout rules of feature 028, so every existing positional call site keeps its meaning.
- When enabled and the described resource is a **`skos:ConceptScheme`**, the HTML document page shows a hierarchy section: the top concepts (`skos:topConceptOf` the scheme, or *narrower roots* — a concept `skos:inScheme` the scheme with `skos:narrower` children but no `skos:broader` parent) and their narrower descendants up to `max-depth`, bounded by `max-nodes`, as a nested list of links to the concept URIs, each labelled with the page's own label resolution.
- The hierarchy is fetched with **ONE bounded SPARQL query** on the tenant's **default data source** at the **public access level**, through its `DataSourceBinding`, **policy-checked** like any caller's query ([ADR 0011](0011-query-policy.md)), and **cached per boot per resource**. The query carries one `UNION` branch per depth with an `skos:narrower` sequence path of that exact length, because the strict SPARQL 1.1 syntax of the query policy has no `{n,m}` path modifier; `LIMIT max-nodes` bounds the rows.
- **HTML only.** RDF answers, the JSON-LD embed and the entity tag are unchanged; the hierarchy never enters the description graph.
- **A tree, not a graph.** A concept with several `skos:broader` parents is attached to the first parent that is part of the result set; cycles are broken. Without a data source, when disabled, or when the query fails, the page is unchanged — a failed query is cached as an empty outcome for the boot, so a broken store is not hammered on every request.

## Consequences

- A visitor browses a thesaurus from its scheme page without writing SPARQL; the cost is one bounded query per scheme per boot, not per request.
- The section is a bounded preview, not a bulk channel: deeper or larger hierarchies are cut at `max-depth` and `max-nodes`; a client that needs everything uses SPARQL, a dump or an event stream (FR-RA-07).
- Polyhierarchy is flattened to a tree, and the compact page layout (feature 028) does not show the section, consistent with that layout omitting the other exploration blocks.
- Tenants opt in: the default is disabled, so every existing page is unchanged until a tenant configures `hierarchy`.
