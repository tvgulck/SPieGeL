# 0037. Bearer-token authentication in the web adapter, access level derived from roles per tenant, level in the cache key and private responses

- **Status:** Accepted (implemented in feature 010, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

Phase 2 requires callers authenticated with OpenID Connect or client credentials (FR-AC-01), an ordered access-level type where a caller's level is the highest their roles grant (FR-AC-02), authorisation before any cache lookup with the level in every cache key (NFR-SEC-03, ADR 0020), and non-public responses private and unindexed (FR-HTML-16). Open question 44 asked where the level is derived; the hexagonal design already had the answer sketched: the resource server produces a `UserContext`, the web adapter maps roles to a level from tenant configuration, and the outbound adapter may later use the level for credentials (FR-AC-03).

## Decision

- The web adapter runs a Spring Security resource server (standard `spring.security.oauth2.resourceserver.jwt.issuer-uri`); authorisation stays at the data, so the chain permits every request and CSRF is off — the API authenticates with bearer tokens, not cookies. Without an issuer configured, every caller is anonymous.
- `AuthenticationFilter` runs after the security chain and after the tenant filter: it builds the `UserContext` from the JWT claims and derives the access level as the highest level the tenant's `access-levels` map grants to any of the caller's roles (FR-AC-02; unknown level names refused at start-up). Both are request attributes.
- The access level replaces the hardcoded `public` in the description cache key (NFR-SEC-03), so levels never share a cache entry or entity tag; the use case and the `/sparql` port receive the `UserContext`.
- Non-public responses carry `Cache-Control: private` and `X-Robots-Tag: noindex` (FR-HTML-16); public responses are unchanged.

## Consequences

- Authentication is one standard property in production; in development and tests every caller is public unless a token is presented.
- The cache is correct by construction across levels, and a non-public response is never indexed or shared.
- Per-level store credentials (FR-AC-03) and the store's graph permissions (ADR 0011, decisions 6–7) remain the enforcement point at the data source; this feature delivers the caller's identity and level to that point.

## Amendment (2026-12-25): outbound UserContext propagation fix (OQ 44)

The Decision above records the intended design; the feature-010 implementation did not fully
realise it, and the earlier text overstated the implemented state. The access-level **request
attribute** was always correct, but the outbound **`UserContext`** stayed `public` for every
caller: `AuthenticationFilter` built the context from the level field *before* recomputing that
field from the roles (`levelOf`). Because the outbound repositories select per-level targets and
credentials by `UserContext.accessLevel()` (FR-AC-03; [ADR
0116](0116-ontop-r2rml-per-request-design.md), work item B), per-level routing and per-level
credentials silently fell back to the public default.

The filter now computes `levelOf` **before** constructing the `UserContext`, so the context and the
access-level attribute carry the same, correct level. Regression coverage: `AuthenticationFilterTest`
(filter level), `AccessLevelIntegrationTest` (MockMvc; asserts the outbound context level) and
`AccessLevelPropagationTest` (the real filter through the real `RoutingResourceRepository`). This is
a propagation fix only: no product decision changes, and no credential end-to-end test against a
live per-level SPARQL endpoint is claimed.
