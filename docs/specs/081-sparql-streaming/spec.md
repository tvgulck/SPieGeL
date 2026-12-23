# Feature 081: Stream SPARQL results to the client (NFR-PERF-03, ADR 0109)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/081-sparql-streaming` (feature 081)

---

## Problem Statement

NFR-PERF-03 requires that a bounded lookup through `/sparql` takes p95 ≤ 300 ms, that every query stops at the timeout configured per data source, and that **results are streamed to the client**. The endpoint of feature 008 (ADR 0035) enforces the time-out and the result ceiling through `QueryPort.execute`, but that contract returns a fully materialised `QueryResult`: the web adapter waits for the whole result before it writes a single byte, and the whole result sits in memory on the way. This feature adds a streaming execution path for SELECT and CONSTRUCT/DESCRIBE results, so results are written to the HTTP response as they arrive, while the existing timeout and `maxResults` bounds keep holding and ASK, HEAD, HTML and service-description behaviour stays unchanged.

## Goals

- A **new streaming contract next to `QueryPort`** in the application module: `StreamingQueryPort extends QueryPort` with `executeStreaming(...)`, returning a `QueryResultStream` of commons-rdf rows or triples that is pulled incrementally and closed by the caller. `QueryPort` itself is unchanged, so every existing implementation, test double and wiring keeps compiling and behaving exactly as before.
- **`SparqlQueryPort` streams** over the same Jena HTTP execution as `execute` (same strict parse, time-out and credentials): SELECT rows through `execSelect()`, CONSTRUCT/DESCRIBE triples through `execConstructTriples()`/`execDescribeTriples()`, each mapped as it is pulled. Reading stops at `maxResults` and the stream reports through `truncated()` whether more results were available; failures surface as the typed exceptions of the shared contract, also mid-stream.
- **The web adapter writes the result to the response as it arrives** when the port can stream, the request is not a HEAD and the negotiated format is written incrementally: all four SPARQL results formats for SELECT (JSON, XML, CSV, TSV), N-Triples and Turtle for CONSTRUCT/DESCRIBE. The streamed bytes are the same the materialised path writes for the same rows.
- **Everything else keeps the materialised path, byte for byte:** ASK, HEAD (with its `Content-Length`, FR-CN-09), HTML pages, the service description, JSON-LD/RDF/XML/RDF/JSON, a `406` for an unacceptable format, a `400` policy refusal, and any port that only implements `QueryPort`.
- **A failure mid-stream is deliberate:** it propagates, the connection is aborted and the client sees a truncated body — a failed stream is never ended cleanly. A failure before the first byte still renders as a normal error response.

## Non-Goals

- **Changing `QueryPort.execute`** or any existing implementation, test double or bootstrap wiring: the streaming contract is additive and opt-in per port.
- **Streaming ASK, HTML, HEAD or the service description**, and streaming the RDF formats that need the whole graph (JSON-LD, RDF/XML, RDF/JSON): they keep the materialised path.
- **Pretty-printed streamed Turtle** (prefixes, shorthand): streamed Turtle is written in its N-Triples subset, which is valid Turtle.
- **Signalling truncation in the response** (the NFR-OPS-09 "never cut off silently" rule for descriptions): `/sparql` keeps today's truncation semantics; the `truncated()` signal is on the contract for a later decision.
- **A hard bound on a stall in the middle of the response body**: the time-out bounds the time to the store's response, identically to the materialised path; a deployment that needs more must enforce it at the store or the reverse proxy.
- **Any change to shared files**: the bootstrap, the configuration records, `application.yml`, `EndpointRouteRegistrar`, the other handlers and adapters, and the navigation files (`mkdocs.yml`, the ADR index) are untouched; navigation is added centrally at integration.

## Users and Context

**Primary users:** machines and people writing SPARQL against a domain, especially clients that issue large SELECT or CONSTRUCT queries and want the first results immediately. **Secondary users:** operators watching query metrics and the data-source bounds; the Linked Data team integrating further `QueryPort` implementations that may adopt `StreamingQueryPort`.

## User Stories

### Story 1: Results arrive as the store produces them

**As a** client issuing a large SELECT or CONSTRUCT query
**I want** the first rows or triples to reach me while the store is still producing the rest
**So that** I can start processing without waiting for the whole result

**Acceptance criteria:**

- [ ] **AC-1.1** Given a `sparql` endpoint whose data source port implements `StreamingQueryPort`, when a SELECT is answered in SPARQL JSON, XML, CSV or TSV, then each row is written to the response and flushed as it is read from the store, before the next row is produced
- [ ] **AC-1.2** Given the same endpoint, when a CONSTRUCT or DESCRIBE is answered in N-Triples or Turtle, then each triple is written and flushed as it arrives, and the streamed body parses as valid RDF in the negotiated format
- [ ] **AC-1.3** The streamed bytes for the same rows and variables are identical to the bytes the materialised path writes
- [ ] **AC-1.4** A streamed answer carries no `Content-Length` (it is chunked); the content type and `Vary` headers are the same as on the materialised path

### Story 2: The bounds keep holding

**As an** operator
**I want** the data source's time-out and result ceiling to keep holding on the streaming path
**So that** one large query cannot occupy the service or the store without bound

**Acceptance criteria:**

