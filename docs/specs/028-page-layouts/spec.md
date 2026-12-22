# Feature 028: A own page layout per kind of resource or URI pattern (FR-HTML-03)

**Status:** Draft
**Created:** 2026-12-22
**Branch:** `feature/028-page-layouts` (feature 028)

---

## Problem Statement

FR-HTML-03: a domain can give a kind of resource, or a URI pattern, its own page layout. Until now every HTML document page (feature 005) was rendered with the one `description` template — a SKOS concept, a catalogue and an organisation all looked the same, and a tenant could not give, say, its concepts a compact table without forking SPieGeL's templates.

## Goals

- A tenant declares **layout rules** in a new tenant setting `layouts`: each rule has a **`template`** (a Thymeleaf template name) and exactly one selector — either a **`type`** (a full IRI or a prefixed name, matched against the `rdf:type`s of the described resource) or a **`pattern`** (a Java regex matched against the entire resource URI).
- The rules are **evaluated in order** on the HTML document page; the **first matching rule wins** and its template renders the page. When **no rule matches**, the default **`description`** template renders the page, exactly as before.
- A rule whose type's prefix is not configured in the tenant's prefix map **matches nothing** — a misconfiguration the page must not fail on, as with the image properties of FR-HTML-14.
- SPieGeL ships one **alternative example template** next to `description.html`: **`description-compact.html`**, a variant with a compact table (values inline, comma-separated, no nested blocks), with the same machine-readable head (FR-HTML-04, FR-HTML-17). Its marker is the class `description-compact` on the table.
- List pages (ADR 0015) keep the default template; RDF responses are unchanged.
- The config is wired through `TenantProperties` → `ApplicationConfig` → `TenantConfiguration`, with a commented `application.yml` example.

## Non-Goals

- Layout rules on the other handlers that render the `description` template (the dataset description page, the CONSTRUCT/DESCRIBE result pages of `/sparql`): only the document endpoint selects a template in this feature.
- Layout rules for list pages, the front page, the portal page or the `/sparql` editor page.
- Per-rule template parameters or data-dependent rendering inside a template (FR-HTML-06): a rule only selects a template.
- Shipping more than one alternative template: tenants add their own templates to the classpath later.

## User Stories

### Story 1: Give a kind of resource its own layout

**As a** tenant
**I want** resources of a configured type rendered with their own template
**So that** a concept page can look different from an organisation page

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with a layout rule `{template: description-compact, type: skos:Concept}` (with the `skos` prefix configured) and a resource with `rdf:type skos:Concept` When a client requests its document page with `Accept: text/html` Then the page is rendered with `description-compact` (it carries the marker `class="description-compact"`)
- [ ] **AC-1.2** When the rule's `type` is a full IRI instead of a prefixed name Then it matches the same `rdf:type`
- [ ] **AC-1.3** When the rule's type prefix is not configured Then the rule matches nothing and the page renders with the default template, without an error

### Story 2: Give a URI pattern its own layout

**As a** tenant
**I want** resources whose URI matches a configured regex rendered with their own template
**So that** a whole section of my URI space can share a layout

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant with a layout rule `{template: description-compact, pattern: "https://data\.example\.org/id/organisatie/.*"}` When a client requests the document page of `https://data.example.org/id/organisatie/42` as HTML Then the page is rendered with `description-compact`, even when its type matches no rule
- [ ] **AC-2.2** The regex must match the **entire** resource URI (`Pattern.matches` semantics)

### Story 3: Keep the default layout when nothing matches

**As a** visitor
**I want** pages without a matching rule to render as before
**So that** existing domains keep their pages unchanged

**Acceptance criteria:**

- [ ] **AC-3.1** Given a tenant with layout rules and a resource that matches none of them When a client requests its document page as HTML Then the page is rendered with the default `description` template
- [ ] **AC-3.2** Given a tenant without any layout rules Then every document page renders with the default `description` template, exactly as before feature 028
- [ ] **AC-3.3** When several rules match Then the first rule in configuration order wins

## Technical Design

- `TenantProperties` (bootstrap) gains ONE component **`layouts`** (`LayoutsProperties`, a group record with `List<LayoutRuleProperties> rules`; each rule `template`, `type`, `pattern`) — **appended after `labelSources`** (which feature 027 appended after `imageHosts`), like `TenantConfiguration`, so every existing positional argument keeps its meaning (the lesson of the 021/022/023 semantic merge conflict). `ApplicationConfig.layoutsOf` maps the rules; an invalid rule (no template, both or neither of type and pattern, an invalid regex) fails the boot at the mapping, validated in the compact constructor of `TenantConfiguration.LayoutRule`.
- `TenantConfiguration` gains the same single component **`layouts`** (`Layouts` with `List<LayoutRule> rules`, `Layouts.EMPTY` when none) **appended after `labelSources`**; all canonical-constructor call sites in the repo (main and test) gained one trailing argument.
- New `PageLayouts.selectTemplate(layouts, model, rootUri, prefixes)` (web adapter, endpoint package): collects the `rdf:type` IRIs of the root resource from the description graph, expands a rule's prefixed-name type with the tenant's prefix map (unknown prefix → no match; a full IRI is used as it is), matches a rule's pattern with `Pattern.matches` against the entire resource URI, and returns the first matching rule's template or `PageLayouts.DEFAULT_TEMPLATE` (`description`).
- `DocumentEndpointHandler.htmlResponse` asks `PageLayouts` for the template (list pages keep the default, checked with `HydraListPage.isListPage`) and processes that template instead of the fixed `description`. The template view is unchanged, so every shipped and tenant template sees the same model.
- New template `description-compact.html`: the same `<head>` as `description.html` (canonical, alternates, JSON-LD, Open Graph, schema.org) and a compact body — header with title and types, one table with the class `description-compact` whose rows render their values inline and comma-separated, the licence footer. Images render as plain links in the compact layout.
- Commented `layouts:` example in `application.yml` under the tenant.

## Test Strategy

- `PageLayoutsIntegrationTest` (one tenant, matched by host, with a type rule and a URI-pattern rule, both selecting `description-compact`): a resource of the configured type renders with the alternative template (marker `class="description-compact"`); a resource whose URI matches the pattern rule renders with it too; a resource matching no rule renders the default template (marker absent).
- The full build stays green: every existing integration test that constructs `TenantConfiguration` or `TenantProperties` canonically passes one extra trailing `null`.
