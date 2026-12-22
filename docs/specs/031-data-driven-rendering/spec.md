# Feature 031: Data-dependent rendering rules for literal values (FR-HTML-06)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/031-data-driven-rendering` (feature 031)

---

## Problem Statement

FR-HTML-06: what a page shows adapts to the data — for example a map for a geometry, a tree for a concept scheme, a table for a collection, and measurements with their units. The rules look at the resource's type, the predicate, the predicate's own type and the value's datatype; they are configurable, with shared defaults that tenants can extend. Until now every literal value on the HTML pages (feature 005) was rendered as its lexical form: a date-time showed its full time, a boolean showed `true`/`false`, and a tenant could not change that without forking SPieGeL's templates. This feature is **phase 1**: a small rule engine that matches on the value's **datatype** or on the **predicate**, with two shipped default rules.

## Goals

- A tenant declares **rendering rules** in a new tenant setting `render-rules`: each rule has a **`renderer`** kind and exactly one selector — either a **`datatype`** (a full IRI or a prefixed name, matched against the literal's datatype) or a **`predicate`** (a full IRI or a prefixed name, matched against the statement's predicate).
- The renderer kinds of phase 1:
  - **`date`**: an `xsd:date` or `xsd:dateTime` literal renders as an ISO date only, `yyyy-MM-dd` (the time and any time zone offset are dropped);
  - **`boolean`**: an `xsd:boolean` literal renders as `yes`/`no` instead of `true`/`false` (both lexical forms, `true`/`false` and `1`/`0`, are recognised);
  - **`default`**: the literal's lexical form, as before — this is how a tenant **disables a shipped default** by redeclaring the same selector.
- The rules are **evaluated in order** when a literal value is rendered; the **first matching rule wins**. When **no rule matches**, the literal's lexical form is shown, exactly as before.
- SPieGeL ships **default rules**, active for every tenant that has not redeclared the same selector: a `date` rule for `xsd:date`, a `date` rule for `xsd:dateTime` and a `boolean` rule for `xsd:boolean`. A tenant **extends or overrides** them with its own rules, which are evaluated **before** the shipped defaults.
- A rule whose selector's prefix is not configured in the tenant's prefix map **matches nothing** — a misconfiguration the page must not fail on, as with the image properties of FR-HTML-14 and the layout rules of FR-HTML-03.
- The rules apply wherever a description is rendered as HTML: the document pages, the dataset description page (`/.well-known/void`) and the CONSTRUCT/DESCRIBE result pages of `/sparql`. RDF responses are unchanged; the embedded JSON-LD (FR-HTML-04) keeps the original lexical forms.
- The config is wired through `TenantProperties` → `ApplicationConfig` → `TenantConfiguration`, with a commented `application.yml` example.

## Non-Goals

- Matching on the resource's **type** or on the **predicate's own type** (the rest of FR-HTML-06): later phases.
- Renderer kinds beyond `date`, `boolean` and `default` — a map for a geometry, a tree for a concept scheme, a table for a collection, measurements with their units: later phases.
- Rendering rules on the front page, the portal page, the collection page or the `/sparql` editor page; rules for IRI values (only literal values are styled in phase 1).
- Localising the `yes`/`no` of the `boolean` renderer: phase 1 renders the fixed words `yes` and `no`.

## User Stories

### Story 1: See dates as dates and booleans as yes/no

**As a** visitor of a domain's data
**I want** an `xsd:dateTime` literal shown as a date only and an `xsd:boolean` literal shown as yes/no
**So that** the page reads like information, not like raw RDF

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant without rendering rules and a resource with `ex:created "2026-01-15T10:30:00"^^xsd:dateTime` When a client requests its document page with `Accept: text/html` Then the property table shows `2026-01-15`
- [ ] **AC-1.2** Given the same tenant and a resource with `ex:founded "2020-05-01"^^xsd:date` When the page is requested as HTML Then the table shows `2020-05-01`
- [ ] **AC-1.3** Given the same tenant and a resource with `ex:active "true"^^xsd:boolean` When the page is requested as HTML Then the table shows `yes`
- [ ] **AC-1.4** Given the same tenant and a resource with a plain string literal When the page is requested as HTML Then the table shows the string unchanged

