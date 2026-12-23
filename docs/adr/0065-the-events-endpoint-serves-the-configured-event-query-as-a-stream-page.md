# 0065. The events endpoint serves the configured event query as a stream page

- **Status:** Accepted (implemented in feature 038, branch `feature/038-events-endpoint`)
- **Date:** 2026-12-23

## Context

FR-ES-01 phase 1 (feature 029, ADR 0056) made event streams discoverable — listed in the dataset description as `dcat:DataService`s and linked from every resource with `rel="collection"` (ADR 0023) — but SPieGeL served no stream itself. ADR 0023 decided that SPieGeL does not compete with the LDES server, and FR-URI-11 makes moves and removals **data** in the store (`dct:isReplacedBy`, a `spiegel:removed` tombstone), managed by the data owner without a deployment. A domain that records its events as data therefore had no read side over them in SPieGeL: discovering a stream is of little use when the same deployment could answer it. Phase 2 adds that read side, small and read-only, without turning SPieGeL into an LDES server.

## Decision

- A new, **optional endpoint kind `events`** (not in the default endpoint set), configured with a path such as `/events`. `GET` answers an **HTML page** listing the events — each with its date, its type and a link to the affected resource — and, for RDF Accept headers, the same events as an **RDF graph**. HTML has priority; the graph is kept minimal.
- The tenant configures the stream with one setting **`event-stream`**: a **`query`** (a SELECT whose first variable is the affected resource, with optional `?date` and `?type`) and **`max-events`** (default 50). The shipped default query selects the resources with a `dct:isReplacedBy` or `spiegel:removed` marker, ordered by date descending. The setting is one group record **appended at the END** of `TenantConfiguration` and `TenantProperties` (after `distributions` of feature 036), per the insertion-position rule of features 027–036.
- The query runs once per boot at the **public access level**, **policy-checked** like any query (ADR 0011), **bounded** by `max-events` and the data source's maximum, and **cached per boot** (NFR-OPS-03) — the same trade-off as the front-page blocks (ADR 0042) and the portal discovery (ADR 0053): a restart refreshes the stream.
- The RDF graph is a `hydra:Collection` at the endpoint's URI whose members are the events, each a blank node typed `spiegel:Event` with `spiegel:eventType`, an optional `dct:date` and `spiegel:about` linking to the affected resource. The event nodes are blank nodes: SPieGeL adds **no triples about the affected resources themselves** (ADR 0023, decision 3). The minimal `spiegel:` vocabulary is a phase-2 placeholder, next to the existing `spiegel:removed` and `spiegel:hasMore` terms.

## Consequences

- A domain gets a human- and machine-readable event stream by configuration alone, read from the data it already keeps; the dataset description of feature 029 needs no change.
- Events appear after a restart, not immediately: the per-boot cache is deliberate (NFR-OPS-03) and documented; a domain that needs fresher events lowers the load by other means (a real LDES server in front of the same store remains the answer for high-frequency streams).
- SPieGeL still never writes events and keeps no history; the store stays the source of truth, and ADR 0023's decision that SPieGeL does not compete with the LDES server stands. A later phase can replace the minimal vocabulary with an LDES/TREE profile without changing the endpoint or its configuration.
