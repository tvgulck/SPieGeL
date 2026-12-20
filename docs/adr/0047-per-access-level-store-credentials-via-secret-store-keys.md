# 0047. Each access level maps to its own read-only store credentials per data source, resolved by key from the platform's secret store and sent as a Basic Authorization header

- **Status:** Accepted (implemented in feature 020, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-AC-03 requires that each access level can map to separate, read-only credentials per data source. ADR 0028 decision 6 already forbids secrets in the configuration: they are referenced by key and resolved from the platform's secret store. Feature 010 made the caller's effective access level available in the web adapter; it had to reach the outbound adapters.

## Decision

- `UserContext` carries the **effective access level** (computed by the inbound `AuthenticationFilter` from the tenant's role-to-level mapping, FR-AC-02); anonymous callers are `public`.
- A data source configures **`level-credential-keys`** (level name → secret-store key); `credential-key` is the fallback. A new outbound port **`SecretStore`** resolves keys to `username:password` secrets; the bootstrap bean reads `SPIEGEL_SECRET_<KEY>` from the environment.
- `SparqlQueryPort` and `SparqlEndpointRepository` resolve the caller's level to a key and send the secret as a Basic `Authorization` header on every store request; no key/secret means no header. The `/sparql` handler forwards the caller's `UserContext`; front-page blocks and statistics stay public.

## Consequences

- The store's graph permissions are the single enforcement point; SPieGeL queries with the read-only account matching the caller's level and never holds write credentials.
- Adding a level's credentials is a configuration change plus a secret in the store; rotating is the store's concern.
- Per-level bearer tokens or per-graph query rewriting are not needed now and remain open.
