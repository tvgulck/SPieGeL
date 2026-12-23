# Feature 085: Cross-endpoint successor document-URL mapping (FR-URI-09, the refinement ADR 0096 named)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/085-cross-endpoint-successor` (feature 085)

---

## Problem Statement

Phase 3 of FR-URI-09 (feature 068, ADR 0096) mapped the successor link of the withdrawn-status banner to the successor's document URL with the **serving endpoint's templates only** — the same mapping ADR 0038 uses for a move's `Location` — and named the cross-endpoint mapping explicitly as a later refinement, in both ADR 0096's consequences and this spec line's non-goals: "trying every document endpoint of the tenant (as the sitemap's `ResourceToDocumentMapper` does for its own purpose) is a possible later refinement".

That refinement is this feature. A tenant routinely configures several document endpoints with different resource URI templates — a different path pattern per concept kind, or an absolute template on another host than the tenant's base — and a withdrawn resource's successor frequently lives under one of those other patterns. Under phase 3 the banner kept the raw successor URI in exactly those cases, so a visitor following the link landed on a bare `id` URI, or on a URI on another host, instead of on the successor's document page — the outcome phase 3 set out to remove. The mapping must stay the one ADR 0038 defines, the candidate order must be deterministic with the serving endpoint first, the raw-URI fallback must stay, and the RDF answers and property rows must not move.

## Goals

- **Map the successor link cross-endpoint**: the serving endpoint first, then every other **document** endpoint of the same tenant that carries a resource URI template and a path, in configuration order; the first match wins.
- **Keep the raw-URI fallback**: a successor that no endpoint matches keeps its own URI, exactly like a move's `Location` (ADR 0038).
- **Keep the mapping arithmetic identical** to ADR 0038's — one shared template arithmetic in `ResourceUriTemplates`, no second mapping logic; document URLs are formed on the tenant's base, as before.
- **Keep the order's existing meanings**: the serving endpoint wins over later candidates, so every behaviour phase 3 pinned keeps its meaning, including the identity mapping of an `ns` endpoint (a term's successor that is another term of the same document keeps working as the anchor).
- **Keep the RDF answers, the ordinary property rows, the cache keys and the entity tags unchanged**; the mapping is a rendering concern of the HTML banner only.
- **No `HtmlView` change, no new configuration, no shared-file change**: the handler passes the mapper as feature 068 already does; the shared configuration records and the bootstrap are untouched.

## Non-Goals

- **The move's `301` `Location` mapping**: it keeps the serving-endpoint-only mapping of ADR 0038; aligning it cross-endpoint is a possible later refinement, not smuggled into this feature.
- **Mapping status-value IRIs or the ordinary property rows**: only the successor link inside the banner is mapped; every other IRI value on the page keeps its raw URI (an addition, not a replacement).
- **The dataset description and the SPARQL result pages**: they pass no mapper (no document endpoint whose templates could map the successor), so the raw URI is kept there, as in phase 3.
- **A cross-tenant mapping**: only the endpoints of the same tenant are candidates.
- **Collection endpoints as candidates**: they are deliberately excluded. ADR 0096 says document endpoints; a collection page is a list, not the successor's document page. This alternative was considered and rejected during central integration.
- **Changes to `HtmlView`, the templates, the interface-texts bundles, the shared configuration records or the bootstrap**: any new setting would have had to be module-local with documented defaults; this feature needs none.

## User Stories

### Story 1: Follow a successor link that lives under another endpoint's pattern or on another host

**As a** visitor following a successor link on a withdrawn resource's page
**I want** the link to lead to the successor's document page whenever any endpoint of the tenant serves it
**So that** I land on a page rather than on a bare `id` URI or a URI on another host

**Acceptance criteria:**

- [ ] **AC-1.1** Given a withdrawn resource whose successor matches the serving endpoint's resource template, when the HTML page is rendered, then the banner's successor link is the serving endpoint's document URL — even when another endpoint with the same resource template is configured later (the serving endpoint wins)
- [ ] **AC-1.2** Given a successor that matches no template of the serving endpoint but another endpoint's resource template (a different path pattern), then the banner's successor link is that other endpoint's document URL instead of the raw URI
- [ ] **AC-1.3** Given a successor on another host that matches an endpoint whose resource template is absolute on that host, then the banner's successor link is that endpoint's document URL, formed on the tenant's base like every document URL
- [ ] **AC-1.4** Given a successor that no endpoint of the tenant matches, then the banner keeps the raw successor URI — the same fallback ADR 0038 uses for a move's `Location`
- [ ] **AC-1.5** Given a successor that several candidate endpoints match, then the first in configuration order wins, deterministically
- [ ] **AC-1.6** Given a successor that matches only a collection endpoint's resource template, then the banner keeps the raw successor URI: collection endpoints are not document-URL candidates

