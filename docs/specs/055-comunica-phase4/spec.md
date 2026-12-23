# Feature 055: The Comunica editor lists configured example queries and allows self-hosting (FR-HTML-08, phase 4)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/055-comunica-phase4` (feature 055)

---

## Problem Statement

[ADR 0079](../../adr/0079-comunica-editor.md) (feature 052, phase 3) put the per-tenant Comunica federated query editor in place at `/editor`, disabled by default, loading the pinned browser build from a pinned CDN URL on the Comunica project's host (`rdf.js.org`) — a deliberate deviation from [ADR 0025](../../adr/0025-federated-query-in-the-portal.md) decision 6, with the documented consequence that the editor needs network access to that host and does not work offline.

Phase 4 (this feature) closes two small gaps left by phase 3:

1. **The editor ignores the tenant's example queries.** Feature 034 (FR-SPARQL-04, [ADR 0061](../../adr/0061-example-queries-are-verified-against-the-store-when-the-build-opt-in-is-set.md)) lets a tenant configure example queries with a name and SPARQL; the `/sparql` page and the front page list them, but the editor — where a visitor would start from one — shows only a fixed default query.
2. **Self-hosting has no configuration surface.** A deployment that wants to serve the Comunica bundle from its own host (intranet, offline visitors, no third-party requests at run time) cannot say so: the script URL is derived from `comunica-version` alone.

## Goals

- The editor page lists the tenant's configured **example queries** (name, optional description, SPARQL) **next to the textarea**: a server-rendered list of links plus a small script that fills the textarea with the chosen example's SPARQL. **The page remains usable without JavaScript as a list of links**: each link points back at `/editor?query=…` and the handler pre-fills the textarea server-side.
- A **self-hosting option**: a new optional component **`scriptUrl` appended at the END** of `QueryEditor`/`QueryEditorProperties` (after `comunicaVersion`) that overrides the pinned CDN URL, so a deployment can serve the Comunica bundle from its own host; the editor page's **CSP allows that host instead** of `rdf.js.org`. **Default `null` keeps the CDN behaviour of feature 052 exactly.** All canonical-constructor call sites repo-wide are swept.
- **Tests**: the editor page contains the example queries with their names and queries; the no-JavaScript prefill via `?query=` works; an overridden script URL appears in the page and in the CSP; the default is unchanged; `script-url` binds from YAML and maps through the bootstrap; an invalid script URL fails the boot.
- Every existing test stays green.

## Non-Goals

- **Bundling the engine binary itself into the jar** (a webjar or a vendored script, so SPieGeL serves the pinned file out of the box): remains a later phase. Phase 4 only *points* the page at a deployment-served URL; the deployment serves the file itself.
- **Saved queries per user, server-side Comunica, result export**: named later phases, not phase 4.
- **The portal-wide source list** over every listed domain (ADR 0025 decisions 1–2) and **the polite `fetch`** of ADR 0025 decision 4: later phases.
- Changes to `/sparql`, the query policy, the front page, the example-queries feature (034) itself, or the CSP of the existing pages.
- A new endpoint kind or route: the editor stays at the fixed per-tenant path `/editor` of feature 052.

## User Stories

### Story 1: A visitor starts from one of the domain's example queries

**As a** visitor of a domain with the editor enabled
**I want** the editor page to list the domain's configured example queries next to the textarea, and choosing one to fill the textarea with its SPARQL
**So that** I can run the domain's own examples instead of writing a query from scratch

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `query-editor.enabled: true` and configured `examples`, when a visitor opens `/editor`, then the page contains an example-queries section listing each example with its name (and description when configured) next to the textarea
- [ ] **AC-1.2** Each example's SPARQL is carried in the page (a JSON data block the small script reads), so choosing an example fills the textarea without a page reload when JavaScript is available
- [ ] **AC-1.3** Without JavaScript the page remains usable as a list of links: each example links to `/editor?query=…` (URL-encoded SPARQL), and the handler pre-fills the textarea from the `query` request parameter
- [ ] **AC-1.4** A tenant without configured examples sees no example section, exactly as before phase 4

### Story 2: A deployment serves the Comunica bundle from its own host

**As an** operator of a deployment without access to `rdf.js.org` (intranet, offline visitors)
**I want** to point the editor at a Comunica bundle served from my own host
**So that** the editor works without any third-party request at run time

**Acceptance criteria:**

