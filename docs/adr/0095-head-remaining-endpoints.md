# 0095. Verify the exact Content-Length of HEAD on the remaining endpoints

- **Status:** Accepted (implemented in feature 067, branch `feature/067-head-remaining-endpoints`)
- **Date:** 2026-12-23

## Context

FR-CN-09 and AC-3.10 require a `HEAD` request to return the same status and headers as `GET` on the same URL, including `Content-Length`, with an empty body. Link checkers and monitoring tools rely on that length to verify a resource without downloading it, and RFC 9110 §9.3.2 allows a `Content-Length` in a `HEAD` response only when it equals the length the corresponding `GET` would have sent. ADR 0066 (feature 039) introduced the `HeadContentLength` helper for the document endpoint, the dataset description, the front page and the SPARQL endpoint; feature 067 was scoped to apply the same helper to the remaining endpoints — collection, search, events, portal, sitemap and robots — so that each answers `HEAD` with the exact `Content-Length` of its `GET`, verified by a test per endpoint.

When the feature was implemented on the mainline (`001-dereference-resource-as-rdf` at `c5406c2`), the handler changes turned out to have landed already: feature 047 (ADR 0074, commit `5b35054`) had applied the helper to exactly these six endpoints — and to the static resources — and no handler anywhere still answers `HEAD` with `response.body(null)`. The genuine gap was verification: feature 047 pinned the `HEAD` behaviour of the collection, search and events endpoints with tests, but the portal, sitemap and robots endpoints had no `HEAD` assertions, although spec 047's AC-1.4 named them.

## Decision

- **No handler changes.** The application of `HeadContentLength` decided in ADR 0074 is confirmed complete for the six endpoints of this feature's scope: the collection handler at its three answer points (the RDF branches of the subject-bound and the query collection — the framed JSON-LD variants as `byte[]`, the other formats through the model overload — and the shared HTML branch through the `String` overload), search, events and portal each through the `String` overload for HTML and the model overload for their RDF graph, sitemap and robots through the `String` overload. Re-applying the helper would have been a no-op, so the handlers are untouched. The endpoints of feature 039 and the static resources stay untouched as well; any further work on static resources is a separate later feature.
- **The missing verification is added**, in the style of the feature 047 assertions: `PortalIntegrationTest` (the portal as an HTML page and as an RDF `dcat:Catalog`) and `SitemapAndRobotsIntegrationTest` (`/sitemap.xml` and `/robots.txt`) each assert that the `GET` carries a `Content-Length` equal to its body length, that the `HEAD` on the same URL answers the same status with the same `Content-Length`, and that the `HEAD` body is empty. Every endpoint of the feature's scope is now pinned by a test.
- **No new configuration.** The feature introduces no configuration property and needs no bootstrap wiring. Had any configuration been indispensable, it would have had to be module-local with documented defaults: the shared configuration records (`TenantConfiguration`, `TenantProperties`, `EndpointConfiguration`, `EndpointProperties`, `DataSourceProperties`, `EventPublishing`, `ApplicationConfig`) and the bootstrap wiring are out of scope for a feature branch, and the required wiring would have been described here for central integration instead.

## Consequences

- Every `GET` endpoint in the feature's scope carries an exact `Content-Length` and answers `HEAD` with that same length, the same status and an empty body — now pinned by tests for all six endpoints — so link checkers and monitoring tools can verify any published URL without transferring it.
- The feature delivers verification and documentation rather than handler changes; the deviation from the original task text, which assumed the helper was not yet applied to these endpoints, is recorded here and in spec 067.
- Central integration must add the navigation entries for ADR 0095 and spec 067 (`mkdocs.yml`, `docs/adr/README.md`); no `application.yml` example is needed, because the feature adds no configuration.
