# Run an Ontop source: relational data as an ordinary SPARQL data source

Feature 088 (ADR 0116) realises the per-request translation route of ADR 0009: an Ontop service
translates every SPARQL query to SQL over a relational database, and SPieGeL reads the Ontop
endpoint as an **ordinary `kind: sparql` data source** — like a triple store. There is no kind
`ontop`, no extra adapter module and no change to the core ports; the R2RML mapping and the
database connection are configuration of the Ontop service, which SPieGeL never sees.

This document describes how to deploy the route, where the credentials live, and what the route
does not do. The verified SPARQL subset is the compatibility matrix in
[spec 088](../specs/088-ontop-r2rml-per-request/spec.md); a tenant whose needs exceed it
**materialises instead** (ADR 0009) — SPieGeL never rewrites queries to work around a gap
(ADR 0011, decision 8).

## Verified versions

The route was verified end to end (opt-in Testcontainers suite in `spiegel-bootstrap`, run with
`-Dspiegel.test.ontop.testcontainers=true`) against exactly these versions:

| Component | Version | Note |
|---|---|---|
| Ontop image | `ontop/ontop:5.5.0` | official image; verified digest `sha256:d19a2055b02812c8ecc0a00cca1733c1669c4143dfeb728acbfdff92b45e94d7` |
| PostgreSQL image | `postgres:16-alpine` | same image as the feature 046 container test |
| PostgreSQL JDBC driver | `org.postgresql:postgresql:42.7.15` | sha256 `9776fca62dfc84f312d5c1aff9791f6f3cf56d518a8eca4a3a8dca7a95ef8881` |
| Trino image | `trinodb/trino:484` | verified with `io.trino:trino-jdbc:484`; caveats in the spec 088 matrix |
| Trino JDBC driver | `io.trino:trino-jdbc:484` | same version the feature 049 adapter pins |

The official Ontop image **bundles no JDBC driver** (verified against the pinned image). Mount the
driver jar into `/opt/ontop/jdbc/` — that directory is on the Ontop classpath — or bake it into a
derived image. The optional compose service does the mount through a one-shot download job.

## Try it locally

```sh
docker compose --profile ontop up ontop
# SPARQL endpoint: http://localhost:8090/sparql
```

The `ontop` compose profile starts three services and leaves the default environment (Fuseki)
untouched:

- `ontop-db` — PostgreSQL with the example seed (`countries`, a three-level `concepts` hierarchy,
  and a slow view used by the timeout test);
- `ontop-jdbc` — one-shot job that downloads the pinned PostgreSQL JDBC driver, with a sha256
  check, into a shared volume;
- `ontop` — the Ontop endpoint on host port **8090** (8080 is SPieGeL's own default port), with
  the example R2RML mapping mounted read-only.

The example mapping and seed are the files under
`spiegel-bootstrap/src/test/resources/ontop/` — the same files the verification suite runs. They
live in the test resources because SPieGeL never reads the mapping itself; copy them as the
starting point for your own mapping.

Declare the source in `spiegel-bootstrap/src/main/resources/application.yml` (a commented example
ships in that file):

```yaml
spiegel:
  data-sources:
    ontop-store:
      kind: sparql
      url: http://localhost:8090/sparql
      credential-key: ontop-public   # optional; see the two credential hops below
      timeout: 30s
  tenants:
    voorbeeld:
      default-data-source: ontop-store
```

Every existing kind switch treats the source as a SPARQL endpoint: the configuration validator
accepts it, `ApplicationConfig.repositoryOf` builds the `SparqlEndpointRepository`, a `/sparql`
endpoint that names it answers callers' queries through the existing `QueryPolicy` (`SELECT`,
`CONSTRUCT`, `ASK`, `DESCRIBE` pass; `SERVICE` and updates are refused with `400` before anything
reaches Ontop), and the dataset metadata publishes its URL as the access point when it is the
tenant's default data source.

## The two credential hops

Two separate credential hops exist, and confusing them is the most common deployment mistake:

