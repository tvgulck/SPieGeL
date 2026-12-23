# 0066. HEAD responses carry the exact Content-Length of the GET

- **Status:** Accepted (implemented in feature 039, branch `feature/039-head-content-length`)
- **Date:** 2026-12-23

## Context

FR-CN-09 and AC-3.10 require a `HEAD` request to return the same status and headers as `GET` on the same URL, including `Content-Length`, with an empty body. Link checkers and monitoring tools rely on that length to verify a resource without downloading it. The handlers answered `HEAD` with `response.body(null)` — the same status and headers, but no `Content-Length`: the `GET` body was streamed through the message converters, so the servlet container answered chunked and no length existed to copy. RFC 9110 §9.3.2 allows a `Content-Length` in a `HEAD` response only when it equals the length the corresponding `GET` would have sent, so the length must be measured on the exact body the `GET` delivers.

## Decision

- A shared **`HeadContentLength`** helper answers every description-style response: the `GET` body is **serialised once**, its length becomes the **`Content-Length` of the response — on the `GET` as well**, so a `HEAD` and its `GET` always agree — and a `HEAD` gets an **empty body** with that same header. A `HEAD` is detected with `HttpMethod.HEAD.matches`, the mechanism AC-3.10 introduced.
- The helper has overloads for `byte[]`, `String` (UTF-8) and a Jena `Model` with the response's content type. The model is serialised with **`RdfFormat.langOf(MediaType)`**, a new static method that `JenaModelHttpMessageConverter` now also uses to write a `GET` body: the measured body and the delivered body are the same code, so they cannot drift apart. A content type no offered format matches keeps the previous behaviour (a `GET` model body, a `HEAD` empty, no `Content-Length`).
- Applied to the **document endpoint** (descriptions and paged lists, RDF and HTML branches), the **dataset description**, the **front page** and the **SPARQL endpoint** (SELECT/ASK results, CONSTRUCT/DESCRIBE in RDF and HTML, the service description, the editor page). The framed JSON-LD variants (ADR 0017) keep their serialisation, now passed as bytes.
- The cost is one buffered copy of the body per request instead of streaming; every description is bounded by the query policy (ADR 0011), so the buffer stays small.

## Consequences

- Link checkers and monitoring tools get the exact length of a resource without transferring it; a change in length signals a change in the resource.
- `GET` responses now carry an explicit `Content-Length` where the container would otherwise have answered chunked — a compatible change that also helps caches and clients plan a transfer.
- The other endpoints (collection, search, events, portal, sitemap, robots, static resources) keep their current `HEAD` handling; applying the helper there is a small follow-up.
