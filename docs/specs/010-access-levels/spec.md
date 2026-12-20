# Feature 010: Authentication and access levels (FR-AC-01/02, NFR-SEC-03, FR-HTML-16)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 010)

---

## Problem Statement

Until now every caller was public. Phase 2 needs callers authenticated with OpenID Connect (FR-AC-01) and an explicit, ordered access-level type where a caller's level is the highest level their roles grant (FR-AC-02), with the level part of every cache key (NFR-SEC-03) and non-public responses kept private and out of indexes (FR-HTML-16, header table). This feature builds the web-adapter slice: bearer-token decoding, the role→level mapping from tenant configuration, and the level-aware cache key and response headers.

## Goals

- **Authentication (FR-AC-01).** A bearer token is decoded as a JWT by the OAuth2 resource server (standard `spring.security.oauth2.resourceserver.jwt.issuer-uri` property; when unset, every caller is anonymous/public). Authorisation stays at the data, not the URL: the security chain permits every request, CSRF is off (bearer tokens, not cookies). `AuthenticationFilter` (after the security chain) builds the `UserContext` from the JWT (`sub`/`preferred_username`, roles from the `roles` claim and authorities) and sets it, with the access level, as request attributes.
- **Access level (FR-AC-02).** The tenant configures `access-levels: {role: LEVEL}`; a caller's level is the highest level granted to any of their roles (the ordered `AccessLevel` type already exists). Unknown level names are refused at start-up. An unauthenticated or unmapped caller is `public`.
- **Authorise before cache (NFR-SEC-03).** The access level replaces the hardcoded `public` in the description cache key, so callers at different levels never share a cache entry or an entity tag; the use case receives the caller's `UserContext` (also on `/sparql`).
- **Response headers.** A non-public response carries `Cache-Control: private, max-age=0, must-revalidate` and `X-Robots-Tag: noindex` (FR-HTML-16); public responses are unchanged.

## Non-Goals

- **Per-level store credentials (FR-AC-03, ADR 0011 decisions 6–7)**: the `UserContext` now reaches the outbound adapters, but picking credentials per level from the secret store is a later feature; the store's graph permissions remain the enforcement point.
- **Login UI / OIDC client flow for people** (FR-AC-01's browser flow, `vl-header-next`): the resource server covers bearer tokens; the interactive login is part of the Flux front-end work.
- **Per-access-level licence or terms** (FR-META-02): later.

## User Stories

### Story 1: Authenticate and get your level

**As a** system with a service account
**I want** my bearer token's roles mapped to my access level
**So that** I see exactly what my level may see

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant mapping `beheerder: INTERNAL` When a caller sends a JWT with role `beheerder` Then the use case receives a `UserContext` with that role and username, and the response is `Cache-Control: private` with `X-Robots-Tag: noindex`
- [ ] **AC-1.2** Given roles mapped to several levels When the caller has more than one Then the highest level applies
- [ ] **AC-1.3** Given no token, or a role the tenant does not map Then the caller is `public`, with the public `Cache-Control` and no `X-Robots-Tag`

### Story 2: Levels never share cache

**As an** operator
**I want** the access level in every cache key and entity tag
**So that** a cached public description is never served to a higher level's caller by mistake — and vice versa

**Acceptance criteria:**

- [ ] **AC-2.1** Given the same resource requested at two levels When both are requested Then the entity tags differ

## Technical Design

- `SecurityConfig` (web adapter, imported by `WebConfig`): two `SecurityFilterChain` beans — with an issuer configured, JWT resource server at order 1; a permit-all fallback at order 2; CSRF disabled on both.
- `AuthenticationFilter` at order -90 (after the security chain at -100, after `TenantFilter`): JWT → `UserContext` + level via the tenant's `roleAccessLevels`; else anonymous/public; both as request attributes.
- `TenantProperties.accessLevels` → `TenantConfiguration.roleAccessLevels`, validated against the `AccessLevel` enum at start-up.
- `DocumentEndpointHandler` reads the level and `UserContext` from the request attributes for the cache key and the use case, and sets `private`/`noindex` when non-public; `SparqlEndpointHandler` passes the `UserContext` to the `QueryPort`.

## Test Strategy

- `AccessLevelIntegrationTest` with `spring-security-test`'s `jwt()` post-processor: anonymous is public, a mapped role gets private headers and its `UserContext`, the highest mapped level wins (distinct ETags per level on one resource), an unmapped role stays public.
- `ConfigurationValidatorTest`: unknown level names are refused.
