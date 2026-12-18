# Feature 008: The public SPARQL endpoint per domain (FR-SPARQL-01/02, FR-META-03)

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 008)

---

## Problem Statement

Each domain must offer a public, read-only SPARQL endpoint (FR-SPARQL-01), by default at `/sparql`, speaking the SPARQL 1.1 Protocol with the standard result formats (FR-SPARQL-02), and a request without a query must return the SPARQL 1.1 Service Description (FR-META-03). The endpoint runs on the domain's own data source, and no caller's query may reach the store unchecked: updates and `SERVICE` calls must be refused (ADR 0011). This feature adds the `sparql` endpoint kind (ADR 0031) with the query policy in the web adapter.

## Goals

- A configured `sparql` endpoint answers **GET** (`query` parameter), **form-encoded POST** and **direct POST** (`application/sparql-query`) (FR-SPARQL-01). The endpoint uses its own `data-source` or the tenant's default; the default endpoint set of ADR 0031 decision 13 includes `/sparql`.
- **Without a query**, the endpoint serves the **Service Description** (FR-META-03): an `sd:Service` at the endpoint URI with `sd:endpoint`, `sd:supportedLanguage sd:SPARQL11Query`, the result formats, `sd:feature sd:UnionDefaultGraph`, and the tenant's dataset description (feature 006) as `sd:defaultDataset` — negotiated in the RDF formats, HTML included (feature 005).
- **With a query**, the tenant's **query policy** (ADR 0011) runs first: the query is parsed with strict SPARQL 1.1 syntax with the tenant's prefixes declared (so `skos:prefLabel` parses without a `PREFIX` line, FR-SPARQL-03); only SELECT, ASK, CONSTRUCT and DESCRIBE are allowed; every `SERVICE` is rejected by walking the algebra — including inside subqueries and `FILTER EXISTS`. A violation is a `400` problem (HTML error page for browsers), and nothing reaches the store. Updates fail as parse errors.
- The query then runs on the endpoint's data source through the outbound `QueryPort`, with the data source's time-out and a maximum number of results (ADR 0011, decision 9; the query is never rewritten, decision 8). SELECT/ASK answer SPARQL JSON (default), XML, CSV or TSV; CONSTRUCT/DESCRIBE answer the RDF formats of FR-CN-01, chosen by `Accept` (FR-SPARQL-02). `406` when no offered format is acceptable.
- The endpoint takes part in the existing edge concerns unchanged: the rate limit kind is `sparql` (NFR-OPS-08), errors are problem+json or the HTML error page (FR-CN-10), and the request is logged and measured like any other (NFR-OPS-05).

## Non-Goals

- **The `/sparql` HTML page with the editor** (FR-SPARQL-03) and **example queries** (FR-SPARQL-04): later features; today the service description renders as a plain description page.
- **Graph-level authorisation** (ADR 0011, decisions 6–7): the store decides which graphs a level sees; per-level credentials (FR-AC-03) are the access-levels feature.
- **Max results per tenant as configuration** (currently a fixed default of 10 000): can be moved into the edge defaults later.

## Users and Context

**Primary users:** machines and people writing SPARQL against a domain; the SPARQL editor of the portal later. **Secondary users:** operators watching the `sparql` rate-limit kind and query metrics; the Linked Data team configuring several endpoints on separate data sources.

## User Stories

### Story 1: Run a query

**As a** client
**I want** to run a SPARQL query on `/sparql` and get the standard result formats
**So that** I can use any SPARQL client

**Acceptance criteria:**

- [ ] **AC-1.1** Given a `sparql` endpoint When `GET /sparql?query=SELECT …` with no `Accept` Then `200` `application/sparql-results+json`
- [ ] **AC-1.2** Given the same endpoint When the query is sent by form POST or direct POST Then the same answer
- [ ] **AC-1.3** Given a SELECT or ASK When `Accept: text/csv`, `text/tab-separated-values` or `application/sparql-results+xml` Then that format; an `Accept` naming none of them gives `406`
- [ ] **AC-1.4** Given a CONSTRUCT When `Accept: text/turtle` Then `200` Turtle with the constructed graph

### Story 2: The query policy is enforced

**As an** operator
**I want** updates and `SERVICE` calls refused before they reach the store
**So that** the public endpoint stays read-only and cannot be used to reach internal hosts

**Acceptance criteria:**

- [ ] **AC-2.1** Given any caller's query When it is an update (`INSERT DATA`, `LOAD`) Then `400` problem, nothing reaches the store
- [ ] **AC-2.2** Given `SELECT * { SERVICE <…> { … } }`, also nested in a subquery or `FILTER EXISTS` Then `400` problem
- [ ] **AC-2.3** Given a query using a tenant-configured prefix without declaring it Then it parses and runs

### Story 3: The service description

**As a** client
**I want** `GET /sparql` without a query to return the Service Description
**So that** I can discover the endpoint's capabilities

**Acceptance criteria:**

- [ ] **AC-3.1** Given a `sparql` endpoint When requested without a query with `Accept: text/turtle` Then `200` Turtle with `sd:Service`, the endpoint URI, `sd:SPARQL11Query`, the result formats and the dataset description as `sd:defaultDataset`
- [ ] **AC-3.2** Given the same request with no `Accept` Then `200` HTML (feature 005)

## Technical Design

- `QueryPort` (application outbound port) runs a policy-checked query on a data source with time-out and result ceiling; `SparqlQueryPort` (SPARQL adapter) implements it over the SPARQL 1.1 Protocol with Jena, mapping results to framework-free `QueryResult` (commons-rdf terms). The bootstrap binds every `sparql` data source into a `Map<String, DataSourceBinding>`.
- `SparqlEndpointHandler` (web adapter) is registered per `sparql` endpoint (GET/HEAD/POST); it extracts the query, serves the service description without one, checks the policy with `QueryPolicy`, and serialises the result in the negotiated format.
- `QueryPolicy` parses with `QueryFactory` strict SPARQL 1.1 plus the tenant's prefixes, checks the query form, and rejects `SERVICE` by walking the algebra with Jena's `Walker` (which descends into `FILTER EXISTS`).
- `EndpointConfiguration`/`TenantConfiguration` carry `dataSource`/`defaultDataSource` (ADR 0031, decision 10); the validator accepts the `sparql` kind and the default set includes `/sparql`.

## Test Strategy

- `SparqlEndpointIntegrationTest` covers the service description (Turtle and HTML), SELECT JSON/CSV, ASK, CONSTRUCT Turtle, GET/form-POST/direct-POST, the four policy refusals (update, SERVICE, SERVICE in subquery, SERVICE in EXISTS), tenant prefixes without declaration, and `406`.
