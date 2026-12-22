# 0056. Event streams and dumps are declared as data services in the dataset description

- **Status:** Accepted (implemented in feature 029, branch `feature/029-event-stream-discovery`)
- **Date:** 2026-12-22

## Context

FR-META-01 lists the access points of a domain in its dataset description: the SPARQL endpoint, dumps where they exist, and event streams, each as a `dcat:DataService` (FR-ES-01, [ADR 0023](0023-event-stream-discovery-and-versions.md)). [ADR 0023](0023-event-stream-discovery-and-versions.md) decision 1 already decided that a domain lists its streams in its dataset description, each as a `dcat:DataService` with its endpoint, and that the front page shows them. Feature 006 built the description with only one access point: the SPARQL endpoint of the tenant's default data source, derived by the bootstrap. A domain's event streams (LDES) and dumps had no way to be declared, so they were not discoverable from what SPieGeL publishes. SPieGeL does not serve streams or dumps itself ([ADR 0006](0006-resources-and-event-streams.md)); only the discovery metadata is missing.

## Decision

- The tenant's dataset metadata gains a list of **access points**, configured in YAML as `event-streams` and `dumps`, each with a `name`, an `endpoint-url` (IRI) and optionally a `media-type`. In `TenantConfiguration.DatasetMetadata` they are one component appended at the end, `List<AccessPoint> accessPoints`, with the nested record `AccessPoint(name, endpointUrl, mediaType)`; the two YAML lists are mapped into it (streams first, then dumps).
- The dataset description publishes each access point as a **`dcat:DataService`** linked from the dataset via **`dcat:accessService`**, alongside the SPARQL endpoint service: the name as `dct:title`, the URL as `dcat:endpointURL`, the media type as `dcat:mediaType` when given.
- **The service resource is the endpoint URL itself.** SPieGeL serves no local URI for an external stream or dump (unlike the SPARQL endpoint, which is SPieGeL's own `/sparql`), and minting one would break the link a client follows; the HTML page renders the access point as a link to the URL with its name as text, automatically, because `HtmlView` labels a linked resource by its `dct:title`.
- **Dumps are published like event streams**, as `dcat:DataService` via `dcat:accessService`. ADR 0023 speaks only of streams as data services and says nothing about dumps as `dcat:Distribution` with `dcat:downloadURL`; FR-META-01 lists "dumps where they exist, and event streams, each as a `dcat:DataService`. Should a dump ever need distribution semantics (byte size, checksum, format), that is a separate decision.
- **The link is configuration, not data** (ADR 0023 decision 3): SPieGeL adds no triple to a resource's own description; the access points live only in the dataset description built from the tenant configuration.

## Consequences

- A client finds a domain's event streams and dumps from `/.well-known/void` in every negotiated format, HTML included, and the front page shows them through the same model.
- The configuration must follow the streams and dumps: when one is added, moved or split, the tenant configuration changes with it. A wrong URL is not detected by SPieGeL.
- A tenant without `event-streams` or `dumps` keeps its exact previous description; the new components are appended at the end of the records (in `TenantProperties` after `labelSources` (027) and `layouts` (028)), so every existing positional call site keeps its meaning.
