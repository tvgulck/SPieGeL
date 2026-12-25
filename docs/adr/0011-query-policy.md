# 0011. Check callers' queries against a query policy before they run

- **Status:** Accepted
- **Date:** 2026-10-25
- **Amended:** 2026-12-17: only callers' queries are checked, by an adapter instead of the core; query templates are not checked; example queries are `.rq` files, checked when they are run; the timeout is configured per data source

## Context

SPieGeL deals with three kinds of SPARQL query, which differ in who writes them, where they are kept and how far they can be trusted:

| Kind | What it is for | Where it is kept | Checked against the policy |
|---|---|---|---|
| **Caller's query** | Whatever a caller sends to a configured SPARQL endpoint, `/sparql` (FR-SPARQL-01) | Nowhere: it arrives with the request | Yes, before it runs |
| **Query template** | Describes a resource on a description (document) endpoint, such as `/doc/{concept}/{id}` (FR-RA-01, FR-RA-02). It implements core functionality | In the YAML of the tenant configuration ([ADR 0028](0028-tenant-configuration-in-yaml.md)), or shipped with SPieGeL as a default | No |
| **Example query** | A starting point for people who use `/sparql` (FR-SPARQL-04) | In an `.rq` file, as part of the configuration of the HTML templates | Only when it is run: it is then a caller's query |

A caller's query is untrusted. Phase 2 makes `/sparql` public, for every access level. A query template is written and reviewed by the people who configure SPieGeL, like the rest of the configuration; a caller only supplies values that are bound into it as terms (NFR-SEC-04). An example query is content of a page until somebody runs it.

The security boundary is the store: each access level reads through its own read-only account, which can only see that level's graphs (NFR-SEC-01, NFR-SEC-02). Checks in SPieGeL are defence in depth. [Open question 29](../analysis/06-open-questions.md#architecture-and-operations) showed that restricting graphs by **rewriting** queries is too weak to be the boundary, because one missed construct leaks data. Still, a caller's query that can only do harm should be refused before it reaches the store:

- an update (`INSERT DATA`, `DELETE`, `LOAD`, `CLEAR`, `DROP`);
- a `SERVICE` call, which would make the store contact a host chosen by the caller, possibly an internal one (NFR-SEC-06).

A `FROM`, `FROM NAMED` or `GRAPH` that names a graph the level may not see is a different case. Refusing it would need a list of graphs per level in the tenant configuration, kept in step with the store by hand, and duplicating permissions that the store already enforces.

Checking query text with regular expressions is unreliable: comments, prefixes, escapes and line breaks defeat it. A parsed query can be checked reliably.

Not every store enforces graph permissions. Virtuoso does, with an account per level, and so does Fuseki with its access control; QLever and Oxigraph do not (question 29). A query on graphs, whether it names them or uses `GRAPH ?g`, is only safe on a store that limits what the level's account can see. A store without graph permissions is only safe if it holds nothing but what one level may see.

The core does not depend on `jena-arq` ([ADR 0010](0010-jena-graph-types-in-the-core.md)) and does not interpret queries. Parsing a query is work for an adapter.

## Decision

1. **The query policy applies to callers' queries only**, the queries that arrive on a configured SPARQL endpoint. Per tenant, it says:
    - the allowed query forms: `SELECT`, `CONSTRUCT`, `ASK` and `DESCRIBE`;
    - `SERVICE` is not allowed.

    The policy names no graphs. Adding a graph to a store needs no change to the configuration.
