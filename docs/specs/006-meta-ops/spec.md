# Feature 006: Dataset description, licence references, health and metrics (fase-1 meta/ops)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 006)

---

## Problem Statement

A domain served by SPieGeL needs to be findable and operable, not only readable: a consumer must find its licence without asking (FR-META-02), an umbrella catalogue must be able to harvest a dataset description (FR-META-01), and an operator must see whether the configured data sources actually answer (NFR-OPS-04) and how the service is used per tenant (NFR-OPS-05). This feature delivers the fase-1 slice of that: the fixed, configuration-driven facts. Derived statistics (VoID partitions, triple counts, VoID at `/.well-known/void` from the data) and the `/sparql` service description (FR-META-03) are later features.

## Goals

- **Licence (FR-META-02).** The tenant declares its licence as an IRI in the YAML configuration. Every response of the tenant carries it as `Link: <licence>; rel="license"` (RFC 8288), and every HTML page shows it in the footer.
- **Dataset description (FR-META-01).** Every tenant serves a DCAT/VoID description at `/.well-known/void`, as the VoID specification proposes: a `void:Dataset` and `dcat:Dataset` with `dct:title`, `dct:description`, `dct:publisher`, `dct:license`, `void:uriSpace`, and — when the tenant's default data source is a SPARQL endpoint — that endpoint as a `dcat:DataService` with `dcat:endpointURL`. The description is built from configuration alone, so it answers without touching a data source, and it is negotiated like a document: all RDF formats plus HTML (feature 005), format suffixes, `Link` alternates and a weak `ETag` with `304` revalidation.
- **Health (NFR-OPS-04).** The actuator's `/admin/health` includes an indicator that sends an `ASK` query with a short time-out to every configured SPARQL data source and reports each by name; the overall status is `UP` only when every source answers.
- **Metrics (NFR-OPS-05).** Micrometer metrics per tenant and endpoint, exposed at `/admin/metrics`: a timer `spiegel.requests` (tags tenant, endpoint, format, status), a counter `spiegel.descriptions.incomplete` (NFR-OPS-09) and a counter `spiegel.rate_limited` (NFR-OPS-08). Structured logging with the request identifier already exists (feature 001).

## Non-Goals

- **Derived VoID statistics** (class/property partitions, triple counts per named graph, FR-HTML-15): they require costly queries over the data; a later feature, cached like a description.
- **The `/sparql` service description** (FR-META-03) and the HTML `/sparql` page: a later feature.
- **Licence per access level** (FR-META-02): phase 2, when access levels beyond public exist.
- **Metrics export to an external system** (Prometheus endpoint etc.): the actuator endpoint suffices in fase 1; scraping configuration is deployment, not code.
- **Availability/readiness semantics beyond probes**: the platform's liveness and readiness probes are already enabled.

## Users and Context

**Primary users:** harvesters and the umbrella catalogue, which fetch `/.well-known/void` per domain; consumers, who follow the licence link; operators, who watch `/admin/health` and `/admin/metrics`.

**Secondary users:** the Linked Data team, which declares title, description, publisher and licence per tenant in the YAML configuration.

## User Stories

### Story 1: Find the licence of a domain

**As a** consumer
**I want** the licence of a domain on every response and every page
**So that** I know what I may do with the data without asking

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `licence` configured When any of its endpoints answers Then the response has a `Link` header with `rel="license"` pointing at the licence IRI
- [ ] **AC-1.2** Given the same tenant When a document or error page is rendered as HTML Then the footer links to the licence
- [ ] **AC-1.3** Given the tenant's dataset description When it is requested as Turtle Then it holds `dct:license` with the same IRI

### Story 2: Harvest the dataset description

**As a** catalogue
**I want** a DCAT/VoID description at `/.well-known/void` of every domain
**So that** I can harvest the domain without prior knowledge

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant When `GET /.well-known/void` with `Accept: text/turtle` Then `200` Turtle with `<base/.well-known/void> a void:Dataset, dcat:Dataset`, the configured title, description, publisher and licence, and `void:uriSpace` of the tenant's base
- [ ] **AC-2.2** Given a tenant whose default data source is SPARQL When the dataset description is requested Then it links a `dcat:DataService` with `dcat:endpointURL` to the endpoint
- [ ] **AC-2.3** Given the dataset description When it is requested with no `Accept` header Then `200` HTML (feature 005); with a format suffix or `_format` Then that format; every `200` has `Link` alternates and a weak `ETag`, and a matching `If-None-Match` gets `304`

### Story 3: See whether the data sources answer

**As an** operator
**I want** `/admin/health` to check the configured data sources
**So that** a failing store shows up before users report it

**Acceptance criteria:**

- [ ] **AC-3.1** Given a SPARQL data source that answers `ASK` When `/admin/health` is requested Then the response is `UP` with the source named `UP` in the details
- [ ] **AC-3.2** Given a SPARQL data source that does not answer within the health time-out Then the response is `DOWN` with that source `DOWN`, and the store's raw error message is not in the response

### Story 4: See how the service is used

**As an** operator
**I want** metrics per tenant and endpoint at `/admin/metrics`
**So that** I can see load, incomplete descriptions and rate limiting per domain

**Acceptance criteria:**

- [ ] **AC-4.1** Given answered document requests When `/admin/metrics/spiegel.requests` is queried Then the timer has the tags tenant, endpoint, format and status
- [ ] **AC-4.2** Given a description that reached the ceiling (feature 002) Then `spiegel.descriptions.incomplete` is counted per tenant
- [ ] **AC-4.3** Given a rate-limited request (feature 002) Then `spiegel.rate_limited` is counted per tenant and kind

## Technical Design

- **Configuration.** `TenantProperties` gains `title`, `description`, `publisher` and `licence` (the latter two as URIs, so binding validates them); they map to a `TenantConfiguration.DatasetMetadata` record, together with the SPARQL endpoint URL of the tenant's default data source when that is of kind `sparql`.
- **Licence header.** `TenantFilter` adds `Link: <licence>; rel="license"` for every resolved tenant. Because a handler that writes its own `Link` header replaces the filter's value on the servlet response, the document and dataset handlers repeat the licence link inside their `Link` header values.
- **Dataset description.** `DatasetDescriptionHandler`, registered per tenant at the fixed path `/.well-known/void` by `EndpointRouteRegistrar`, builds the model from configuration, negotiates like a document (`ContentNegotiator`, feature 005 HTML included), and computes a weak ETag over the Turtle serialisation and the tenant id. `TenantFilter` takes a format suffix off the well-known path too.
- **Health.** `DataSourceHealthIndicator` (bootstrap) implements the actuator's `HealthIndicator` and `ASK`s every configured SPARQL data source with a 5-second time-out; the store's raw message stays out of the response.
- **Metrics.** `MetricsRecorder` (web adapter) wraps the actuator's `MeterRegistry` and is a no-op without one; `DocumentEndpointHandler` times every answered description and counts incomplete ones, `RateLimitFilter` counts every `429`.

## Test Strategy

- `MetaOpsIntegrationTest`: licence Link header and HTML footers, the dataset description in Turtle/HTML/JSON-LD/suffix, alternates, ETag revalidation.
- `DataSourceHealthIndicatorTest`: `UP` against a stub SPARQL endpoint (JDK `HttpServer`), `DOWN` against a dead port, with the source named in the details.
- The existing integration tests' `TestApp`s import `MetricsRecorder`, which no-ops without a registry.