### Story 2: Disable a shipped default

**As a** tenant
**I want** to switch off a shipped default rule for my domain
**So that** my pages keep the lexical forms where the default does not suit my audience

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant with the rule `{datatype: xsd:boolean, renderer: default}` (the prefixed name expanded with the tenant's prefix map) When a client requests a page with an `xsd:boolean` literal as HTML Then the table shows `true`/`false`, not `yes`/`no`
- [ ] **AC-2.2** Given the same tenant When the page shows an `xsd:dateTime` literal Then the shipped date rule still applies (only the redeclared selector is disabled)

### Story 3: Add a rule of my own

**As a** tenant
**I want** to style the values of one predicate, or of one datatype, my way
**So that** my domain's pages fit my data without forking SPieGeL

**Acceptance criteria:**

- [ ] **AC-3.1** Given a tenant with a rule whose `predicate` matches a statement When the page renders that statement's literal value as HTML Then the rule's renderer applies, whether or not a shipped default would also match
- [ ] **AC-3.2** When several rules match the same value Then the first rule in configuration order wins
- [ ] **AC-3.3** When a rule's selector prefix is not configured Then the rule matches nothing and the page renders without an error

## Technical Design

- `TenantProperties` (bootstrap) gains ONE component **`renderRules`** (`RenderRulesProperties`, a group record with `List<RenderRuleProperties> rules`; each rule `datatype`, `predicate`, `renderer`) — **appended after `hierarchy`** (which feature 030 appended after `dumps`), so every existing positional argument keeps its meaning (the lesson of the 021/022/023 semantic merge conflict). `ApplicationConfig.renderRulesOf` maps the rules; an invalid rule (no renderer or an unknown one, both or neither of datatype and predicate) fails the boot at the mapping, validated in the compact constructor of `TenantConfiguration.RenderRule`.
- `TenantConfiguration` gains the same single component **`renderRules`** (`RenderRules` with `List<RenderRule> rules`, `RenderRules.EMPTY` when none) **appended after `hierarchy`** (which feature 030 appended after `layouts`); all canonical-constructor call sites in the repo (main and test) gained one trailing argument.
- New `DataDrivenRendering.render(literal, predicateIri, rules, prefixes)` (web adapter, endpoint package): evaluates the tenant's rules in order, then the shipped defaults (`xsd:date` → `date`, `xsd:dateTime` → `date`, `xsd:boolean` → `boolean`), and returns the renderer's text or the literal's lexical form. A prefixed-name selector is expanded with the tenant's prefix map (unknown prefix → no match; a full IRI is used as it is). The `date` renderer takes the part of the lexical form before the `T`; the `boolean` renderer maps `true`/`1` to `yes` and `false`/`0` to `no`.
- `HtmlView` gains an overload of `of(…)` with `renderRules` appended; the literal branch of `valueViews` renders through `DataDrivenRendering` instead of `Literal.getString()`. `DocumentEndpointHandler.htmlResponse`, the HTML branch of `DatasetDescriptionHandler` and the CONSTRUCT/DESCRIBE HTML branch of `SparqlEndpointHandler` pass `tenant.renderRules()`.
- Commented `render-rules:` example in `application.yml` under the tenant.

## Test Strategy

- `DataDrivenRenderingIntegrationTest` (two tenants matched by host: one without rules, one disabling the boolean default with a prefixed-name selector): an `xsd:dateTime` literal renders as date-only, an `xsd:date` literal as its date, an `xsd:boolean` literal as `yes`, a plain string unchanged; the disabling tenant gets `true` again while the date default stays active. The assertions target the `<span>` elements of the property table, because the embedded JSON-LD (FR-HTML-04) keeps the original lexical forms.
- The full build stays green: every existing integration test that constructs `TenantConfiguration` or `TenantProperties` canonically passes one extra trailing `null`.