- [ ] **AC-2.1** Given a data source time-out, when the store does not answer within it, then `executeStreaming` fails with `SourceTimeoutException`, exactly as `execute` does
- [ ] **AC-2.2** Given `maxResults`, when a SELECT stream reaches it, then exactly `maxResults` rows are delivered, `hasNext()` returns `false` and `truncated()` reports whether the store had more; the same holds for a CONSTRUCT/DESCRIBE triple stream
- [ ] **AC-2.3** The handler passes the binding's time-out and `maxResults` through to the port unchanged

### Story 3: Nothing existing changes

**As a** client of the existing endpoint behaviour
**I want** ASK, HEAD, HTML, the service description, the other RDF formats and the error behaviour to stay exactly as they were
**So that** existing clients and caches keep working

**Acceptance criteria:**

- [ ] **AC-3.1** Given a port that only implements `QueryPort`, when any query runs, then the materialised path answers as before, with its `Content-Length`
- [ ] **AC-3.2** Given a streaming port, when the request is a HEAD, an ASK, an HTML request, a CONSTRUCT/DESCRIBE negotiating JSON-LD, RDF/XML or RDF/JSON, or a request without a query, then the materialised path answers as before
- [ ] **AC-3.3** Given an unacceptable result format, then `406`; given a policy violation, then `400` before anything runs — both as before
- [ ] **AC-3.4** All pre-existing tests of the application, sparqlendpoint and REST modules stay green unchanged

### Story 4: A failure mid-stream is never silent

**As a** client reading a streamed result
**I want** a failure in the middle of the stream to be detectable
**So that** I never mistake a partial result for a complete one

**Acceptance criteria:**

- [ ] **AC-4.1** Given a stream that fails after some rows or triples were delivered, when the failure surfaces, then it propagates out of the handler as the typed exception of the shared contract and the stream is closed
- [ ] **AC-4.2** The bytes written before the failure are exactly the complete rows or triples delivered so far; the response is not ended cleanly afterwards
- [ ] **AC-4.3** Given a query that fails before the first byte, then the existing error response is rendered, exactly as on the materialised path

## Technical Design

- **Application module** (`port/out`): `QueryResultStream` — the pull-based stream contract (`form()`, `variables()`, `askResult()`, `hasNext()`, `nextRow()`, `nextTriple()`, `truncated()`, `close()`); `StreamingQueryPort extends QueryPort` — `executeStreaming(userContext, query, timeout, maxResults)`; `QueryPort` unchanged except a javadoc cross-reference.
- **Sparqlendpoint adapter**: `SparqlQueryPort implements StreamingQueryPort`. `executeStreaming` opens the same Jena `QueryExecution` as `execute` (extracted into a shared `newExecution` helper) and returns a stream over `execSelect()` (rows mapped per binding through the shared `rowOf`) or `execConstructTriples()`/`execDescribeTriples()` (triples mapped through `tripleOf`); ASK is answered eagerly. The streams count what they deliver, stop at `maxResults`, look ahead once at the ceiling for `truncated()`, translate failures with the existing `translate`, and close the execution on `close()`. `execute` keeps its exact behaviour.
- **REST adapter** (`SparqlEndpointHandler`, signature and registration unchanged): after the policy check, `tryStreamResult` decides — port instanceof `StreamingQueryPort`, not a HEAD, and a format written incrementally (SELECT: the four SPARQL results formats; CONSTRUCT/DESCRIBE: N-Triples and Turtle). It opens the stream before the first byte, writes status, content type and `Vary` to the response obtained from the dispatcher-bound request attributes, writes each row or triple with the shared serialisation helpers (`appendRowJson`, `appendRowXml`, `delimitedRow`, `appendXmlHead`, also used by the materialised `serializeResults`), flushes after each, and returns `null`. Everything else falls through to the untouched materialised path.
- **Error semantics:** exceptions from the port propagate; before the first byte the existing problem advice renders the error, after it the committed response is aborted by the container.

## Test Strategy

- `SparqlQueryPortStreamingTest` (sparqlendpoint adapter, drip-feed `HttpServer`): rows and triples arrive while the store is still sending (first result read before the last send), JSON mapping correctness, DESCRIBE, `maxResults` truncation with and without exact fit, time-out as `SourceTimeoutException`, a mid-stream failure surfacing as `SourceException` after the earlier rows, eager ASK, idempotent close, and `execute` regression guards.
- `SparqlEndpointHandlerStreamingTest` (REST adapter, direct handler calls with a slow fake port and latches): the first row and the first triple reach the response while the port is blocked before producing the next; mid-stream failure propagates after the complete earlier rows; byte parity between the streamed and materialised paths for all five SELECT format negotiations; the materialised fallbacks (plain `QueryPort`, HEAD, JSON-LD, ASK); time-out and `maxResults` passed through.
- `SparqlStreamingIntegrationTest` (REST adapter, MockMvc through the whole dispatcher): streamed SELECT in JSON/CSV/XML and on form POST, streamed CONSTRUCT in Turtle and N-Triples (bodies parsed as valid RDF), no `Content-Length` on streamed answers, and the unchanged behaviour of JSON-LD, ASK, HEAD, HTML, the service description, `406` and the policy `400`.
- The full owned-module build (`spiegel-application`, `spiegel-adapter-out-sparqlendpoint`, `spiegel-adapter-in-rest` with `-am`) stays green: 526 tests, 0 failures.
