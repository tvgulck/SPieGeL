# Adapter test traceability note

**Date:** 2026-12-23
**Branch:** `documentation/adapter-test-traceability` (source, based on `a995f7b`); central integration on `integration/adapter-test-traceability`
**Driver:** extend genuine requirement traceability to the file and JDBC adapters, without production-code changes or additional containers.

## Scope and method

The later scope change gives feature 097 exclusive ownership of the complete Trino module. This change therefore covers only the test sources of `spiegel-adapter-out-csv`, `spiegel-adapter-out-json`, `spiegel-adapter-out-xml` and `spiegel-adapter-out-postgresql`, plus this note. **No Trino file was changed**, so there are no Trino comments to coordinate centrally. Trino was not included in the test run and is not reported as a skip.

All test sources in the four modules were read against [functional.md](functional.md), [non-functional.md](non-functional.md), the relevant feature specifications in `docs/specs/` and the referenced ADRs. Only method-level javadoc was added where the assertions themselves pin a clearly identified clause of a requirement. The four Java files have **22 inserted lines and no deleted lines**; no assertion, test body, production code, POM, existing traceability metadata or phase metadata was changed. The source change left Bootstrap, REST, SPARQL-endpoint, Ontop, `mkdocs.yml`, `docs/adr/README.md` and open questions untouched. Central integration updates only this branch line, this clarification and the note's MkDocs navigation entry.

The references below are deliberately clause-specific. Naming an ID is not a claim that the test verifies every sentence of that requirement.

## Added references, with evidence and limits

| Requirement | Test | Evidence that the assertions pin the stated clause | Explicit limit |
|---|---|---|---|
| **FR-DS-02** — declarative CSV file-mapping clause | `spiegel-adapter-out-csv/.../CsvClasspathStreamingTest.java` — `aClasspathResourceAboveTheThresholdStreamsPerQuery` | The repository is configured with a `classpath:` CSV, a subject template and column-to-predicate mappings. With the threshold set below the row count, the test asserts streaming mode, the exact subject and mapped code, language-tagged label and typed population triples, a graph size of three (the empty note adds nothing), reachability of the last row and an empty result for an unknown id. Thus the declarative CSV mapping still produces the configured RDF when the source is streamed. | This does **not** verify the RML loading-chain/materialisation or Ontop/R2RML arrangements described elsewhere in FR-DS-02, Web APIs, or a description ceiling. The empty repository result is not an HTTP `404` assertion, so FR-URI-06 is not claimed. |
| **FR-DS-02** — declarative JSON file-mapping clause | `spiegel-adapter-out-json/.../JsonResourceRepositoryStreamingTest.java` — `aLargeGeneratedFileIsStreamedWithTheDefaultSettings` | A generated JSON file larger than the default byte threshold is loaded through declarative JSON-pointer mappings. The test asserts streaming mode, the exact subject and all five mapped triples (including the nested capital pointer), graph size five, an empty result for an unknown id and reachability of the final record. This pins publication of a JSON file through its configured mappings on the streaming path. | No RML/Ontop, Web API, HTTP `404`, or NFR-OPS-09 ceiling/incomplete-response behaviour is asserted. |
| **NFR-OPS-02** — borrow-time-out clause | `spiegel-adapter-out-postgresql/.../PostgresqlConnectionPoolTest.java` — `anExhaustedPoolTimesOutAndRecoversWhenAConnectionIsReturned` | With `maxSize=1` and a configured 300 ms borrow timeout, one connection is held. A second borrow asserts an `SQLException` whose message contains `borrow time-out`; after the held connection is returned, borrowing succeeds and only one physical connection has been created. This pins the presence of a borrow-time-out failure path and recovery. | The test does **not** measure elapsed time, so it does not prove the exact 300 ms deadline. It does not assert a bounded waiting queue, query timeouts, or web `429`/`503`/`Retry-After` behaviour. It uses H2 in PostgreSQL compatibility mode, not a real PostgreSQL container. |
| **NFR-OPS-02** — bounded-concurrency clause | `spiegel-adapter-out-postgresql/.../PostgresqlConnectionPoolTest.java` — `concurrentBorrowersNeverExceedThePoolSize` | Twelve threads repeatedly borrow, execute `SELECT 1` while holding the connection, and return it. The test tracks simultaneous borrowers and asserts that the maximum observed is at most the configured `maxSize=3`; total created and current physical connections are also at most three, and all connections are returned. Since each borrower executes its query while holding a pooled connection, this pins the pool-backed bound on concurrent work for this data source. | It does not assert a bounded queue of waiting queries, a query execution timeout, or HTTP backpressure. It is an H2 compatibility-mode test, not real PostgreSQL verification. |
| **NFR-OPS-02** — bounded-concurrency clause at repository level | `spiegel-adapter-out-postgresql/.../PostgresqlResourceRepositoryPoolingTest.java` — `concurrentQueriesShareTheBoundedPool` | Eight threads each execute ten repository queries against a pool with `maxSize=2`, alternating ids and asserting that every query returns its own two-triple description. The test asserts that total created and current physical connections never exceed two and that all are idle afterwards. The repository holds a borrowed connection while executing and reading each query, so the physical-connection ceiling bounds the concurrent repository work sharing this data source. | The direct assertions concern correct answers and the physical-connection ceiling; there is no independent in-flight-query counter, bounded waiting-queue assertion, query timeout, or web backpressure assertion. H2 is not a substitute for the skipped real-PostgreSQL test. |

