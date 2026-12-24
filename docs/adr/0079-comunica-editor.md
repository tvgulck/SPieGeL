# 0079. A per-tenant Comunica federated query editor, loaded from a pinned CDN URL

- **Status:** Accepted (implemented in feature 052, branch `feature/052-comunica-editor`)
- **Date:** 2026-12-23

## Context

[ADR 0025](0025-federated-query-in-the-portal.md) decides that federated queries are offered in the portal and run by Comunica in the visitor's browser: SPieGeL runs no federated query on the server, and `/sparql` keeps refusing `SERVICE` ([ADR 0011](0011-query-policy.md)). FR-HTML-08 wants the portal to offer a SPARQL editor over the listed domains' public endpoints, and open question 37 expects each domain host to have a SPARQL editor too — the same editor, with Comunica as its engine (ADR 0025, decision 3). Feature 052 is phase 3 (minimal): it puts the per-tenant editor in place, disabled by default, as the smallest step that makes the ADR 0025 architecture real and manually testable in a browser.

Two constraints shape the phase. First, the insertion-position rule for the tenant configuration records: new settings go last, as one group record, so every existing positional argument keeps its meaning. Second, the timebox: a minimal phase must not add a heavy webjar or a new endpoint kind, and must keep every existing test green.

## Decision

- A tenant opts in with one new setting **`query-editor`** (`enabled`, `comunica-version`): the group record `QueryEditor`/`QueryEditorProperties` is **appended as ONE component at the END** of `TenantConfiguration`/`TenantProperties` (after `cacheRefresh` of feature 048), per the insertion-position rule; all canonical-constructor call sites repo-wide gained one trailing argument. **Disabled by default** (pin `5.2.0`, the release ADR 0025 names for its federated-query robustness over SPARQL endpoints), which preserves today's behavior exactly. An invalid version (not a pinned release number, e.g. `latest`) fails the boot at the mapping in the bootstrap, like an invalid layout rule.
- **The editor is a fixed per-tenant path, not an endpoint kind.** When enabled, the tenant serves an editor page at **`/editor`**, registered in `EndpointRouteRegistrar` next to the sitemap and `robots.txt`; a tenant that does not enable it gets no route, so the fallback answers **404**, exactly as before feature 052. The page holds a SPARQL query textarea and a results area, wired to Comunica in the visitor's browser; SPieGeL runs no federated query on the server.
- **The tenant's source list is serialized into the page as JSON**: one `{"type":"sparql","value":…}` object per `sparql` endpoint of the tenant, its URL formed from the tenant's base and the endpoint's path, in a `<script type="application/json">` data block the client script reads. Document endpoints are URI templates, not queryable sources, so they are not serialized; federating over the sources of several domains (the portal of ADR 0025, decisions 1–2) is a later phase.
- **Comunica is a pinned version, loaded from a pinned CDN URL** built from `comunica-version`: `https://rdf.js.org/comunica-browser/versions/v<version>/engines/query-sparql-rdfjs/comunica-browser.js`, on the Comunica project's own build host, loaded only when the editor is opened. **Phase 3 deviates from ADR 0025 decision 6** (which wants the pinned build served from the portal's own host, nothing fetched from a third party at run time): serving the file itself would mean shipping a heavy webjar or a vendored script, which the minimal phase explicitly avoids. The consequence is documented: **the editor needs network access to `rdf.js.org` and does not work offline**; the page still renders, but the Comunica script does not load. Self-hosting the pinned file is a later phase; an update of the pin is a deliberate configuration change, like any other dependency. **The engine path in this bullet is superseded by the 2026-12-24 amendment below; use `query-sparql`.**
- The editor page sets its own Content-Security-Policy (NFR-UI-03): `default-src 'self'; script-src 'self' 'unsafe-inline' https://rdf.js.org; connect-src 'self' https:; img-src 'self'` — the pinned build host in `script-src`, https endpoints in `connect-src` for the federation traffic. The existing pages keep their policy unchanged.
- **Server-side tests only.** A disabled tenant gets 404; an enabled tenant gets 200 with the editor markup, the pinned Comunica URL and the serialized source list; HEAD answers with the GET's Content-Length. **No browser test**: client-side federation is verified manually (enable the setting, open `/editor`, run a query). Named later phases: saved queries, server-side Comunica, result export, the portal-wide source list, the polite `fetch` of ADR 0025 decision 4, and self-hosting the pinned build (decision 6).

## Consequences

- A domain can offer its visitors a federated SPARQL editor on its own host with one opt-in setting, and the ADR 0025 architecture (federation on the consumer's side, in the browser) is real and manually testable; ADR 0006 holds: data is joined on the consumer's side.
- A tenant that configures nothing is unaffected: no route, 404 on `/editor`, no change to any page, and every existing test stays green.
- The editor works only online: a visitor without network access to `rdf.js.org` gets the page but not a running editor. This is the price of phase 3's no-webjar choice and is reversed by the later self-hosting phase.
- The serialized source list covers the tenant's own `sparql` endpoints only; the portal-wide federation of ADR 0025 (every listed domain, a visitor choosing a subset) needs the later portal phase, including how the source list is discovered.
- The inline wiring script and the JSON data block are a small piece of client code to maintain; the polite `fetch` of ADR 0025 decision 4 (bounded parallelism, `Retry-After`, overall time-out) is not yet implemented, so a federated query can send many requests to a domain within its rate limits (ADR 0022).
- **Later phases (not phase 3):** saved queries; server-side Comunica; result export; the portal-wide source list over every listed domain; the polite `fetch`; self-hosting the pinned Comunica build from SPieGeL's own host (ADR 0025, decision 6), which also removes the offline limitation.

## Amendment — real-backend verification corrects the engine build (2026-12-24)

The original phase-3 server-side tests pinned the URL but did not execute it in a browser. Real
QLever verification exposed that the originally selected `query-sparql-rdfjs` browser build cannot
query a remote SPARQL endpoint: both the configured `{type: "sparql", value: …}` source and a plain
URL string fail before any endpoint request with `No actors are able to reply` on the
`bus-query-source-dereference-link` bus. The same real-browser matrix against the official
`query-sparql` build succeeds with **both** source forms and returns the two invented organisations
through SPieGeL's real `/sparql` route to QLever 0.7.0.

**The normative engine path is therefore `engines/query-sparql/comunica-browser.js`, not
`engines/query-sparql-rdfjs/comunica-browser.js`.** The source-object serialization remains
unchanged: changing it to strings was tested and works too, but would be an unnecessary contract
change. Replacing Comunica or moving federation to the server was rejected as disproportionate and
contrary to ADR 0025. Self-hosting remains the separate deployment option of ADR 0083.

The same verification found that Comunica 5.2.0 returns `resultType` plus `execute()` and keys
bindings by RDF Variable objects, whereas the extracted island wiring expected the legacy `type`
plus `bindingsStream` shape and string keys. Island 1.0.1 adds a small tested adapter supporting
both result shapes and normalizing variable names; it does not change the query, source list or
rendered interface texts. The red-first evidence, independent build hashes and final browser matrix
are recorded in ADR 0124 and spec 096.
