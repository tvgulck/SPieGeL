# 0035. The `sparql` endpoint kind: service description without a query, policy-checked caller's queries on the endpoint's data source

- **Status:** Accepted (implemented in feature 008, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

Each domain must offer a public, read-only SPARQL 1.1 endpoint (FR-SPARQL-01/02) with the service description (FR-META-03), and no caller's query may reach a store unchecked (ADR 0011). ADR 0031 reserved the endpoint kind `sparql` and the default path `/sparql` (decision 13); ADR 0011 left open whether the inbound or the outbound adapter runs the policy check (decision 2).

## Decision

- The **`sparql` endpoint kind is built in the web adapter** (`SparqlEndpointHandler`, one instance per endpoint), registered like the other kinds, using the endpoint's own `data-source` or the tenant's default (ADR 0031, decision 10). The default endpoint set of a tenant that configures none now includes `/sparql`.
- **The query policy is checked in the web adapter, before the result format is negotiated and before anything runs** (ADR 0011, decision 2): strict SPARQL 1.1 parsing with the tenant's prefixes declared, only SELECT/ASK/CONSTRUCT/DESCRIBE, and every `SERVICE` rejected by walking the algebra with Jena's `Walker`, which also descends into `FILTER EXISTS`. Violations are `400` problems (HTML error page for browsers, FR-CN-10). The check never matches on query text.
- **Execution goes through a new outbound port `QueryPort`**, implemented by the SPARQL adapter over the SPARQL 1.1 Protocol, enforcing the data source's time-out and a maximum number of results (ADR 0011, decision 9) and never rewriting the query (decision 8). Results are framework-free commons-rdf terms, so the hexagon holds.
- **Result formats** (FR-SPARQL-02): SPARQL JSON (default), XML, CSV and TSV for SELECT/ASK; the RDF formats of FR-CN-01 for CONSTRUCT/DESCRIBE; `406` when nothing offered is acceptable. **Without a query**, the SPARQL 1.1 Service Description is served (FR-META-03), with the tenant's dataset description of feature 006 as `sd:defaultDataset`, negotiated like any description including HTML.
- Rate limiting needs no change: the kind derives from the endpoint kind, so `sparql` gets the stricter `sparql` limit (NFR-OPS-08).

## Consequences

- One policy implementation guards every configured endpoint and every data source; a store is never reached by an unchecked caller's query.
- The editor page and example queries (FR-SPARQL-03/04) can now be added on top of this endpoint; graph-level authorisation and per-level credentials remain with the access-levels feature (FR-AC-03, ADR 0011 decisions 6–7).
