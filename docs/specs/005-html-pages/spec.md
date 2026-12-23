# Feature 005: Server-rendered HTML pages as a negotiated format

**Status:** Draft
**Created:** 2026-12-18
**Branch:** `001-dereference-resource-as-rdf` (feature 005)

---

## Problem Statement

Every resource SPieGeL serves is readable as RDF, but a person opening its document URI in a browser gets a wall of triples or a download, not a page (FR-HTML-01). The decision to render HTML on the server, as one more format of the same description, is recorded in [ADR 0027](../../adr/0027-html-rendered-on-the-server.md): one pipeline, the content in the HTML as sent, and every resource with its own URL. This feature implements that decision: **HTML is a sixth format in content negotiation**, rendered by Thymeleaf from the same description model that the RDF serialisers use, so the HTML and the RDF cannot drift apart. Error responses get the same treatment: a browser asking for `text/html` gets an HTML error page, not a JSON problem document.

## Goals

- HTML is negotiated like any RDF format: by format suffix (`.html`), by `_format=html`, and by the `Accept` header weighed with quality values. With **no `Accept` header, HTML is the default** for a document endpoint (AC-3.4), because a browser sends none; `Accept: text/html` wins over the RDF formats, and an `Accept` header that excludes HTML (`text/html;q=0`) gets RDF (FR-CN-02, FR-HTML-01).
- The page shows the resource's label as its title (its `rdfs:label` or `skos:prefLabel` in the tenant's language priority, then its type, then its URI — FR-HTML-10), its types, and its properties as rows: literals as text, IRIs as links when they live on the same host, blank nodes nested one level (FR-HTML-01).
- List pages (feature 004) render as HTML too: the members with their labels and links, and the links to the paged lists of the resource (`hydra:view`).
- Every HTML page carries its data in machine-readable form: the subject IRI in the markup, and `<link rel="alternate">` for **all** other formats — the five RDF media types plus HTML itself (FR-HTML-04, FR-CN-04). A `Link` header carries the same alternates on the RDF responses.
- Errors are negotiated too: a request that prefers HTML (`Accept` contains `text/html`, or no `Accept` at all) gets an HTML error page with the same status and problem type; API clients with an RDF or JSON `Accept` keep getting `application/problem+json` (FR-RA-06).
- Rendering is bounded by the same ceiling as the RDF serialisation (feature 002): the description model is already capped, so the HTML rendering of it is too.

## Non-Goals

- **Flux components, styling and interaction islands** (FR-HTML-06, FR-HTML-07, FR-HTML-13): the pages use semantic HTML with `vl-page` custom-element hooks; the design system upgrades them in the browser. Per-type layouts (FR-HTML-03), maps (FR-HTML-07) and the domain front page (FR-HTML-02, FR-HTML-15): later features.
- **Embedded JSON-LD and schema.org blocks in the page** (FR-HTML-04, ADR 0019): the alternates and the subject IRI are in; the embedded blocks are a later feature.
- **The licence on every page** (FR-META-02): fase-1 meta/ops feature.
- **Profiles and access levels in the negotiation** (FR-CN-03, FR-AC-*): phase 2. In phase 1 every caller is public and HTML is served for every description.
- **HTML for the SPARQL endpoint** (FR-META-03): the `/sparql` page is part of the meta/ops feature.

## Users and Context

**Primary users:** people who open a document URI in a browser — journalists, civil servants, developers exploring the data — and crawlers, link-preview bots and web archives, which read the HTML as sent (NFR-UI-04, ADR 0019).

**Secondary users:** the interactive components, which can now load the HTML page and let Flux upgrade it, instead of building their own requests; and operators, who see the same error page a user sees when they open a failing URL in a browser.

**Terms:** a *page* is the HTML representation of a description or a list page; *prefers HTML* means the request has no `Accept` header or an `Accept` header containing `text/html`.

## User Stories

### Story 1: Open a resource in a browser

**As a** person
**I want** a readable HTML page when I open a document URI without an `Accept` header
**So that** I can read the resource without a tool

**Acceptance criteria:**

