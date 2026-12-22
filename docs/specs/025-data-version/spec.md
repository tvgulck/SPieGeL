# Feature 025: The data version in the dataset description, sitemap and entity tag (FR-META-01, FR-HTML-16)

**Status:** Draft
**Created:** 2026-12-21
**Branch:** `001-dereference-resource-as-rdf` (feature 025)

---

## Problem Statement

FR-META-01: the dataset description carries the version of the data (`pav:version` and its release date). FR-HTML-16: the sitemap carries the release date as `lastmod`. Until now the description held only fixed facts without a version, and the sitemap's `lastmod` was the compute date. This feature makes the version configured tenant metadata that flows into the description, the sitemap and the entity tag.

## Goals

- The tenant's dataset metadata gains **`version`** (e.g. `2026.01`) and **`release-date`** (ISO date), configured in YAML next to `title`/`description`/`publisher`/`licence`.
- The dataset description at `/.well-known/void` — and the front page RDF, which shares `datasetModel` — carries **`pav:version`** (plain literal) and **`pav:createdOn`** (an `xsd:date` literal) on the dataset resource, in the PAV namespace `http://purl.org/pav/` (prefix declared only when used).
- The sitemap's **`<lastmod>`** uses the configured release date, falling back to the compute date when absent.
- The dataset description's **weak ETag** now hashes the tenant id, the version, the release date and the serialised description, so a new version changes the tag.
- Without configuration nothing changes (existing behaviour and tests preserved).

## Non-Goals

- Deriving the version from the store (counting triples or reading a version graph): the version is configured metadata for now.
- Versioned URIs or content negotiation by version.

## User Stories

### Story 1: Know which version of the data you are looking at

**As a** data consumer or harvester
**I want** the dataset description to state the data version and release date
**So that** I can cite and cache the right version

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `version` and `release-date` When `GET /.well-known/void` as Turtle Then the dataset has `pav:version` and `pav:createdOn` with the configured values
- [ ] **AC-1.2** Given the same tenant When `GET /sitemap.xml` Then every `<lastmod>` equals the release date
- [ ] **AC-1.3** Given two configurations differing only in version When the description is requested Then the ETags differ
- [ ] **AC-1.4** Given a tenant without version When the description and sitemap are requested Then the behaviour is unchanged

## Technical Design

- `TenantProperties` and `TenantConfiguration.DatasetMetadata` gained `version` (String) and `releaseDate` (LocalDate), inserted after `licence` (before the derived `sparqlEndpoint`); position documented in the record javadoc. All canonical-constructor call sites updated (11 `DatasetMetadata`, 3 `TenantProperties`).
- `ApplicationConfig.datasetMetadataOf` maps the YAML keys; commented examples in `application.yml`.
- `DatasetDescriptionHandler.datasetModel` emits the PAV triples; `weakTag` hashes tenant id + version + release date + serialised description.
- `SitemapHandler` uses the release date for `lastmod` when configured.
- `TenantPropertiesBindingTest` (bootstrap) verifies the YAML binding of `version`/`release-date`.

## Test Strategy

- `DataVersionIntegrationTest` (5 tests): PAV triples in Turtle, front-page RDF, sitemap `lastmod` = release date, unconfigured tenant unchanged, ETag changes with version/release date.
- `TenantPropertiesBindingTest` (2 tests): YAML binding.
