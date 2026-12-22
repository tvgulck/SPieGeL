# Feature 029: Event streams and dumps discovered in the dataset description (FR-ES-01 discovery, FR-META-01, ADR 0023)

**Status:** Draft
**Created:** 2026-12-22
**Branch:** `feature/029-event-stream-discovery` (feature 029)

---

## Problem Statement

FR-META-01 lists the access points of a domain in its dataset description: the SPARQL endpoint, dumps where they exist, and event streams, each as a `dcat:DataService` (FR-ES-01, ADR 0023). Until now the description at `/.well-known/void` held only the SPARQL endpoint of the tenant's default data source as a `dcat:DataService`; a domain's event streams (LDES) and dumps were not discoverable from what SPieGeL publishes. This feature adds the discovery metadata only — no stream or dump is served by SPieGeL itself (ADR 0006, ADR 0023).

## Goals

- The tenant's dataset metadata gains a list of **access points**: `event-streams` and `dumps` in the YAML configuration, each with a `name`, an `endpoint-url` (IRI) and optionally a `media-type`.
- The dataset description at `/.well-known/void` — and every view that shares `datasetModel`, such as the front page RDF — publishes each access point as a **`dcat:DataService`** linked from the dataset via **`dcat:accessService`**, alongside the existing SPARQL endpoint service:
  - the name as **`dct:title`**;
  - the endpoint URL as **`dcat:endpointURL`**, and as the URI of the service resource itself (SPieGeL has no local URI for an external stream or dump, and inventing one would break the link a client follows);
  - the media type as **`dcat:mediaType`** when configured.
- Dumps are published the same way as event streams: ADR 0023 decision 1 lists a domain's streams as `dcat:DataService` and says nothing about dumps as `dcat:Distribution`/`dcat:downloadURL`, so no distribution is minted.
- The **HTML rendering** of the dataset description shows the access points automatically: `HtmlView` renders every `dcat:accessService` value as a link whose text is the service's `dct:title`, so no template or view change is needed.
- Without configuration nothing changes: a tenant without `event-streams` or `dumps` keeps its exact previous description (existing behaviour and tests preserved).

## Non-Goals

- Serving event streams or dumps themselves: SPieGeL does not serve streams (ADR 0006, ADR 0023); this feature only makes existing ones discoverable.
- The `Link: <stream>; rel="collection"` header per resource and the per-resource stream link of ADR 0023 decision 2: a separate feature.
- Version objects in streams: ordinary resources when the store holds them (ADR 0023 decision 4), no work here.
- Deriving access points from the store: they are configured metadata.

## User Stories

### Story 1: Discover a domain's event stream and dump from its dataset description

**As a** data consumer or harvester
**I want** the domain's event streams and dumps listed in its dataset description as `dcat:DataService`s
**So that** I can find the stream that publishes the domain's history and the dump with the full data, starting from `/.well-known/void`

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `event-streams` and `dumps` configured, when `GET /.well-known/void` with `Accept: text/turtle`, then the description contains each access point as a `dcat:DataService` linked from the dataset via `dcat:accessService`, with `dct:title` (the name), `dcat:endpointURL` (the URL) and `dcat:mediaType` when configured
- [ ] **AC-1.2** The SPARQL endpoint service of the tenant's default data source is still published alongside the new access points
- [ ] **AC-1.3** When `GET /.well-known/void` as HTML, then the page shows each access point as a link with its name
- [ ] **AC-1.4** Given a tenant without `event-streams` and `dumps`, when `GET /.well-known/void`, then the description contains no `dcat:DataService` beyond what it had before (nothing changes)

## Technical Design

- `TenantConfiguration.DatasetMetadata` gains **one new component appended at the end**: `List<AccessPoint> accessPoints` (after `sparqlEndpoint`), with the new nested record `DatasetMetadata.AccessPoint(String name, URI endpointUrl, String mediaType)`. The compact canonical constructor normalises `null` to `List.of()`. All canonical-constructor call sites in the repo pass one extra trailing argument.
- `TenantProperties` (bootstrap) gains two components **appended at the end**, after `labelSources` (027) and `layouts` (028): `List<AccessPointProperties> eventStreams` and `List<AccessPointProperties> dumps`, with the nested record `AccessPointProperties(String name, URI endpointUrl, String mediaType)`; YAML keys `event-streams` and `dumps`, each entry with `name`, `endpoint-url` and optional `media-type`.
- `ApplicationConfig.datasetMetadataOf` maps both configured lists into the single `accessPoints` list (streams first, then dumps) and counts them in the "configures no dataset metadata" check.
- `DatasetDescriptionHandler.datasetModel` publishes each access point as a `dcat:DataService` (see Goals); an access point without an endpoint URL is skipped.
- `HtmlView` and `description.html` are unchanged: the access points appear automatically as links.

## Test Strategy

- `EventStreamDiscoveryIntegrationTest` (modelled on `MetaOpsIntegrationTest`): a tenant with an event stream (with media type) and a dump (without) next to its SPARQL endpoint service; the Turtle description parsed and asserted structurally (`dcat:accessService` linkage, `rdf:type dcat:DataService`, `dct:title`, `dcat:endpointURL`, `dcat:mediaType` present/absent); the HTML page shows the names and URLs; a second tenant without configuration keeps a description without any `dcat:DataService`.