- [ ] **AC-1.1** Given a document endpoint `/doc/collectie/{id}` and a subject with a label When a browser requests `GET /doc/collectie/dossier` with no `Accept` header Then the response is `200` with `Content-Type: text/html` and the `<title>` and `<h1>` hold the label
- [ ] **AC-1.2** Given the same subject When the client requests the same URI with `Accept: text/turtle` Then the response is Turtle, not HTML
- [ ] **AC-1.3** Given the same subject When the client requests `/doc/collectie/dossier.html` or `?_format=html` Then the response is `200` `text/html`
- [ ] **AC-1.4** Given the same subject When the client sends `Accept: text/html;q=0, text/turtle` Then the response is Turtle (HTML explicitly refused)
- [ ] **AC-1.5** Given an IRI-valued property whose value lives on the same host When the page is rendered Then the value is an `<a>` link to that URI; a literal is plain text; a blank node is nested one level

### Story 2: Find the other formats from the page

**As a** consumer
**I want** links to every other format on the HTML page and in the headers of every response
**So that** I can switch format without guessing

**Acceptance criteria:**

- [ ] **AC-2.1** Given any description response When the response is HTML Then the `<head>` holds `<link rel="alternate">` for Turtle, N-Triples, RDF/XML, JSON-LD, RDF/JSON and HTML itself
- [ ] **AC-2.2** Given any description response in an RDF format Then the `Link` header holds the same alternates, including `text/html`
- [ ] **AC-2.3** Given any HTML page Then the subject IRI appears in the markup (FR-HTML-04)

### Story 3: Read a list page in a browser

**As a** person exploring a collection
**I want** the paged list of feature 004 as an HTML page with labelled links
**So that** I can follow the members without reading JSON-LD

**Acceptance criteria:**

- [ ] **AC-3.1** Given `GET /doc/collectie/dossier?_property=co:element` with no `Accept` header Then the response is `200` `text/html` listing the members of the first page with their labels as links, and a navigation to the pages (`hydra:next`)
- [ ] **AC-3.2** Given the description of the subject When it is rendered as HTML Then its `hydra:view` links to the paged lists appear as a navigation block

### Story 4: See an error page in the browser

**As a** person who opened a wrong URL
**I want** an HTML error page with the status and the problem type
**So that** I understand what went wrong

**Acceptance criteria:**

- [ ] **AC-4.1** Given a request for an unknown path with no `Accept` header Then the response is `404` `text/html` with the problem type in the page
- [ ] **AC-4.2** Given the same request with `Accept: application/problem+json` Then the response is `application/problem+json` as before (FR-RA-06)
- [ ] **AC-4.3** Given a rate-limited request (feature 002) from a browser Then the response is `429` `text/html`

## Technical Design

- **Negotiation.** `ContentNegotiator` gains an `html` flag on its `Negotiation` outcome: HTML is the default when the request has no `Accept` (or only `*/*`), and wins ties when `text/html` is among the best-quality media ranges. The format suffixes and `_format` tokens gain `html`. The RDF candidates are kept alongside, for the `Link` headers.
- **Rendering.** `HtmlView` builds the Thymeleaf model from the same Jena `Model` the RDF serialisers get: title, types, property rows, list links, and — for list pages — the members. `DocumentEndpointHandler` renders `templates/description.html` through Thymeleaf when the negotiation chose HTML. All values are escaped by `th:text`/`th:href`.
- **Error pages.** `HtmlErrorPages` decides *prefers HTML* (no `Accept`, or `Accept` contains `text/html`); `ProblemDetailAdvice`, `ResourceNotFoundHandler` and `NotFoundFallbackHandler` render `templates/error.html` for those requests and keep `application/problem+json` for the rest.
- **ETag.** The weak ETag of a description covers the negotiated media type: the HTML representation and the Turtle representation of one description have different ETags, so a browser and an RDF client never share a `304`.

## Test Strategy

- `HtmlRenderingIntegrationTest`: default-HTML, `Accept: text/html`, suffix and `_format`, `text/html;q=0` falling back to RDF, alternate links on HTML and on RDF responses, list page rendering, and the HTML 404/429 pages.
- The story-3 content-negotiation tests of feature 001 were updated: the default format is now HTML, the alternate count grew by one (HTML), and the framed JSON-LD document embeds one more alternate.
