# Feature 015: Discovered content blocks on the front page (FR-HTML-09)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 015)

---

## Problem Statement

FR-HTML-02 wants the front page to show the content blocks discovered in the domain's data (FR-HTML-09): DCAT catalogues with their datasets, SKOS concept schemes, and classes — generated, not maintained by hand. Feature 013 delivered the page shell with configured facts and links; this feature adds the discovered blocks. Each block is a query declared in configuration, with shared defaults a tenant can reorder, disable, override or extend. Blocks run at the *public* access level, bounded, with a timeout, and cached (NFR-OPS-03); empty blocks are not shown and a failed block does not break the page.

## Goals

- **Blocks are tenant configuration**: `blocks: [{name, query, limit}]` per tenant; `limit` (default 100, at most 1000) bounds the entries. When the tenant configures no blocks, the shared defaults apply: **Catalogues** (`dcat:Catalog`), **Concept schemes** (`skos:ConceptScheme`), **Classes** (`rdfs:Class` UNION `owl:Class`), each `SELECT ?s ?label …` with an optional `rdfs:label`, ordered by subject, limit 100.
- The `page` endpoint (feature 013) renders the blocks as HTML sections: each entry links to its subject URI (the first result variable) and is labelled by `?label` chosen by the tenant's language priority (FR-HTML-10), else the URI. **Empty blocks are not shown.** A block whose query fails (policy violation or store error) shows the block name with a "could not be loaded" note; the other blocks still render.
- Each block query is **policy-checked like any caller's query** (ADR 0011) and run on the endpoint's data source (its own `data-source` or the tenant's default) at the **public access level** (`anonymous`, no roles), with the binding's time-out and `min(limit, maxResults)` as the result ceiling.
- Block results are **cached for the boot** (in-memory per handler, NFR-OPS-03): the page is served from the cache, a store failure never makes a visitor wait after the first attempt.
- RDF answers of the page are unchanged (the dataset description). The validator requires a name and a query per block and a limit between 1 and 1000.

## Non-Goals

- Blocks with their own paging (`vl-pager`) or search: entries are capped by `limit`; paging of long blocks is a follow-up.
- Nested block content (datasets *inside* a catalogue on the front page): each entry links to its subject page, where the description shows the datasets.
- Refreshing blocks in the background while serving the previous version (NFR-PERF-02's full form): results are cached per boot.
- Per-block access levels: blocks always run public.

## User Stories

### Story 1: See what a domain holds

**As a** visitor
**I want** the front page to list the domain's catalogues, thesauri and classes, each linking to its page
**So that** I can start from what exists instead of a blank search

**Acceptance criteria:**

- [ ] **AC-1.1** Given the default blocks When `GET /` as HTML Then sections for the non-empty blocks appear, each entry a link to its subject with its label (language priority) or URI
- [ ] **AC-1.2** Given a block whose query returns no rows When `GET /` Then that block is not shown
- [ ] **AC-1.3** Given a block whose query fails When `GET /` Then the page still returns `200`, shows that block's name with a failure note and the other blocks
- [ ] **AC-1.4** Given a tenant with `blocks:` configured When `GET /` Then exactly those blocks run (defaults replaced), each bounded by its `limit`
- [ ] **AC-1.5** When `GET /` with an RDF `Accept` Then the dataset description, no blocks
- [ ] **AC-1.6** Given a block query violating the query policy When the page renders Then the block is reported as failed, not executed

## Technical Design

- `TenantProperties.blocks` (`BlockProperties(name, query, limit)`) → `ApplicationConfig.blocksOf` → `TenantConfiguration.blocks` (`Block(name, query, limit)`), with `TenantConfiguration.DEFAULT_BLOCKS` as the shared default; `ConfigurationValidator` checks name, query and limit.
- `EndpointRouteRegistrar.registerPage` resolves the endpoint's `DataSourceBinding` (own `data-source` or the tenant default; `null` when none) and passes it to `PageEndpointHandler`.
- `PageEndpointHandler` runs each block once per boot (`ConcurrentHashMap` cache keyed by block name): `QueryPolicy.check`, then `binding.queryPort().execute(UserContext.of("anonymous", Set.of()), …)` with the binding's timeout and `min(limit, maxResults)`; rows are grouped by the first variable, `?label` literals chosen by `tenant.languages()` priority. The model gets `blocks: [{name, failed, entries: [{uri, label}]}]`; `frontpage.html` renders non-empty, non-failed blocks and failure notes.

## Test Strategy

- `FrontPageBlocksIntegrationTest`: blocks rendered with label links and language priority (`nl` beats `en`), unlabelled subject shown as URI, empty block hidden, failed block noted while others render, RDF answer still the dataset description.
- `ConfigurationValidatorTest`: a block without name or query, or with a limit outside 1–1000, is refused.