## Existing references verified and deliberately not changed

- CSV already names **FR-DS-02** at class level in `CsvResourceRepositoryTest`, `CsvLargeFileTest` and `CsvTableTest`.
- JSON already names **FR-DS-02** at class level in `JsonResourceRepositoryTest`.
- All three XML test classes already name **FR-DS-02** at class level: `XmlTableTest`, `XmlResourceRepositoryTest` and `XmlResourceRepositoryPhase2Test`. No artificial extra XML identifier was added merely to increase the count.
- PostgreSQL already names **FR-DS-02** at class level in `PostgresqlResourceRepositoryTest` and in the opt-in `PostgresqlContainerTest`. The latter reference was not treated as executed verification because that test was skipped in this run.
- Before this change, none of these four modules named **NFR-OPS-02** in its test sources. The three new PostgreSQL references are limited to the clauses described above; they do not rewrite the existing feature or phase metadata.

## Deliberately left without an identifier

- `unknownIdYieldsNotFound` and equivalent repository tests in the file/JDBC adapters assert only `Optional.empty()`. They do not assert an HTTP `404`, and they do not test the non-disclosure rule for a known but unauthorised resource. **FR-URI-06 and NFR-SEC-07 were therefore not added.**
- Subject-template and template-matching tests do not, by themselves, verify FR-URI-13's document-endpoint declaration of an arbitrary resource-URI template filled from path variables. **FR-URI-13 was not added.**
- Exact mapped-graph assertions do not verify FR-RA-06's endpoint-profile query semantics or the complete “no more and no less” description assembly, including triples added by SPieGeL itself. **FR-RA-06 was not added.**
- XML doctype/external-entity refusal and CSV/JSON unsupported-scheme tests pin parser hardening or supported-location validation. They do not establish NFR-SEC-06's policy for caller-supplied URLs and configured data sources. **NFR-SEC-06 was not added.** Likewise, the PostgreSQL invalid-table-name test does not prove that request values are bound parameters, so **NFR-SEC-04 was not added**; no test here proves read-only credentials or the absence of every update operation, so **NFR-SEC-01 was not added**.
- Large-file streaming tests do not assert a configurable per-tenant triple ceiling, an incomplete marker in RDF and a header, or the corresponding metric. **NFR-OPS-09 was not added.** Pool metrics tests tag meters with `kind=postgresql`, but do not assert tenant/data-source labels, request identifiers, structured request logging or the privacy rules; **NFR-OPS-05 was not added.**
- No identifier was added just because a test exercises a related feature. In particular, streaming alone is not treated as proof of bounded descriptions, and a pool-size assertion is not treated as proof of the whole backpressure requirement.

