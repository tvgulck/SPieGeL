# Feature 052: A Comunica federated query editor (FR-HTML-08, phase 3 minimal)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/052-comunica-editor` (feature 052)

---

## Problem Statement

[ADR 0025](../../adr/0025-federated-query-in-the-portal.md) decides that federated queries are offered in the portal and run by **Comunica in the visitor's browser**: SPieGeL runs no federated query on the server, and `/sparql` keeps refusing `SERVICE` ([ADR 0011](../../adr/0011-query-policy.md)). FR-HTML-08 wants the portal page to offer a SPARQL editor that queries the listed domains' public endpoints together, and open question 37 expects each domain host to have a SPARQL editor of its own — the same editor, with Comunica as its engine instead of a single endpoint (ADR 0025, decision 3).

Phase 3 (minimal) puts the **per-tenant editor** in place: an optional editor page on a domain's own host, disabled by default, that serves a SPARQL query textarea and a results area, wired to Comunica for client-side federated querying over the tenant's published sources. It is the smallest step that makes the ADR 0025 architecture real and manually testable in a browser; the portal-wide source list, saved queries, server-side Comunica and result export are later phases.

## Goals

- An optional per-tenant setting **`query-editor`** (`enabled`, `comunica-version`), appended as ONE group record at the END of `TenantConfiguration`/`TenantProperties`; **disabled by default**, which preserves today's behavior exactly: a tenant that configures nothing answers **404** on the editor path, like before feature 052.
- When enabled, the tenant serves an **editor page at `/editor`** (registered per tenant next to the sitemap and `robots.txt`, outside the endpoint kinds): an HTML page with a **SPARQL query textarea** and a **results area**, wired to Comunica in the visitor's browser.
- The tenant's **source list** — the URLs of its `sparql` endpoints — is **serialized into the page as a JSON data block** the client script reads, so the client can query the tenant's published sources without any server round-trip.
- **Comunica is loaded from a pinned CDN URL** built from `comunica-version` (default pin **5.2.0**, the release ADR 0025 names for its federated-query robustness), on the Comunica project's build host (`rdf.js.org`). Phase 3 deliberately does **not** add a heavy webjar; the deviation from ADR 0025 decision 6 (self-hosted) and the **offline limitation** are documented here and in ADR 0079.
- **Server-side tests only**: a disabled tenant gets 404; an enabled tenant gets 200 with the editor markup, the pinned Comunica URL and the serialized source list. **No browser test** — client-side federation is verified manually (see Test Strategy).
- Every existing test stays green.

## Non-Goals

