# Feature 001: Dereference a resource as RDF

**Status:** Approved
**Created:** 2026-10-26
**Branch:** `001-dereference-resource-as-rdf`
**Amended:** 2026-12-17, RDF/JSON added as a fifth RDF format (Story 3, FR-3); endpoints replace resource types and pairs of templates ([ADR 0031](../../adr/0031-configure-endpoints-by-kind.md); Stories 1, 2 and 5, FR-1); the configured queries define the description, with a default profile ([ADR 0032](../../adr/0032-configured-queries-define-a-description.md); Stories 2 and 5, FR-2); aligned with the other decisions: finding the domain, format suffixes, faulty queries (AC-1.9, 1.10, 2.11, 2.12, 3.17, 4.9, 5.8 to 5.12); 2026-12-25, FR-4 clarified: the random per-request `instance` UUID remains required and unique per request and is excluded solely from the AC-6.1 existence comparison of spec 093 (product-owner approval); 2026-12-25, FR-1 narrowed: building resource URIs from the path as sent is approved for implementation only for clear whole-segment, single-capture placeholders, complex template shapes keeping the legacy decoded behaviour byte-identical as an explicit documented residual (product-owner approval, narrowed the same day; final parent evidence 2026-12-25 recorded in [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)'s amendment — see the FR-1 note below)

---

## Problem Statement

SPieGeL does not yet answer a single URI. A consumer, harvester or crawler that looks up a URI of a domain must get the description of that thing in a common RDF format, assembled from the domain's configuration, without code per domain. This feature is the walking skeleton of phase 1: the first path from a URI, through configuration and a data source, to a response. Later features add caching, limits, framed JSON-LD, paged lists and HTML on top of it.

The decisions behind this feature are recorded in the ADRs; this spec states what the service must do, and refers to them for how.

## Goals

- A request for an `id` URI is redirected with `303` to its `doc` URI, without consulting any data, where the domain configures that redirect.
- A request for a `doc` URI returns the description of the thing, as the configured queries define it, in Turtle, N-Triples, RDF/XML, JSON-LD or RDF/JSON.
- A client chooses the format by `Accept`, by a format suffix or by the `_format` parameter, and every response says which other formats exist.
- Every error is answered as `application/problem+json` with a stable type, and never discloses a data source's message, a query text, or whether a hidden resource exists.
- A domain is described by configuration only: a new kind of resource needs an endpoint and, optionally, queries, but no code.

## Non-Goals

- **Caching**, entity tags and `304 Not Modified` (NFR-OPS-03, [ADR 0020](../../adr/0020-cache-key-and-entity-tag.md)): feature 002.
- **A ceiling on the size of a description** (NFR-OPS-09), **backpressure** (NFR-OPS-02) and **rate limiting** (NFR-OPS-08, [ADR 0022](../../adr/0022-edge-concerns.md)): feature 002. Until then a description is not bounded in size.
- **Framed JSON-LD with a context per domain** (FR-CN-11, [ADR 0017](../../adr/0017-framed-json-ld-with-a-frozen-context.md)), and `application/json`: feature 003. JSON-LD in this feature is valid but not framed.
- **Paged lists of large properties** (FR-RA-07, [ADR 0015](../../adr/0015-paged-lists-as-resources.md)): feature 004.
- **HTML pages and HTML error pages** (FR-HTML-*, FR-CN-10 for browsers): feature 005, which also makes HTML the default format.
- **Negotiating profiles** (FR-CN-03), **authentication and access levels** (FR-AC-*): phase 2. An endpoint can have several profiles in this feature, each with its own queries, but only its default profile is served; a request for another one is ignored.
- **Several domains as a supported set-up** (FR-MT-01, FR-MT-02): phase 2. The mechanism that finds the domain of a request, by host name or path prefix, is part of this feature, because the endpoints must work the same behind every kind of proxy (FR-EP-04).
- **Documents that describe all their hash URIs** (the second form of FR-URI-12), and the endpoint kinds `sparql`, `page`, `static` and `collection`: later features. A fixed fragment in a resource URI template does work in this feature.
- **`ns` pages, Skolem IRIs, ELI paths, moved and removed URIs** (FR-URI-03 to 05, FR-URI-08 to 11), and with them redirect endpoints with another status than `303`: phase 2.
- **The licence header** (FR-META-02), **the dataset description** and the link to it (FR-META-01), **health and readiness checks of the data sources** (NFR-OPS-04) and **metrics** (NFR-OPS-05): phase 1, in a later feature that still has to be planned.

## Users and Context

**Primary users:** developers and machines that consume Linked Data: applications, harvesters of data catalogues, Linked Data crawlers and search engines that follow links. They send HTTP requests with or without an `Accept` header.

**Secondary users:** the Linked Data team, who write the domain's configuration and query files, and operators who need to trace a failed request.

**Usage context:** a consumer finds a URI in data, in a catalogue or in a link, and looks it up to learn what it identifies. It may look up many URIs in a row, in any of the supported formats.

**Terms:** a *domain* is a body of published data, such as IMJV; SPieGeL serves each domain as a *tenant*, with its own host name and configuration. See the [glossary](../../analysis/01-context/glossary.md).

**User mental model:** the URI is the identifier of a thing; looking it up gives "the data about it". Consumers expect the Cool URIs conventions (`303` from thing to document), standard content negotiation, and that a format-specific URL can be bookmarked and downloaded.

## User Stories

### Story 1: Look up a thing by its identifier

**As a** consumer of Linked Data
**I want** an `id` URI to lead me to the document that describes the thing
**So that** I can tell the thing apart from its description and still get its data

**Acceptance criteria:**

- [ ] **AC-1.1** Given a redirect endpoint with the path `/id/{concept}/{id}` and the location `/doc/{concept}/{id}` When a client requests `GET /id/organisatie/42` with any `Accept` header Then the response is `303 See Other` with `Location` set to the absolute `doc` URI `https://data.example.org/doc/organisatie/42`, formed from the domain's configured base
- [ ] **AC-1.2** Given the data source holds nothing about `/id/organisatie/999` When a client requests `GET /id/organisatie/999` Then the response is still `303` to `/doc/organisatie/999`, and no query is sent to the data source
- [ ] **AC-1.3** Given a request `GET /id/organisatie/42?_format=ttl` When the redirect is answered Then `Location` is `/doc/organisatie/42?_format=ttl`
- [ ] **AC-1.4** Given the redirect endpoint's path is `/id/{concept}/{id:[0-9]+}` and no other endpoint matches When a client requests `GET /id/organisatie/abc` Then the response is `404` with problem type `not-found`, and no query is sent
- [ ] **AC-1.5** Given the domain's configured base is `https://data.example.org` and the request reaches SPieGeL as `http://internal-node:8080/id/organisatie/42` through the configured reverse proxy, with `X-Forwarded-Host: data.example.org` When the redirect is answered Then `Location` is `https://data.example.org/doc/organisatie/42`, and a later request for that `doc` URI queries the subject `<https://data.example.org/id/organisatie/42>`
- [ ] **AC-1.6** Given a path with a trailing slash, such as `/id/organisatie/42/` When it is requested Then the response is `404` with problem type `not-found`
- [ ] **AC-1.7** Given a domain without a redirect endpoint, because its reverse proxy answers the redirects When `GET /id/organisatie/42` reaches SPieGeL Then the response is `404` with problem type `not-found`, and `GET /doc/organisatie/42` is answered as usual
- [ ] **AC-1.8** Given a domain matched by the path prefix `/example`, with the base `https://data.example.org` When the proxy forwards `https://data.example.org/id/organisatie/42` as `/example/id/organisatie/42` Then `Location` is `https://data.example.org/doc/organisatie/42`, without the prefix; the same holds for `Link` and `Content-Location` of a description
- [ ] **AC-1.9** Given the redirect endpoint of AC-1.1 When a client requests `GET /id/organisatie/42.ttl` Then `Location` is `https://data.example.org/doc/organisatie/42.ttl`; the same holds when the path is `/id/{concept}/{id:[0-9]+}`
- [ ] **AC-1.10** Given a domain matched by the host name `data.example.org` When a request with the `Host` `internal-node` and `X-Forwarded-Host: data.example.org` comes from an address that is not a configured proxy Then the header is ignored and the response is `404` with problem type `not-found`

### Story 2: Get the description of a thing in RDF

**As a** consumer of Linked Data
**I want** the `doc` URI to return what the domain publishes about the thing
**So that** I can use its data without knowing how the domain stores it

**Acceptance criteria:**

- [ ] **AC-2.1** Given an endpoint with the default profile, and a data source that holds triples with `<…/id/organisatie/42>` as subject When a client requests `GET /doc/organisatie/42` with `Accept: text/turtle` Then the response is `200` and its graph contains every one of those triples
- [ ] **AC-2.2** Given the default profile and a chain of four blank nodes, where level 1 is the value of a property of the subject and each level is the value of a property of the level before When the description is returned Then the triples of levels 1 to 3 are included, the triple from level 3 to level 4 is included, and the triples whose subject is level 4 are not
- [ ] **AC-2.3** Given the default profile and a subject that links to `<…/id/organisatie/7>`, which has an `rdfs:label`, an `rdf:type` and other properties When the description is returned Then it contains the label and type of `<…/id/organisatie/7>` and none of its other properties; the same holds for an IRI that is the value of a property of a nested blank node
- [ ] **AC-2.4** Given the default profile, and other resources in the data source that link to the subject When the description is returned Then it contains none of their triples: the only triples whose object is the subject are those of the subject's own blank nodes and those of AC-2.5
- [ ] **AC-2.5** Given a description of `<…/id/organisatie/42>` at `<…/doc/organisatie/42>` When it is returned in any RDF format Then it contains `<…/doc/organisatie/42> foaf:primaryTopic <…/id/organisatie/42>` and `<…/id/organisatie/42> foaf:page <…/doc/organisatie/42>`
- [ ] **AC-2.6** Given an endpoint whose queries return no triples for `<…/id/organisatie/999>` When a client requests `GET /doc/organisatie/999` Then the response is `404` with problem type `not-found`
- [ ] **AC-2.7** *Deferred by [ADR 0029](../../adr/0029-route-resources-to-repositories-outside-the-core.md).* Given a document endpoint with two queries on two different data sources When its description is returned Then it contains the triples of both results, merged into one graph
- [ ] **AC-2.8** Given domains that are matched by host name or by path prefix, and a request that matches none of them When any path is requested Then the response is `404` with problem type `not-found`
- [ ] **AC-2.9** Given a document endpoint with the path `/doc/emissie/{id}` and the resource URI template `https://other.example/emissie/{id}#id` When `/doc/emissie/5` is requested Then the description is that of `<https://other.example/emissie/5#id>`, and `foaf:primaryTopic` points to it
- [ ] **AC-2.10** Given a path with a percent-encoded character, such as `/doc/organisatie/a%20b` When it is requested Then the subject queried is `<…/id/organisatie/a%20b>`, encoded as it was sent
- [ ] **AC-2.11** Given an endpoint whose own queries return incoming relations, other properties of a linked resource and a fourth level of blank nodes When the description is returned Then it holds all of them: exactly the merged results of the queries, plus the links of AC-2.5
- [ ] **AC-2.12** Given an endpoint whose own queries fetch incoming relations, and a resource without triples of its own to which another resource refers When its description is requested Then the response is `200` with those incoming relations

### Story 3: Choose the format

**As a** consumer of Linked Data
**I want** to choose the RDF format by header or by URL
**So that** both HTTP clients and people with only a link can get the format they need

**Acceptance criteria:**

- [ ] **AC-3.1** Given a description exists When a client requests it with `Accept` set to `text/turtle`, `application/n-triples`, `application/rdf+xml`, `application/ld+json` or `application/rdf+json` Then the response has status `200`, that `Content-Type`, and a body that parses as that format into the same graph
- [ ] **AC-3.2** Given a description exists When a client requests `/doc/organisatie/42.ttl`, `.nt`, `.rdf`, `.jsonld` or `.rj` Then the response is in Turtle, N-Triples, RDF/XML, JSON-LD or RDF/JSON respectively, whatever `Accept` says
- [ ] **AC-3.3** Given a description exists When a client requests `/doc/organisatie/42?_format=nt` with `Accept: text/turtle` Then the response is in N-Triples
- [ ] **AC-3.4** Given a request with no `Accept` header, or with `Accept: */*` When the description is returned Then it is in Turtle
- [ ] **AC-3.5** Given `Accept: application/ld+json;q=0.5, text/turtle;q=0.9` When the description is returned Then it is in Turtle
- [ ] **AC-3.6** Given `Accept: application/rdf+xml, application/ld+json` with equal quality When the description is returned Then it is in JSON-LD, following SPieGeL's order of preference: Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON
- [ ] **AC-3.7** Given a request negotiated by `Accept` When the response is `200` Then it has `Vary: Accept` and `Content-Location` set to the format-specific URL, such as `/doc/organisatie/42.ttl`
- [ ] **AC-3.8** Given a request for a format-specific URL (suffix or `_format`) When the response is `200` Then it has no `Vary: Accept` and no `Content-Location`
- [ ] **AC-3.9** Given any `200` response for a description When its headers are read Then it has a `Link` header with `rel="alternate"` and the matching `type` for each of the five formats, pointing to their suffix URLs
- [ ] **AC-3.10** Given any URL of this feature When a client sends `HEAD` instead of `GET` Then the status and headers are the same as for `GET`, and the body is empty
- [ ] **AC-3.11** Given `Accept: text/html` only, or `Accept: application/json` only When a description is requested Then the response is `406` with problem type `not-acceptable`; RDF/JSON is not offered as `application/json`
- [ ] **AC-3.12** Given `_format=xyz` When a description is requested Then the response is `406` with problem type `not-acceptable`
- [ ] **AC-3.13** Given a suffix and a `_format` that disagree, such as `/doc/organisatie/42.ttl?_format=nt` When the request is answered Then the response is `400` with problem type `invalid-request`
- [ ] **AC-3.14** Given a description with a predicate that cannot be written as RDF/XML, such as `<https://example.org/ns/eigenschap/123>` When a client requests it with the suffix `.rdf`, with `_format=rdf`, or with `Accept: application/rdf+xml` only Then the response is `406` with problem type `not-acceptable` and a `detail` saying that the description cannot be expressed in RDF/XML, and no part of an RDF/XML body is sent
- [ ] **AC-3.15** Given the same description When a client requests it with `Accept: application/rdf+xml, text/turtle;q=0.5` Then the response is `200` in Turtle
- [ ] **AC-3.16** Given `Accept: application/ld+json; profile="http://www.w3.org/ns/json-ld#compacted"` When a description is requested Then the response is `200` in JSON-LD; the profile parameter is ignored in this feature
- [ ] **AC-3.17** Given an `Accept` header that cannot be parsed, such as `text/turtle;q=abc` When a description is requested Then the response is `400` with problem type `invalid-request`

### Story 4: Understand what went wrong

**As a** consumer or operator
**I want** errors in one predictable, safe format
**So that** my client can handle them, and a failure can be traced without leaking anything

**Acceptance criteria:**

- [ ] **AC-4.1** Given any error of this feature When it is answered Then the body is `application/problem+json` with `type` under `https://w3id.org/spiegel/problem/`, `title`, `status`, and `instance` as a `urn:uuid:` request identifier, whatever format the client asked for
- [ ] **AC-4.2** Given the data source answers with an error message When a description is requested Then the response is `502` with problem type `source-error`, and the body contains neither the data source's message nor any query text
- [ ] **AC-4.3** Given the data source does not answer within the configured time-out When a description is requested Then the response is `504` with problem type `source-timeout`
- [ ] **AC-4.4** Given a document endpoint with two queries, of which one fails When a description is requested Then the response is `502`, and no partial description is returned
- [ ] **AC-4.5** Given any `502` or `504` response When its headers are read Then it has `Cache-Control: no-store`
- [ ] **AC-4.6** Given a request with method `POST`, `PUT`, `PATCH` or `DELETE` When it is answered Then the response is `405` with `Allow: GET, HEAD` and problem type `method-not-allowed`
- [ ] **AC-4.7** Given an error response When its request identifier is looked up in the service's log Then exactly one log entry has that identifier, with the status and the duration
- [ ] **AC-4.8** Given an unexpected failure inside SPieGeL itself When a request is answered Then the response is `500` with problem type `internal-error`, a generic title, no stack trace, and `Cache-Control: no-store`
- [ ] **AC-4.9** Given a document endpoint with a faulty query When its description is requested Then the response is `500` with problem type `internal-error` if SPieGeL itself cannot use the query, and `502` with `source-error` if the data source refuses it; the body contains no query text, and the log entry names the endpoint

### Story 5: Describe a domain with configuration only

**As a** member of the Linked Data team
**I want** to publish a new kind of resource by changing configuration
**So that** no release of SPieGeL is needed for a domain's data

**Acceptance criteria:**

- [ ] **AC-5.1** Given a domain configured without endpoints, and so with the defaults `/id/{concept}/{id}` and `/doc/{concept}/{id}`, and without profiles When any concept in the data is requested Then its description is returned with the default queries of the default profile; `/sparql` and `/`, which ADR 0031 also has as defaults, answer `404` until the features that build those kinds
- [ ] **AC-5.2** Given a document endpoint with the more specific path `/doc/emissie/{id}` and its own queries, next to the generic one When `/doc/emissie/5` is requested Then its own queries are used, and `/doc/organisatie/42` still uses the default queries
- [ ] **AC-5.3** *Withdrawn by [ADR 0011](../../adr/0011-query-policy.md), amended on 2026-12-17: query templates are trusted configuration and are not checked.* Given a description query file that contains an update operation, a `SERVICE` clause, a syntax error, or a query form other than `CONSTRUCT` or `DESCRIBE` When the service starts Then it refuses the configuration, names the file and the reason, and does not serve requests
- [ ] **AC-5.4** Given a configuration that breaks one or more validation rules, such as an endpoint without a path or a pattern that does not compile When the service starts Then it refuses the configuration and names each violation
- [ ] **AC-5.5** Given a configuration without a time-out When the service starts Then the time-out per data source is 10 seconds
- [ ] **AC-5.6** Given two endpoints of one domain that match the same path with equal precedence, such as `/x/{a}/c` and `/x/b/{z}` When the service starts Then it refuses the configuration and names both endpoints
- [ ] **AC-5.7** Given an endpoint that names a data source that is not configured When the service starts Then it refuses the configuration and names the endpoint
- [ ] **AC-5.8** Given a document endpoint with the profiles `summary` and `full`, each with its own queries, and `default-profile: full` When it is requested Then the queries of `full` are used, and those of `summary` are not; given an endpoint with one profile Then that profile is used without `default-profile`
- [ ] **AC-5.11** Given an endpoint with several profiles and no `default-profile`, or with a `default-profile` that it does not have When the service starts Then it refuses the configuration and names the endpoint
- [ ] **AC-5.12** Given a domain that configures its own queries for the profile `default` When an endpoint without profiles is requested Then the domain's queries are used instead of those that SPieGeL ships
- [ ] **AC-5.9** Given a configuration with one domain and no `match` When a request arrives for any host name Then that domain answers it; given two domains of which one has no `match` When the service starts Then it refuses the configuration and names that domain
- [ ] **AC-5.10** Given an endpoint of a kind that this feature does not build, such as `sparql` When the service starts Then it refuses the configuration and names the endpoint and its kind

## Functional Requirements

### FR-1: Endpoints and the `303`

Endpoints come from the domain's configuration (FR-EP-01, FR-URI-01, [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)). This feature has two kinds: `redirect` and `document`. The domain is found first, by host name or by path prefix, then the endpoint. A deployment with a single domain needs no rule to find it. Template variables are typed by a pattern. When several templates match, the most specific wins: the fewest variables, then the longest template; a template that ends in a multi-segment variable comes last.

**Must:**
- answer a request for a redirect endpoint with `303 See Other` to its location, for every media type, carrying over the query string and a format suffix, which goes at the end of the location's path (FR-URI-02);
- build the URI of the resource that a document endpoint describes from the endpoint's resource URI template and the variables of the path (FR-URI-13);
- treat a value that does not match its variable's pattern, or a path segment with a character that a URI does not allow, as no match for that template;
- answer a request that matches no domain or no endpoint with `404`, without a query;
- drop the domain's path prefix, if it has one, before matching, and never show it in a response (FR-EP-04);
- refuse a configuration in which two endpoints of a domain match the same path with equal precedence (FR-EP-03);
- form every IRI and URL it uses or sends (the subject IRI, `Location`, `Link` and `Content-Location`) as absolute URIs from the domain's configured base, never from the scheme, host or port of the request;
- use `X-Forwarded-*` headers only from the configured addresses of the reverse proxy ([ADR 0022](../../adr/0022-edge-concerns.md));
- match patterns against the percent-decoded value of each path segment, build URIs from the value as sent, and treat a trailing slash as a different path. *(Amended 2026-12-25, product-owner approval, narrowed the same day: building URIs from the value as sent is approved only for clear whole-segment, single-capture placeholders such as `{concept}`, `{id}` and `{id:[0-9]+}` — the successful decoded route match is authoritative, raw request-path segments are aligned with the decoded route segments by position and decoded content, the original raw segments are captured verbatim for those variables, and matrix suffixes are handled identically to the decoded route capture. Complex forms such as `{a}-{b}` and `{*path}` remain byte-identical to the legacy decoded behaviour as an explicit documented residual. No new 400/refusal class and no silent decoded fallback for an approved simple shape when raw alignment fails; alignment that cannot be proven without a new refusal is a blocker to report, not ship. Raw spelling — encoded unreserved `%41`, UTF-8 octets `%C3%A9`, hex case `%3f` versus `%3F` — can change resource URI strings, `namespace`/`pad`/`localid`, cache keys, ETags and spelling-sensitive comparisons. Final parent evidence 2026-12-25: focused reactor 352 tests and full offline Java 21 reactor 1,942 tests (summed from 198 TEST-*.xml headers), both 0 failures/0 errors; the URI worker's 61/61 direct JUnit evidence remains DIRECT only; the independent uri-fill-reviewer turn 11 confirmed no blockers/high/medium beyond the documented residuals, which remain open. See [ADR 0031](../../adr/0031-configure-endpoints-by-kind.md)'s amendment for the full evidence and residual list.)*

**Must not:**
- consult the data to answer an `id` URI ([request flow, step 5](../../analysis/05-architecture/request-flow.md#steps));
- check a matching value against a list of known resources: the data decides whether it exists.

### FR-2: The description of a resource

**Must:**
- describe a resource with `CONSTRUCT` or `DESCRIBE` queries. These are query templates in the configuration, and are not checked when it is loaded ([ADR 0011](../../adr/0011-query-policy.md));
- run the queries of the endpoint's default profile, with the resource IRI bound as a term (FR-RA-01, FR-RA-02). An endpoint without profiles uses the profile `default`, with the default queries that SPieGeL ships or those with which the domain replaces them;
- merge the results of all queries into one graph;
- return that graph as the description, whatever it holds: the configured queries decide, incoming relations included ([ADR 0032](../../adr/0032-configured-queries-define-a-description.md), FR-RA-06);
- ship default queries that fetch the subject's own triples and blank nodes nested to three levels: level 1 is a blank node that is the value of the subject's property, and the triple pointing to the first level beyond the third is kept, but that level's own triples are not (FR-RA-04);
- fetch with those default queries also the label (`rdfs:label`, `skos:prefLabel`, `dct:title`) and type of every IRI that is an object in the description, including inside nested blank nodes, but no incoming relations. An endpoint's own queries have to fetch the labels they need;
- add `foaf:primaryTopic` from the `doc` URI to the `id` URI and `foaf:page` back, unless both have the same URI (FR-URI-07);
- answer `404` when the queries return no triples at all; the links of FR-URI-07 do not count (FR-URI-06).

**Must not:**
- remove triples from the result of the queries, or check them against a rule of its own;
- return a partial description when one of its queries failed or timed out.

### FR-3: Content negotiation over RDF formats

**Must:**
- offer Turtle (`text/turtle`, `.ttl`), N-Triples (`application/n-triples`, `.nt`), RDF/XML (`application/rdf+xml`, `.rdf`), JSON-LD (`application/ld+json`, `.jsonld`) and RDF/JSON (`application/rdf+json`, `.rj`) for every description (FR-CN-01);
- recognise a format suffix before matching the URI template of a document or redirect endpoint, so that a value in such a template cannot end in a format suffix. Endpoints of other kinds, such as a later static `/context/v3.jsonld`, are matched on the path as sent;
- choose the format, in this order: a format suffix, then `_format`, then `Accept` weighed against SPieGeL's preference (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON) (FR-CN-02, FR-CN-08);
- serve Turtle when there is no `Accept` header or only `*/*`, until HTML exists (feature 005);
- send `Vary: Accept` and `Content-Location` on a response negotiated by `Accept`, and neither on a format-specific URL (FR-CN-06, FR-CN-07);
- send a `Link` header with `rel="alternate"` and `type` for each format (FR-CN-04);
- answer `HEAD` with the same status and headers as `GET` (FR-CN-09);
- answer `400` when the `Accept` header cannot be parsed;
- accept media type parameters in `Accept`, such as a JSON-LD `profile`, and ignore them in this feature;
- check that a description can be written in the chosen format before sending any part of it. A description whose predicates cannot be written as RDF/XML gives `406` when RDF/XML was asked for explicitly, by suffix, by `_format` or as the only acceptable format; when it was negotiated, the next acceptable format is chosen instead.

**Must not:**
- answer with a format the client did not accept: no acceptable format gives `406` (FR-CN-05);
- send a `200` status and then fail while writing the body;
- offer `text/html` or `application/json` in this feature.

### FR-4: Errors

**Must:**
- answer every error as `application/problem+json`, with the types `not-found` (`404`), `not-acceptable` (`406`), `invalid-request` (`400`), `method-not-allowed` (`405`), `source-error` (`502`), `source-timeout` (`504`) and `internal-error` (`500`) under `https://w3id.org/spiegel/problem/` (FR-CN-10, [ADR 0016](../../adr/0016-problem-details-for-errors.md));
- give each error a `urn:uuid:` request identifier in `instance`, which is also the identifier in the log; this identifier remains random and unique per request and is never made deterministic — it is excluded solely from the AC-6.1 existence comparison of [spec 093](../093-alternative-resource-uri-resolvers/spec.md), where an absent and a not-visible resource must answer identical `404` problem responses except for this per-request `instance` UUID (product-owner approval 2026-12-25);
- send `Cache-Control: no-store` with every `5xx`, and `Vary: Accept` with a `406` that depends on `Accept`;
- answer `500` when SPieGeL itself cannot use a configured query, and `502` when the data source refuses it.

**Must not:**
- copy a data source's message, a stack trace or a query text into an error;
- answer a resource differently depending on whether it does not exist or may not be seen (NFR-SEC-07).

## Non-Functional Requirements

### Performance

- With a data source that answers each query within 50 ms, the time SPieGeL adds to a description request is at most 50 ms at the 95th percentile, measured over at least 1,000 requests for different resources. (The end-to-end targets of NFR-PERF-01 depend on the store and on the cache of feature 002.)
- A `303` for an `id` URI is answered within 20 ms at the 95th percentile, since it needs no query.

### Security

- No request causes an update operation on a data source; the configured credentials are read-only (NFR-SEC-01).
- Values from a request enter a query only as bound terms, never as text (NFR-SEC-04).
- SPieGeL contacts only the data sources in its configuration, never a URL taken from a request (NFR-SEC-06).
- Every response, including `303` and errors, carries `Access-Control-Allow-Origin: *` and exposes `Link`, `Location` and `Content-Location` to scripts (NFR-OPEN-01).
- Logs hold no full IP address, no query values other than `_format`, and no personal data from the request (NFR-PRIV-02, [ADR 0018](../../adr/0018-personal-data-in-requests-and-caches.md)).

### Reliability

- A data source that fails or times out affects only the requests that need it; the service keeps answering `id` redirects and other requests.
- The service does not start with a configuration that fails validation; it never serves with a partially loaded configuration ([ADR 0013](../../adr/0013-tenant-configuration-delivery.md)).
- Every request is logged once, in a structured format, with its request identifier, status and duration (NFR-OPS-05).

### Local development

- This is the first feature that needs a data source. It therefore delivers the Docker Compose file with Fuseki and an invented test dataset, so that starting SPieGeL locally is enough to try every story ([ADR 0030](../../adr/0030-coding-conventions.md), decision 6). The automated tests do not need Docker.

## Error Scenarios

| Scenario | Expected Behavior |
|----------|-------------------|
| No domain matches the host name or path prefix | `404`, `not-found` |
| No endpoint matches the path | `404`, `not-found` |
| Template variable does not match its pattern, and no other endpoint matches | `404`, `not-found`, no query |
| `id` URI in a domain without a redirect endpoint | `404`, `not-found` |
| The queries return no triples | `404`, `not-found` |
| No acceptable format, unknown `_format`, or only `text/html` or `application/json` accepted | `406`, `not-acceptable` |
| Suffix and `_format` disagree, or an `Accept` header that cannot be parsed | `400`, `invalid-request` |
| Description cannot be written as RDF/XML, which was asked for explicitly | `406`, `not-acceptable`, with a `detail` saying so |
| Same, but RDF/XML was negotiated among other acceptable formats | `200` in the next acceptable format |
| Path with a trailing slash | `404`, `not-found` |
| Method other than `GET` or `HEAD` | `405`, `method-not-allowed`, `Allow: GET, HEAD` |
| A configured query that SPieGeL itself cannot use | `500`, `internal-error`, no query text |
| Data source returns an error, refuses a query, or sends a result that cannot be parsed | `502`, `source-error`, `Cache-Control: no-store`, no store message or query text |
| Data source does not answer within the time-out | `504`, `source-timeout`, `Cache-Control: no-store` |
| One of several queries fails | `502`, no partial description |
| Unexpected failure inside SPieGeL | `500`, `internal-error`, generic title, no stack trace, `Cache-Control: no-store` |
| Configuration invalid at start-up (its description queries are not checked) | Service refuses to start and names each violation |

## Open Questions

None block this feature. Three questions that did were settled on 2026-12-17: the configured queries define the description, with a default profile and default queries ([ADR 0032](../../adr/0032-configured-queries-define-a-description.md)); the core's RDF type is Jena's `Graph` ([ADR 0010](../../adr/0010-jena-graph-types-in-the-core.md)); and a single domain needs no `match` (AC-5.9).

The three levels of blank nodes in the default queries and the time-out per data source (10 seconds) were agreed when this spec was drafted, and are configurable: the first by replacing the queries. Questions for later features remain in the [open questions](../../analysis/06-open-questions.md), in particular the predecessor's load (question 36) and the kind of store per access level (question 29).

## Out of Scope (Future Considerations)

- Feature 002: caching tied to the data version, entity tags and `304`; a ceiling on the size of a description; bounded pools per data source with `503`; rate limiting with `429`.
- Feature 003: JSON-LD framed with a frozen context per domain, and `application/json`.
- Feature 004: paged lists of large properties and incoming relations.
- Feature 005: HTML pages and HTML error pages; HTML becomes the default format.
- A later feature of phase 1: the licence header, the dataset description, health checks and metrics.
- Later: merging the results of queries on several data sources into one description (AC-2.7, deferred by [ADR 0029](../../adr/0029-route-resources-to-repositories-outside-the-core.md)).
- Phase 2: negotiating profiles, several domains, `ns` pages, Skolem IRIs, ELI paths, moved and removed URIs, authentication and access levels.
