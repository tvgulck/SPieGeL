# 0050. Inverse relations are paged lists like large properties: `_inverse` is gated on the tenant's `inverse-properties`, and the HTML document page shows a bounded count and a link per declared predicate

- **Status:** Accepted (implemented in feature 023, branch `feature/023-inverse-relations`)
- **Date:** 2026-12-20

## Context

FR-HTML-05 requires that users can explore which resources refer to a resource, with a bounded count per relation and the referring resources as a paged list. [ADR 0015](0015-paged-lists-as-resources.md) already defines the mechanism: `_inverse=<predicate>` on the subject's `doc` URI is a paged Hydra list of the referring resources, and bare `_inverse` is the overview of incoming predicates with a count each. Feature 004 implemented those lists, but left decision 4 of ADR 0015 — "`_inverse` is answered for any predicate, because incoming relations are generic" — in force: any caller could request an inverse list for any predicate, including costly ones the tenant never meant to publish, and the HTML document page of feature 005 showed no incoming relations at all.

Large properties already have the gate we want: `_property` is answered only for properties the tenant declares large, and any other property gets the `404` problem before any query. Incoming relations are just as much a publishing decision as large properties: a tenant publishes which predicates it is willing to serve referrers for.

## Decision

1. **`_inverse=<predicate>` is gated on the tenant configuration.** A new tenant setting `inverse-properties` (prefixed names, default empty, mapped like `large-properties` through `TenantProperties`/`TenantConfiguration` and validated like them) declares the inverse-able predicates. `_inverse=<predicate>` is answered as a paged Hydra list only for those predicates; any other predicate gets the `404` problem before any query, exactly like a property that is not large. This **amends ADR 0015, decision 4**: `_inverse` is no longer answered for any predicate. Bare `_inverse` (the overview of incoming predicates with a count each) stays generic and is not gated.
2. **The HTML document page shows an inverse-relations block.** For each declared inverse-able predicate, the page shows the bounded count of the referring resources and a link to its paged list `<doc>?_inverse=<predicate>`. The count is exact up to the ceiling of ADR 0015 decision 8 (1,000) and shown as "more than 1000" above it; a predicate without referrers counts 0.
3. **The counts come from the cached overview graph of the bare `_inverse` list.** The web adapter fetches that graph through the same use case with the profile `list`, cached under the same key as a bare `?_inverse` request, so the block and the overview page share one cache entry and one query per resource per data version (NFR-OPS-03). A resource without incoming relations yields an empty graph, which the repository reports as not found; the page treats that as count zero, not as a `404`. RDF responses are unchanged: incoming relations stay out of the description itself (ADR 0006, ADR 0032) and are reachable only through the lists.
4. **The list queries are unchanged.** The inverse page, has-more and overview templates of feature 004 fetch the referring subjects with `LIMIT N+1` like the property lists; no new query kind was needed.

## Consequences

- HTML exploration and RDF follow one rule (FR-HTML-05): the count and the link on the page point at the same paged list an RDF client can request as Turtle or JSON-LD.
- A tenant controls which incoming relations are published, and callers can no longer request arbitrary — potentially costly — inverse lists; the timeout, the bounded pool and the rate limit remain the backstop (NFR-OPS-08).
- Every HTML document page of a tenant with declared inverse properties runs one extra (cached) overview query per resource per data version; the count ceiling keeps each count bounded.
- Tenants that upgrade and want inverse lists must declare their predicates in `inverse-properties`; without it, `_inverse=<predicate>` answers `404` where it previously answered a list.

*Amends [ADR 0015](0015-paged-lists-as-resources.md), decision 4.*