### Story 2: The mapping stays a rendering concern of the banner only

**As a** consumer of the RDF answers and the page's property rows
**I want** the successor triple and its raw URI to stay exactly as the store returns them
**So that** machine consumption and the ordinary rows are unaffected by the banner's link mapping

**Acceptance criteria:**

- [ ] **AC-2.1** Given a withdrawn resource with a successor, when the description is negotiated as Turtle, then the answer carries the raw successor triple and no mapped document URL
- [ ] **AC-2.2** Given the HTML page, then the successor triple keeps its ordinary property row with the raw URI, next to the banner's mapped link (an addition, not a replacement)
- [ ] **AC-2.3** Given a hash-URI document that describes all its fragments, then each withdrawn term's per-term banner uses the same cross-endpoint mapper as the document-level banner, and a term whose successor is another term of the same document keeps the anchor in the same document (the identity mapping of the `ns` endpoint)

## Technical Design

- **`SuccessorDocumentUrlMapper`** (new, package `…adapter.in.rest.endpoint`, module-local): built per serving endpoint at handler construction, so the candidate list is fixed per boot. Candidates: the serving endpoint first, then every other endpoint of `tenant.endpoints()` with `Kind.DOCUMENT`, a non-null resource template and path, in configuration order (the serving endpoint is not tried twice). `documentUrlOf(successorUri)` returns the first candidate's mapped document URL, or the successor URI itself when no candidate matches. Endpoints without a resource template (`sparql`, `page`, `redirect`, …) and collection endpoints are never candidates; collection inclusion was considered and rejected because it would broaden ADR 0096's document-endpoint scope.
- **`ResourceUriTemplates`** gains `documentUrlIfMatches(tenant, endpoint, uri)`: the same template arithmetic as `documentUrlOf`, returning `null` when the URI does not match the endpoint's resource template (or the endpoint has none), so a caller can try the next endpoint. `documentUrlOf` delegates to it and returns the URI itself on a non-match, exactly as before — a move's `301` `Location` and the collection handler keep their behaviour byte-identical.
- **`DocumentEndpointHandler`** builds the mapper in its constructor (`SuccessorDocumentUrlMapper.of(tenant, endpoint)`) and `successorDocumentUrl` delegates to it; the same `this::successorDocumentUrl` method reference is passed to `HtmlView.of` and to `fragmentsOf`, so the document-level banner and the per-term banners share one mapping. The handler's public constructor and `describe` signatures are unchanged.
- **`HtmlView` is not changed**: it already applies the given `Function<String, String>` mapper to the successor link and keeps the raw URI when the mapper is absent or returns `null`.
- **No configuration changes**: `TenantConfiguration`, `EndpointConfiguration` and the bootstrap are untouched; the mapper reads only the tenant's existing endpoint list.

## Test Strategy

- **`SuccessorDocumentUrlMapperTest`** (unit, no Spring): 9 tests — the serving endpoint first (over a later alias endpoint with the same resource template), another endpoint's pattern, another host, the raw-URI fallback (another host and the tenant's own host), several candidates resolved by configuration order, the identity mapping of an `ns` endpoint, a serving endpoint outside the tenant's list, exclusion of a matching collection endpoint, and `documentUrlOf`'s unchanged fallback contract next to `documentUrlIfMatches`' `null`.
- **`CrossEndpointSuccessorIntegrationTest`** (REST adapter, MockMvc, the real `GetResourceService` on a stub repository, like the feature 060/068 tests): 7 tests on one tenant with seven endpoints (serving `/doc/{concept}/{id}`, an alias with the same resource template, a unique `zaak` pattern, the same `persoon` template twice, an absolute template on another host, an `ns` endpoint in the all-fragments mode) — the five Story 1 scenarios end to end through the rendered banner, the untouched Turtle answer and property row, and the per-term banners of a hash-URI document (cross-endpoint successor and identity anchor).
- **All pre-existing REST tests stay green unchanged** (`WithdrawnResourcesIntegrationTest`, `WithdrawnPhase3IntegrationTest`, `HashUriFragmentsIntegrationTest`, `MovedAndRemovedIntegrationTest`, the collection and interface-texts tests, …): their successors either match the serving endpoint first or match no endpoint at all.
- **Module build**: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest -am` — the feature adds 9 unit tests and 7 MockMvc integration tests; all pre-existing REST tests stay green unchanged. Central integration verifies the complete reactor after the feature branches are combined.