- [ ] **AC-2.1** Given `query-editor.script-url: "https://cdn.example.org/comunica/comunica-browser.js"`, the editor page loads the Comunica build from that URL instead of the pinned CDN URL
- [ ] **AC-2.2** The editor page's Content-Security-Policy allows the host of `script-url` instead of `rdf.js.org` (derived from the effective script URL, no separate CSP setting)
- [ ] **AC-2.3** When `script-url` is omitted (default `null`), the page and CSP are exactly those of feature 052: the pinned CDN URL built from `comunica-version`, CSP allowing `rdf.js.org`
- [ ] **AC-2.4** When `script-url` is not an absolute `https` URL, the boot fails at the mapping in the bootstrap, like an invalid `comunica-version`

### Story 3: A tenant that configures nothing changes nothing

**As an** operator of a deployment without the editor
**I want** `/editor` to keep answering 404 on every tenant that does not enable it
**So that** my domains are unaffected by the feature

**Acceptance criteria:**

- [ ] **AC-3.1** When a tenant does not configure `query-editor`, no route is registered and `/editor` answers 404, exactly as before feature 052
- [ ] **AC-3.2** Every existing test stays green

## Technical Design

- **`TenantConfiguration.QueryEditor(enabled, comunicaVersion, scriptUrl)`** — `scriptUrl` **appended as the LAST component** (feature 055 insertion position), so every existing positional argument keeps its meaning. The compact constructor defaults a blank `scriptUrl` to `null` and rejects a non-null value that is not an absolute `https` URL (fail fast, at the boot mapping); `comunicaScriptUrl()` returns `scriptUrl` when set, otherwise the pinned CDN URL built from `comunicaVersion` (feature 052 behaviour unchanged). `QueryEditor.DEFAULT` is now `new QueryEditor(false, DEFAULT_COMMUNICA_VERSION, null)`. `TenantProperties.QueryEditorProperties(Boolean enabled, String comunicaVersion, String scriptUrl)` likewise gains `scriptUrl` last. All canonical-constructor call sites repo-wide gained one trailing argument (swept: the `DEFAULT` constant, the bootstrap mapping, the integration-test tenants, the bootstrap mapping tests).
- **`ApplicationConfig.queryEditorOf(tenant)`**: passes `scriptUrl` through; an invalid script URL fails the boot at the mapping, like an invalid version.
- **`QueryEditorHandler`**: `serve` reads the optional `query` request parameter and pre-fills the textarea with it (the no-JavaScript path of the example links); the model gains `examples` (name, description, `url` = `/editor?query=` + URL-encoded SPARQL, encoded with `UriUtils.encodeQueryParam` like the front page) and `examplesJson` (one `{"name":…,"query":…}` object per example, escaped with the same `escapeJson` as the source list). The CSP is unchanged in shape: its script host is derived from `comunicaScriptUrl()`, so an overridden `script-url` puts its own host in `script-src` instead of `rdf.js.org`.
- **`editor.html`**: a new "Example queries" section between the form and the sources — a server-rendered `<ul>` of links (`th:href` the `/editor?query=…` URL, `data-example` index) with optional descriptions, plus a `<script type="application/json" id="example-queries">` data block; the existing inline wiring script gains a small block that fills the textarea from the data block when an example link is clicked (`preventDefault`). The Comunica `<script src>` comment now documents the self-hosting override.
- **`application.yml`**: the commented `query-editor` example gains `#   script-url: "https://data.example.org/comunica/comunica-browser.js"` with an updated explanation.

## Test Strategy

- `QueryEditorIntegrationTest` (web adapter, MockMvc, four tenants): the existing phase-3 tests unchanged in intent (disabled tenant 404; pinned CDN URL and source list; own pin; HEAD) — the default-tenant test now also proves the default is unchanged. New: the editor page contains the example queries with their **names and queries** (server-rendered list, JSON data block, `data-example` indices, `/editor?query=` links); `GET /editor?query=…` **pre-fills the textarea** (no-JavaScript path); a self-hosting tenant (`script-url` set) serves **its own script URL** in the page and allows **its host in the CSP**, with `rdf.js.org` absent from both.
- `QueryEditorBindingTest` (bootstrap): `query-editor.script-url` binds from YAML; absent (`null`) when not configured.
- `ApplicationConfigQueryEditorTest` (bootstrap): the mapping passes `script-url` through and `comunicaScriptUrl()` returns the override; the default pin and CDN URL are unchanged when `script-url` is omitted; an invalid script URL (e.g. `ftp://…`) fails the boot.
- **No browser test.** The small fill script is verified manually: enable `query-editor` on a tenant with `examples`, open `/editor`, click an example and check the textarea; repeat with JavaScript disabled and follow the link.
- **Later phases (not phase 4):** bundling the engine binary itself into the jar (ADR 0025 decision 6 in full); saved queries per user; server-side Comunica; result export; the portal-wide source list (ADR 0025 decisions 1–2); the polite `fetch` (ADR 0025 decision 4).