1. **SPieGeL → Ontop.** Optional HTTP Basic credentials on the SPARQL requests. Declare
   `credential-key` (and optionally `level-credential-keys` per access level, FR-AC-03); SPieGeL
   resolves the key through the platform's `SecretStore` (`SPIEGEL_SECRET_<KEY>` holds
   `username:password`) and sends the header. The Ontop endpoint must be configured to require
   them (or left open on a trusted network).
2. **Ontop → database.** The JDBC URL, user and password of the Ontop service itself
   (`ONTOP_DB_URL`, `ONTOP_DB_USER`, `ONTOP_DB_PASSWORD` in the official image). SPieGeL never
   sees these. **This is where the access-level restriction actually lives**: the database account
   reads only what that level may see, through views or row-level security.

## One endpoint per access level

An Ontop endpoint holds **one** JDBC account, so the per-level separation of ADR 0009, decision 4
is realised by deploying **one Ontop endpoint per access level**, each with its own database
account, and declaring each endpoint as its own named data source. An Ontop source enforces no
graph permissions at the SPARQL level, so under ADR 0011, decisions 6–7 it serves exactly one
access level.

Feature 088 phase 1 serves **one level per source** (typically `PUBLIC`). Routing a caller's
level to that level's data source is **not** wired today: routing is per endpoint
(`tenant:endpointPath`), and `level-credential-keys` varies credentials on one URL only. A tenant
that needs several levels on relational data waits for the later phase named in ADR 0116,
decision 2, or materialises per level. Until the graph-permissions declaration of ADR 0011,
decisions 6–7 is implemented, nothing at boot validates the single-level rule — it is operator
convention, not a mechanical check.

## Probe, monitoring and capacity

- **The health probe really reaches the database.** `DataSourceHealthIndicator` sends
  `ASK { ?s ?p ?o }` to every `kind: sparql` source. Verified against the pinned Ontop version:
  with the database down behind a live Ontop service the probe fails (Ontop answers HTTP 500, the
  source reports `DOWN`), and when the database returns the probe recovers **without restarting
  the Ontop service**. An Ontop source therefore needs no separate probe hack — but it does need
  the database to be reachable from the Ontop service.
- **Every query becomes SQL.** The per-data-source `timeout`, the result ceiling (ADR 0011,
  decision 9) and the description cache bound the load per request; the source database's capacity
  remains the operator's responsibility. There is deliberately **no SPieGeL-side connection pool**
  for an Ontop source — pooling lives in the Ontop service (unlike the direct JDBC sources of ADR
  0091/0092).
- **One extra service per source per level** to deploy, monitor and patch (ADR 0009
  consequences). Monitor the Ontop service itself (its `/actuator/health`), its JDBC pool, and the
  SQL it generates; upgrading either the Ontop image or SPieGeL's Jena version re-runs the
  compatibility matrix.

## Limitations

- **No full-text search** (FR-SRCH-01): an Ontop source has no full-text index. Search endpoints
  keep naming a store; keyword search over relational data needs a materialised store.
- **No federation**: `SERVICE` stays refused by the query policy, also nested; an Ontop source and
  a store are never joined in one query.
- **The query subset of the compatibility matrix** (spec 088). Verified gaps on Ontop 5.5.0:
  arbitrary-length property paths (`skos:broader*`, `+`, `?`) are **refused** — transitive
  hierarchies (FR-HTML-05) need materialisation; fixed sequence paths and named graphs
  (`rr:graphMap`) work. Query templates are not checked at runtime: they must stay within the
  matrix's subset, guarded by the integration suite.
- **No writes**: no SPARQL UPDATE or any other write access through Ontop.
- **Trino caveats** (verified on the pinned combination): the JDBC URL must name catalog and
  schema (`jdbc:trino://host:8080/tpch/tiny`), and no password may be set — the Trino JDBC driver
  requires TLS as soon as a password is set, while the default Trino image has no authentication.
  A Trino deployment with password authentication needs TLS configured on both sides.
