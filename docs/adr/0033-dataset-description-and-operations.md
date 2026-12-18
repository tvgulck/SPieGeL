# 0033. Dataset description from configuration at the well-known URI, licence on every response, health over the data sources, metrics per tenant

- **Status:** Accepted (implemented in feature 006, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

A domain served by SPieGeL must be findable and operable, not only readable: the licence must be discoverable without asking (FR-META-02), an umbrella catalogue must be able to harvest each domain (FR-META-01, [Data on the Web Best Practices](https://www.w3.org/TR/dwbp/)), and an operator must see whether the configured data sources answer (NFR-OPS-04) and how the service is used per tenant (NFR-OPS-05). VoID proposes `/.well-known/void` on the domain's host name for the dataset description. Derived statistics (VoID partitions, triple counts) need costly queries over the data and belong to a later feature; the fase-1 facts are fixed in the tenant configuration. FR-META-02 asks for a `Link` header with `rel="license"` on every response (RFC 8288) and a visible licence on every HTML page.

## Decision

- **The dataset description is served at `/.well-known/void` per tenant**, as a `void:Dataset` and `dcat:Dataset` built from configuration alone — title, description, publisher, licence, `void:uriSpace`, and the default data source's SPARQL endpoint as a `dcat:DataService` — negotiated like any document (all RDF formats plus HTML, format suffixes, `Link` alternates, weak ETag with `304`), so it answers without touching a data source. Derived statistics are added later, cached like a description.
- **The licence is declared per tenant as an IRI** and sent as `Link: <licence>; rel="license"` on every response and shown in the footer of every HTML page. Because a handler that writes its own `Link` header replaces the filter's value on the servlet response, the document and dataset handlers repeat the licence link inside their `Link` header values; all other responses keep the filter's header.
- **Health checks the data sources for real**: the actuator's `/admin/health` (with the platform probes enabled) includes an indicator that sends `ASK` with a five-second time-out to every configured SPARQL data source and reports each by name; `UP` only when all answer. The store's raw error message stays out of the response (FR-4, AC-4.2).
- **Metrics are Micrometer counters and timers per tenant and endpoint**, exposed at `/admin/metrics`: `spiegel.requests` (tags tenant, endpoint, format, status), `spiegel.descriptions.incomplete` (NFR-OPS-09) and `spiegel.rate_limited` (NFR-OPS-08). Structured logging with the request identifier already exists (feature 001). Export to an external monitoring system is deployment configuration, not code.

## Consequences

- The dataset description is always available, even when the store is down — which is exactly when an operator needs it — and it is honest about being configuration-driven: no invented statistics.
- The licence is machine- and human-readable on every response, satisfying FR-META-02 in fase 1 (per access level is phase 2).
- Health reflects the data sources, so a dead store fails the probes; the raw store error stays in the logs under the request identifier.
- Metrics give per-tenant load and failure signals (incomplete descriptions, rate limiting) from SPieGeL's own measurements, as the performance targets require (NFR-OPS-05).
