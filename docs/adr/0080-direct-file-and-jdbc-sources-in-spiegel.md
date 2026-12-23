# 0080. File and JDBC sources are also read directly in SPieGeL, next to Ontop and RML

- **Status:** Accepted (implemented in features 043, 045, 046, 049 and 050; amends ADR 0009)
- **Date:** 2026-12-23

## Context

[ADR 0009](0009-ontop-for-relational-sources.md) decided that relational sources which must be
current are translated per request by Ontop, running as a separate service with its own SPARQL
endpoint, that other non-RDF sources are materialised with RML in the loading chain, and that
non-RDF sources need no adapter of their own in SPieGeL.

Features 043 (CSV), 045 (JSON), 046 (PostgreSQL) and 049 (Trino) introduced outbound adapter
modules that read file and JDBC sources **directly inside SPieGeL**, per request, behind the
existing `ResourceRepository` port. That deviates from decisions 1 to 3 of ADR 0009 and needs an
explicit decision rather than silent drift.

The forces are the same as in [ADR 0073](0073-postgres-source.md): publishing a read-only file or
table should not require an export step, an RML processor or an extra Ontop service. The direct
route has a hard limit that the decision must state: it supports the repository's lookups (the
description of one resource and the application's own list and search queries), **not arbitrary
SPARQL**. A tenant that needs full SPARQL over relational data still needs Ontop or
materialisation. Access levels still follow the source's own accounts, views and row-level
security.

## Decision

1. Next to the routes of ADR 0009, SPieGeL may read non-RDF sources **directly** through its own
   outbound adapters: the data source kinds `csv`, `json`, `postgresql` and `trino`, each with a
   declarative mapping appended at the END of `DataSourceProperties`, per the insertion-position
   rule. ADR 0009 is **amended, not reversed**: Ontop and RML remain the routes for full SPARQL
   and for materialisation.
2. A direct source serves **resource descriptions and the application's own lookups only**. It is
   not a SPARQL endpoint: a tenant's `/sparql` still names a SPARQL data source (ADR 0009,
   decision 5, as amended by [ADR 0031](0031-configure-endpoints-by-kind.md)), and SPieGeL does
   not translate arbitrary SPARQL into SQL or into file scans.
3. Currentness differs per kind: file sources read once at boot unless `reloadSeconds` is set
   (feature 050, [ADR 0077](0077-file-iri-reload.md)); JDBC sources query per request, so they
   are current to the query. Which sources need to be current to the second remains
   [open question 28](../analysis/06-open-questions.md#architecture-and-operations).
4. Access levels for a direct source follow the source's own accounts and views, as ADR 0009,
   decision 4 states for an Ontop source; the credential-key mechanism of
   [ADR 0028](0028-tenant-configuration-in-yaml.md) is shared.

## Consequences

- No extra service is needed to publish a read-only CSV or JSON file, or a PostgreSQL or Trino
  table, as linked data descriptions. Deployment is simpler than with an Ontop service per source.
- The price is expressiveness: no arbitrary SPARQL over the source, no joins between the source
  and the triple store, and no full-text index on the source. A tenant that needs those keeps the
  Ontop or materialisation route of ADR 0009.
- SPieGeL now holds adapter modules for non-RDF sources, where ADR 0009 expected none. The
  hexagonal rule that outbound adapters implement the application's ports and define their own
  configuration types (ADR 0028, decision 4) is unchanged.
- The loading chain and RML are untouched: materialisation remains the way to publish sources
  that need full SPARQL, search or joins.
