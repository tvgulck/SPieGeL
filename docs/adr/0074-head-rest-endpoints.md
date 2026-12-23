# 0074. HEAD on the remaining endpoints carries the exact Content-Length of the GET

- **Status:** Accepted (implemented in feature 047, branch `feature/047-head-rest-endpoints`)
- **Date:** 2026-12-23

## Context

ADR 0066 (feature 039) introduced the `HeadContentLength` helper and applied it to the document endpoint, the dataset description, the front page and the SPARQL endpoint; the other endpoints — collection, search, events, portal, sitemap, robots, static resources — were left as a small follow-up. They still answered `HEAD` with `response.body(null)`: the same status and headers as `GET`, but no `Content-Length`, because the length of the `GET` body was never measured. FR-CN-09 and RFC 9110 §9.3.2 allow a `Content-Length` in a `HEAD` response only when it equals the length the corresponding `GET` would have sent, so the length must be measured on the exact body the `GET` delivers.

## Decision

- The same **`HeadContentLength`** helper — unchanged — now also answers the remaining handlers, replacing their `response.body(null)` answer for a `HEAD`:
  - **`CollectionEndpointHandler`**, at its three answer points: the RDF branch of the subject-bound collection and of the query collection (the framed JSON-LD variants keep their serialisation, passed as `byte[]`; the other formats go through the model overload with the variant's media type, like the document handler) and the shared HTML branch (`String` overload);
  - **`SearchEndpointHandler`, `EventsEndpointHandler`, `PortalEndpointHandler`**: the HTML branch through the `String` overload, the RDF branch through the model overload;
  - **`SitemapHandler`** and **`RobotsTxtHandler`** through the `String` overload, **`StaticEndpointHandler`** through the `byte[]` overload.
- **No exceptions were needed**: none of these handlers streams its body — each already builds the whole answer in memory (a rendered template, a built model, a read file) — so the length is known up front and the helper's single buffered copy adds nothing the handler did not already hold.
- **Error responses and redirects keep their current handling** (no `Content-Length`), as in 039: the `410` tombstone of the collection handler is an error response and stays untouched. The plain `application/json` variant that no offered format matches keeps the helper's documented fallback — left to the message converters, a `GET` model body and a `HEAD` empty one.

## Consequences

- Every `GET` endpoint of a tenant now carries an exact `Content-Length` and answers `HEAD` with that same length and an empty body; link checkers and monitoring tools can verify any published URL without transferring it.
- `GET` responses carry an explicit `Content-Length` where the container would otherwise have answered chunked — a compatible change that also helps caches and clients plan a transfer.
- A graph built separately for the `HEAD` (for example the events graph, whose event nodes are blank nodes) serialises to a different byte string than the `GET`'s build — blank node labels are UUID-based — but to a string of the **same length** (the labels are fixed-length, and the writers generate their labels deterministically), so the measured length still equals the delivered length; verified for Turtle, N-Triples, RDF/XML, JSON-LD and the framed JSON-LD writer.
