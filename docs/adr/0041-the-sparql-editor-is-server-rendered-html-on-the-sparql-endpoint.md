# 0041. The SPARQL editor is server-rendered HTML on the `/sparql` endpoint itself; example queries are `.rq` files in the tenant configuration, and the prefixes are published as SHACL declarations

- **Status:** Accepted (implemented in feature 014, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

FR-SPARQL-03 wants an editor, a results table with clickable IRIs and a shareable URL per query, all in the browser; FR-SPARQL-04 wants example queries as `.rq` files under version control, listed on the front page and the `/sparql` page. Feature 008 already made `/sparql` answer the service description as HTML when no query is given, and feature 005 made HTML a negotiated format. The SPARQL 1.1 Protocol, however, fixes the defaults for query answers: without an `Accept` header a SELECT is answered with SPARQL JSON, and that must not change for protocol clients.

## Decision

- The HTML answer of `/sparql` is the **editor page**, rendered server-side (Thymeleaf `sparql` template, ADR 0027): a form pre-filled with the first example query, the tenant's prefixes as `PREFIX` lines, and the example queries with their URLs (`/sparql?query=…`).
- A query answered to a request whose `Accept` header asks for `text/html` renders the same page with the **results appended** (table with clickable IRIs for SELECT, boolean for ASK). The HTML answer only triggers on an explicit `Accept` header: without one, the protocol default SPARQL JSON is kept, so `curl`-style clients are unaffected.
- **Example queries are tenant configuration**: `examples: [{name, file, description}]`, each `file` an `.rq` classpath resource loaded at boot (missing file fails the boot). They are listed on the `/sparql` page and the front page.
- The **service description publishes the tenant's prefixes** as SHACL `sh:PrefixDeclaration` (`sh:prefix`, `sh:namespace`), so editors and clients can discover them (FR-SPARQL-03).

## Consequences

- One URL per query works in the browser and is shareable; protocol clients keep the standard formats.
- Examples live under version control as `.rq` files and fail fast at boot when missing; checking them against the store in the build is a follow-up.
- The portal's federated editor (FR-HTML-08, ADR 0025) can reuse the same page pattern with Comunica in the browser later.
