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