## Remaining gaps (honest list)

### Repository-wide identifier audit

Method: an exact-match search for each of the **106 unique requirement identifiers** in `functional.md` and `non-functional.md` over every tracked file under a `src/test/` directory, excluding build output. At both HEAD and the final worktree, **57 of 106 identifiers are named in at least one test file and 49 are not**. The global count is unchanged: FR-DS-02 and NFR-OPS-02 were already named elsewhere in the repository. The change adds precision in the four affected test classes, not a new globally covered requirement. This is a **name audit, not proof of behavioural coverage or of absence of coverage**.

**Functional requirements not named in any test source (28):**
FR-CN-01, FR-CN-04, FR-CN-05, FR-CN-06, FR-CN-07, FR-CN-08, FR-CN-10, FR-DS-01, FR-DS-03, FR-EP-01, FR-EP-02, FR-EP-03, FR-EP-04, FR-EP-05, FR-HTML-01, FR-MT-01, FR-MT-02, FR-RA-01, FR-RA-02, FR-RA-03, FR-RA-04, FR-RA-06, FR-RA-07, FR-SPARQL-02, FR-URI-01, FR-URI-02, FR-URI-05, FR-URI-13.

**Non-functional requirements not named in any test source (21):**
NFR-OPEN-01, NFR-OPEN-02, NFR-OPS-01, NFR-OPS-06, NFR-OPS-07, NFR-PERF-01, NFR-PERF-04, NFR-PERF-05, NFR-PRIV-01, NFR-PRIV-02, NFR-PRIV-03, NFR-Q-02, NFR-Q-03, NFR-SEC-01, NFR-SEC-02, NFR-SEC-04, NFR-SEC-05, NFR-SEC-06, NFR-SEC-07, NFR-UI-01, NFR-UI-02.

Within the four reviewed modules, the only requirement IDs named after this change are **FR-DS-02** (CSV, JSON, XML and PostgreSQL) and **NFR-OPS-02** (PostgreSQL). That does not mean the other requirements have no relevant behaviour there; it means this review did not find a sufficiently precise assertion to label without overclaiming. Important remaining adapter-level gaps include the web-level `404`/non-disclosure behaviour, arbitrary endpoint URI templates, configured-query description semantics, read-only and query-parameter security guarantees, caller-supplied URL policy, tenant-aware metrics/logging, bounded-description signalling, and the bounded queue and web backpressure portions of NFR-OPS-02.

## Test run

Command (Homebrew OpenJDK **21.0.13.1**, Maven **3.10.3**, central settings `/tmp/maven-settings-central.xml`; `JAVA_HOME` and `PATH` were set to that JDK):

```text
mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true \
  -pl spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-csv,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-json,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-xml,spiegel-adapter/spiegel-adapter-out/spiegel-adapter-out-postgresql \
  -am
```

No opt-in container property was supplied. The final run ended at `2026-12-23T23:17:06+01:00` with **BUILD SUCCESS** in **18.136 s**.

| Module | Tests reported | Failures | Errors | Skipped | Executed |
|---|---:|---:|---:|---:|---:|
| CSV | 46 | 0 | 0 | 0 | 46 |
| JSON | 101 | 0 | 0 | 0 | 101 |
| XML | 50 | 0 | 0 | 0 | 50 |
| PostgreSQL | 44 | 0 | 0 | 1 | 43 |
| **Total for the four modules** | **241** | **0** | **0** | **1** | **240** |

The reactor dependencies also passed: model 3 tests, application 28 tests and shared file reader 39 tests, all with zero failures, errors and skips.

The **only skipped test** in the four-module run was:

```text
be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlContainerTest
  mappedTriplesAgainstARealPostgresql
```

Surefire records: `System property [spiegel.test.postgresql.testcontainers] does not exist`. Consequently, **no real PostgreSQL/Testcontainers verification is claimed**; the executed PostgreSQL tests use H2 in PostgreSQL compatibility mode. No Trino test was run or counted as a skip because of the feature-097 scope change.
