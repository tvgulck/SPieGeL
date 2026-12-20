# Feature 020: Per-access-level read-only store credentials (FR-AC-03)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 020)

---

## Problem Statement

FR-AC-03: each access level can map to separate, read-only credentials per data source. Feature 010 established the caller's effective access level (highest level granted by their roles) and put it in the request; this feature carries it into the outbound adapters and lets each data source map levels to its own credentials, resolved from the platform's secret store by key (ADR 0028, decision 6 — never the secret itself in configuration). The store's graph permissions remain the enforcement point; the credentials only decide *which* read-only account SPieGeL queries with.

## Goals

- `UserContext` carries the **effective access level** (`accessLevel`, lowercase level name, default `public`), computed by the `AuthenticationFilter` from the tenant's role-to-level mapping (FR-AC-02) and set on both anonymous and authenticated callers.
- A data source configures **`level-credential-keys`**: access level name (e.g. `INTERNAL`) → key in the secret store; `credential-key` remains the fallback for the public level and levels without their own key. The validator refuses level names that are not access levels.
- A new outbound port **`SecretStore`** resolves a key to a `username:password` secret; the bootstrap implementation reads `SPIEGEL_SECRET_<KEY>` from the environment.
- The SPARQL outbound adapters — `SparqlQueryPort` (caller's queries, FR-SPARQL-01) and `SparqlEndpointRepository` (description queries) — resolve the caller's level to a key, resolve the secret, and send it as a Basic `Authorization` header on every store request. No key or no secret → no header.
- The `/sparql` handler passes the caller's `UserContext` (with level) from the request instead of a hardcoded anonymous context; front-page blocks and statistics keep running at the public level.

## Non-Goals

- Graph-level enforcement in the store: the store's own permissions are the enforcement point; SPieGeL only selects the account.
- Refreshing or caching secrets: resolved per request from the secret store.
- Non-Basic auth schemes (bearer tokens per level): the secret format is `username:password` for now.

## User Stories

### Story 1: Query the store with the caller's own read-only account

**As a** platform operator
**I want** each access level to use its own read-only credentials on the store
**So that** the store's graph permissions decide what a caller sees, without SPieGeL holding write access

**Acceptance criteria:**

- [ ] **AC-1.1** Given a data source with `level-credential-keys: {INTERNAL: store-internal}` When a caller at level `internal` queries `/sparql` Then the store request carries the Basic credentials resolved from `store-internal`
- [ ] **AC-1.2** Given the same data source When a public caller queries Then the fallback `credential-key` is used
- [ ] **AC-1.3** Given no key resolving to a secret When a query runs Then no `Authorization` header is sent
- [ ] **AC-1.4** Given a level name that is not an access level When the configuration is validated Then it is refused

## Technical Design

- `UserContext(username, roles, accessLevel)` with a 2-arg convenience constructor defaulting to `public`; `AuthenticationFilter` sets the computed level.
- `DataSourceProperties.levelCredentialKeys` + validator check; `DataSourceBinding.credentialKeysByLevel`.
- `SecretStore` port in the application; `ApplicationConfig` provides an environment-based bean and wires keys + store into `SparqlQueryPort` and `SparqlEndpointRepository`.
- Both adapters expose `authorizationFor(accessLevel)`: level key → fallback key → secret → `Basic …`; applied via `httpHeader` on the Jena query execution builder.
- `SparqlEndpointHandler` reads the `UserContext` request attribute (fallback anonymous public).

## Test Strategy

- `SparqlQueryPortCredentialsTest`: level key wins, fallback to the default key, no header without key/secret.
- `ConfigurationValidatorTest`: an unknown level name in `level-credential-keys` is refused; a valid one accepted.
- Existing integration tests keep passing: the `/sparql` handler now forwards the caller's context, and anonymous requests stay public.