- **Portal-wide federation** (the editor on the umbrella host querying every listed domain's endpoint, ADR 0025 decisions 1–2): phase 3 serializes only the tenant's own `sparql` endpoints; document endpoints are URI templates, not queryable sources, so they are not serialized. The portal-wide source list is a later phase.
- **Saved queries, server-side Comunica, result export**: named later phases, not phase 3.
- **The polite `fetch`** of ADR 0025 decision 4 (bounded parallelism, `Retry-After` honouring, overall time-out): phase 3 loads Comunica with its defaults; the polite fetch is a later phase.
- **Self-hosting the pinned Comunica build** (ADR 0025 decision 6): phase 3 loads it from the Comunica project's host; serving the pinned file from SPieGeL's own host is a later phase.
- A new endpoint **kind**: the editor is registered per tenant at a fixed path like the sitemap and `robots.txt`, not as a configurable endpoint kind.
- Changes to `/sparql`, the query policy, rate limits or the CSP of the existing pages.

## User Stories

### Story 1: A visitor queries a domain's published sources from its own host

**As a** visitor of a domain
**I want** an editor page on the domain's host where I can write a SPARQL query and see the results
**So that** I can explore the domain's data without installing anything

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `query-editor.enabled: true`, when a visitor opens `/editor`, then the tenant answers 200 with an HTML page holding a SPARQL query textarea and a results area
- [ ] **AC-1.2** The page loads Comunica from the pinned CDN URL built from `query-editor.comunica-version` (default `5.2.0`), and only when the editor is opened
- [ ] **AC-1.3** The page carries the tenant's source list — the URLs of its `sparql` endpoints — as a JSON data block, so the client script can federate over them

### Story 2: A tenant that configures nothing changes nothing

**As an** operator of a deployment without the editor
**I want** `/editor` to answer 404 on every tenant that does not enable it
**So that** my domains are unaffected by the feature

**Acceptance criteria:**

- [ ] **AC-2.1** When a tenant does not configure `query-editor`, then no route is registered for it and `/editor` answers 404, exactly as before feature 052
- [ ] **AC-2.2** When a tenant enables `query-editor` with only `enabled: true`, then the default pin `5.2.0` applies
- [ ] **AC-2.3** When `comunica-version` is not a pinned release version (e.g. `latest`), then the boot fails at the mapping in the bootstrap

## Technical Design

- **`TenantConfiguration.QueryEditor(enabled, comunicaVersion)`** — one group record **appended as ONE component at the END** (after `cacheRefresh` of feature 048), with `QueryEditor.DEFAULT` (disabled, pin `5.2.0`), a compact constructor that defaults a blank version to the pin and rejects a version that is not a pinned release number, and `comunicaScriptUrl()` deriving the pinned CDN URL; `TenantProperties.QueryEditorProperties(Boolean enabled, String comunicaVersion)` likewise at the end of `TenantProperties`. All canonical-constructor call sites repo-wide gained one trailing argument (47 sites swept: 33 `TenantConfiguration` sites in the web-adapter tests, 7 `TenantProperties` sites in the bootstrap tests, 7 convenience-constructor delegations and the bootstrap mapping).
- **`QueryEditorHandler`** (web adapter, `endpoint` package) at the fixed path **`/editor`**: serves the `editor` Thymeleaf template with the tenant's title, the pinned Comunica URL, the serialized source list and a default query; answers HEAD with the GET's headers and Content-Length (feature 039/047); sets a Content-Security-Policy of `default-src 'self'; script-src 'self' 'unsafe-inline' https://rdf.js.org; connect-src 'self' https:; img-src 'self'` — the pinned build host in `script-src`, https endpoints in `connect-src` for the federation traffic.
- **`editor.html`** (template): the query textarea, a results area, the source list as a `<script type="application/json" id="sources">` data block (JSON-escaped, `<` escaped so the block cannot break out of its element), the pinned Comunica `<script src>` and a small inline wiring script that runs the query through Comunica's RDF/JS `QueryEngine` and renders the bindings as a table with clickable IRIs.
- **`EndpointRouteRegistrar.registerQueryEditor(tenant)`**: called per tenant next to `registerSitemap`/`registerRobots`; registers the handler **only when `tenant.queryEditor().enabled()`** — a disabled tenant gets no route, so the fallback answers 404.
- **`ApplicationConfig.queryEditorOf(tenant)`**: maps the properties (disabled with the default pin when absent; the default pin when the version is omitted; an invalid version fails the boot at the mapping, like an invalid layout rule). A commented `application.yml` example ships the tenant setting.

## Test Strategy

- `QueryEditorIntegrationTest` (web adapter, MockMvc, three tenants): a disabled tenant answers **404** on `/editor`; an enabled tenant answers **200** with the editor markup (textarea, results area), the **pinned Comunica URL** (`…/v5.2.0/…`) and the **serialized source list** (`{"type":"sparql","value":"https://…/sparql"}`), and a CSP that allows the pinned build host; an enabled tenant with its own pin serves that version's URL; HEAD answers with the GET's Content-Length and an empty body.
- `QueryEditorBindingTest` (bootstrap): the YAML keys `query-editor.enabled` and `query-editor.comunica-version` bind; absent when not configured.
- `ApplicationConfigQueryEditorTest` (bootstrap): the mapping is disabled with the default pin when absent, maps the configured values, applies the default pin when the version is omitted, and fails the boot on an invalid version.
- **No browser test.** Client-side federation (the inline script driving Comunica over the serialized sources) is **verified manually**: enable `query-editor` on a tenant with a `sparql` endpoint, open `/editor` in a browser with network access to `rdf.js.org`, run a query and check the results table. Offline, the page still renders but the Comunica script does not load and the editor cannot run — the documented limitation of phase 3.
- **Later phases (not phase 3):** saved queries; server-side Comunica; result export; the portal-wide source list over every listed domain (ADR 0025 decisions 1–2); the polite `fetch` of ADR 0025 decision 4; self-hosting the pinned Comunica build (decision 6).