2. **An adapter checks callers' queries, not the core.** The core has no type for the policy and no port for the check. Whether the inbound (web) adapter or the outbound (SPARQL) adapter does it is decided when `/sparql` is built. Either way:
    - no caller's query reaches a store without the check;
    - the check is written once, in one adapter;
    - the query form is known before the result format is negotiated, which happens before the query runs ([request flow](../analysis/05-architecture/request-flow.md#sparql));
    - a violation is refused with `400` ([ADR 0016](0016-problem-details-for-errors.md)).
3. **The check parses the query and never matches on its text:**
    - it parses with strict SPARQL 1.1 syntax (in Jena, `QueryFactory` with `Syntax.syntaxSPARQL_11`), so an update fails as a parse error;
    - it checks the query form;
    - it rejects every `SERVICE`, also when nested in a subquery, `OPTIONAL`, `UNION`, `FILTER EXISTS` or `FILTER NOT EXISTS`. In Jena, this means walking the algebra: an `ElementWalker` on the syntax tree misses `SERVICE` inside `EXISTS`.

    Parsing knows the prefixes the tenant configures (FR-SPARQL-03). A store may predefine prefixes, such as Virtuoso's `bif:`; without them, queries that work on the store would fail to parse.
4. **Query templates are not checked**, neither when the configuration is loaded nor when they run. They are trusted configuration, covered by review and by tests. Values from a request are still bound into them as terms, never as text (NFR-SEC-04).
5. **Example queries are kept apart from query templates.** They are `.rq` files that belong to the configuration of the HTML templates, not to the YAML that holds the query templates. Loading them checks nothing. When an example is run, it goes to `/sparql` and is checked like any other caller's query.
6. **The store decides which graphs a level sees.** `FROM`, `FROM NAMED` and `GRAPH`, with an IRI or a variable, are not checked by SPieGeL: the level's account, or the store's own instance per level, only holds what the level may see. Each data source declares in the tenant configuration whether it **enforces graph permissions**: yes for a store with an account per level that can only read that level's graphs (Virtuoso, Fuseki with access control), no for a store without them (QLever, Oxigraph). The SPARQL adapter cannot detect this itself, so it is declared, and `spiegel-bootstrap` uses the declaration at start-up (decision 7).
7. **A store without graph permissions serves one access level only.** `spiegel-bootstrap` validates this at start-up ([ADR 0028](0028-tenant-configuration-in-yaml.md)) and refuses a tenant configuration if a data source that does not enforce graph permissions is shared by more than one access level. Such a store needs its own instance or index per level, as option 1 or 4 of question 29 describes.
8. **Queries are never rewritten.** SPieGeL refuses or passes a caller's query; it does not add filters or `VALUES` to restrict graphs.
9. **The SPARQL adapter enforces a timeout and a maximum number of results** on every query, query templates included. The timeout is configured per data source, because tenants can share one ([ADR 0031](0031-configure-endpoints-by-kind.md)), and the maximum number of results per tenant (NFR-OPS-02, NFR-PERF-03). An unbounded property path is not refused when parsing, because hierarchies need paths such as `skos:broader*` (FR-HTML-05). The timeout stops it.
10. **The README states** that each data source must be reached with a read-only account (NFR-SEC-01).

## Acceptance tests

The implementation includes tests with these queries and configurations. Each test names this ADR and the requirement it covers.

| Input | Expected |
|---|---|
| `INSERT DATA { … }` on `/sparql` | `400`, parse error; nothing reaches the store |
| `LOAD <http://…>` on `/sparql` | `400`, parse error |
| `SELECT * { SERVICE <http://internal-host/sparql> { ?s ?p ?o } }` | `400`, `SERVICE` not allowed |
| `SELECT * { GRAPH <private graph> { ?s ?p ?o } }` at the *public* level, on a store that enforces graph permissions | runs; the result is empty |
| `SELECT * FROM NAMED <private graph> { GRAPH ?g { ?s ?p ?o } }` at the *public* level, on a store that enforces graph permissions | runs; the result holds no triple from a private graph |
| `SELECT * { { SELECT * { SERVICE <http://internal-host/sparql> { ?s ?p ?o } } } }` (`SERVICE` in a subquery) | `400`, `SERVICE` not allowed |
| `SELECT * { ?s ?p ?o FILTER EXISTS { SERVICE <http://internal-host/sparql> { ?s ?p ?o } } }` (`SERVICE` in `EXISTS`) | `400`, `SERVICE` not allowed |
| `SELECT * { GRAPH ?g { ?s ?p ?o } }` at the *public* level, on a store that enforces graph permissions | runs; the result holds no triple from a private graph |
| `SELECT * { ?s ?p ?o }` without `GRAPH` or `FROM`, on a store whose default graph is the union of all graphs | runs; the result holds no triple from a private graph |
| `SELECT * { ?s (<p>|!<p>)* ?o }` (an unbounded property path) | stopped at the data source's timeout (`504`), within the bounded pool |
| A query that uses a prefix the tenant configures, without declaring it | parses and runs |
| An example query (`.rq` file) that contains `SERVICE` | SPieGeL starts; running the example on `/sparql` gives `400`, `SERVICE` not allowed |
| A query template in the YAML that contains `SERVICE` | SPieGeL starts; the policy does not apply to the template |
| A tenant configuration in which one QLever store serves two access levels | refused when loaded |

## Consequences

- The check guards the one place where untrusted queries enter. Query templates can use whatever their store supports, including syntax that the policy would refuse on `/sparql`.
- A faulty query template does not stop start-up. It is found by a test, or by the first request that uses it. Tests of the configuration therefore matter more.
- A broken example query is found when CI runs it ([ADR 0013](0013-tenant-configuration-delivery.md)) or when a visitor does, not when SPieGeL starts.
- The core stays free of SPARQL: it has no policy, no inspector port and no query text to interpret. The guarantee that the check is not bypassed moves from the core to the adapter, and needs its own test there.
- A caller who uses `SERVICE` for federation is refused. Federation is left to consumers ([ADR 0006](0006-resources-and-event-streams.md), question 31).
- The check depends on the parser. A store-specific syntax that strict SPARQL 1.1 does not accept, apart from predefined prefixes, cannot be used on `/sparql`.
- Graphs need no configuration in SPieGeL. A new graph is visible to the levels whose accounts may read it, as soon as it is in the store.
- SPieGeL offers no second check on graphs. The read-only account per level, or the separate instance per level, is the only boundary for graphs. A wrong account is not caught by SPieGeL, so the store's permissions need their own tests in the loading chain.
- Graph permissions become an explicit, declared property of each data source. A wrong declaration is a configuration error that the loading check cannot detect.
- Option 3 of question 29 (one store with named graphs, restricted by rewriting) is ruled out for good. Stores without graph permissions are only possible as one instance or index per level.
- `DESCRIBE` is answered by the store's own algorithm, within the same account, timeout and result limit.

## Amendment (tech-ontop follow-up, work item A option A)

Decisions 6 and 7 are now implemented in their conservative form (Option A of
[the design analysis](../analysis/05-architecture/ontop-per-level-routing-and-graph-permissions-design.md)):

- Each data source may declare `graph-permissions` (appended to `DataSourceProperties`, after
  `emissionOrder`, per the insertion-position rule). **Deliberate reading:** absent means
  *undeclared* and keeps today's behaviour; the declaration becomes enforceable per source as
  tenants declare it, and making it mandatory is a later, breaking change of its own.
- The start-up validator refuses a data source that declares `graph-permissions: false` **and**
  names two or more access levels in `level-credential-keys` — the unambiguous case of a source
  without graph permissions explicitly shared by several levels on one URL. Red-first pinned in
  `ConfigurationValidatorTest`; binding and compatibility pinned in
  `DataSourcePropertiesGraphPermissionsTest`; a commented example sits in `application.yml`.
- **Residual (Option B):** the credential-fallback case — unmapped levels of a multi-level tenant
  reaching the source through the default credential (`authorizationFor` falls back to
  `defaultCredentialKey`) — is not yet refused. It needs the tenant → level → source model that
  the per-level routing phase (ADR 0116, decision 2) introduces, and is scheduled with it.
