# Cross-domain label extracts: the refresh CI job (feature 094 phase 1)

Feature 094 phase 1 ([ADR 0122](../adr/0122-cross-domain-resource-labels-design.md), [spec 094](../specs/094-cross-domain-resource-labels/spec.md)) delivers cross-domain labels as **configured extracts**: Turtle files in the shared configuration, produced ahead of time by the extraction tool in the `spiegel-tools` module and consumed at runtime through the **explicit `label-sources.cross-domain-files` component** (product-owner amendment of 2026-12-26, AC-2.5) — no request-time fetching. The separate AC-2.5 cache/ETag follow-through is implemented on the repository side and **TICKED on the final parent reactor build (offline BUILD SUCCESS)** (see Consumption below and the final parent-evidence note).

The **scheduled CI job that refreshes the extracts lives in the configuration repository, outside this repository**, and needs an owner (ADR 0026 consequences). This guide is the contract that job implements.

## What the job does

1. Checks out this repository (for the tool) and the configuration repository (for the extracts).
2. Runs the extraction tool against the source tenant's **public** SPARQL endpoint with a configured, bounded query.
3. On success, opens a **reviewed merge request** in the configuration repository with the refreshed extract; on failure, reports the failure and leaves the previous extract untouched (the tool exits `2` and writes nothing).

Recommended cadence: **nightly** (spec 094, Open Choices 3 — matching the source domains' release-day change pattern). Placement: a distinct classpath directory such as **`labels/`** next to `vocabularies/` remains a useful *review* convention (Open Choices 4), but it is **not** what drives runtime behaviour — since the 2026-12-26 amendment the tenant's **`label-sources.cross-domain-files`** component is the explicit marker, and no `labels/`-versus-`vocabularies/` path filter is used (product owner, approval A).

## Running the tool

Prerequisites: a checkout of this repository, Java 21, Maven. The tool runs with the source's **public** credentials, resolved from the **reviewed** data-source configuration (AC-2.1, settled) — never from an arbitrary raw key name, and with **no anonymous fallback**.

```bash
# 1. Build the tool and assemble its runtime classpath (run from the SPieGeL checkout).
mvn -pl spiegel-tools -am package \
    org.apache.maven.plugins:maven-dependency-plugin:3.10.0:copy-dependencies \
    -DoutputDirectory=target/lib

# 2. Run one extraction. --config names the reviewed YAML and --source the data source under
#    spiegel.data-sources whose PUBLIC credential key is resolved; the query file is reviewed
#    configuration (see below). Secrets come from masked SPIEGEL_SECRET_<KEY> env placeholders
#    (placeholder values shown; no real credentials).
java -cp "spiegel-tools/target/classes:spiegel-tools/target/lib/*" \
    be.vlaanderen.omgeving.spiegel.tools.labels.LabelExtractTool \
    --endpoint https://data.source-domain.example/sparql \
    --query-file labels/source-domain.rq \
    --out labels/source-domain.ttl \
    --config config/spiegel.yml \
    --source source-domain \
    --credential-key source-domain-public \
    --source-tenant source-domain \
    --max-resources 10000 \
    --languages en,nl
```

Required arguments: `--endpoint <url>`, `--query-file <file>`, `--out <file>`, **`--config <file>`** (the reviewed YAML) and **`--source <name>`** (the data source under `spiegel.data-sources`). Optional: `--credential-key <key>` (a guard that must match the resolved key), `--max-resources <n>`, `--source-tenant <id>`, `--source-endpoint <url>`, `--languages <en,nl>`, `--timeout-seconds <n>`. The `--endpoint` must **exactly match** the reviewed source's `dataSource.url`; a mismatch is refused before any HTTP request.

Credential resolution (AC-2.1, settled): the source's public credential key is **`level-credential-keys.PUBLIC`** when present, otherwise the reviewed source **`credential-key`** fallback; the secret itself is read only through a masked **`SPIEGEL_SECRET_<KEY>`** environment placeholder and is never written or logged. An unknown source, a source without a public key, a malformed configuration, an internal/unknown/misspelled key, a `--credential-key` that does not match the resolved key, **or an `--endpoint` that does not exactly match the reviewed source's `dataSource.url`** is **refused before any HTTP request** (zero-request refusal) — there is **no anonymous fallback**.

Exit codes: `0` success (a one-line report on stdout), `1` usage/configuration error (an unreadable/malformed reviewed configuration, an unknown source, a missing public key or a credential-key mismatch — all **before any HTTP request**), `2` extraction failure (the report on stderr names the failure; **the previous extract at `--out` stays untouched**, because the tool writes atomically). The job must treat `2` as "keep the previous extract and alert", not as a reason to delete or truncate it.

**Packaging (thin vs exec JAR):** the build keeps the main artifact an ordinary **thin JAR** (`spiegel-bootstrap-…jar`, ~158 KB, no `BOOT-INF`) for the offline label tool run via `java -cp`, and attaches the executable Spring Boot archive separately as **`spiegel-bootstrap-…-exec.jar`** (~57 MB, with `BOOT-INF`) via the `spring-boot-maven-plugin` `exec` classifier. External **`java -jar` automation must use the `-exec.jar` name** — the thin JAR is not directly executable with `java -jar`.

**Packaged evidence (disposable worker run; fake secrets on loopback — no real credentials, no live owner/external-tenant verification):** an 18-module `package` + `copy-dependencies` completed **SUCCESS**; the thin main JAR is ~158 KB with no `BOOT-INF` and the exec JAR ~57 MB; a plain `java -cp` loopback extraction with fake secrets succeeded with the expected PUBLIC Basic header, query and Turtle; internal/unknown/missing secrets added **zero requests** (one request across four invocations) with no secret markers; the exec application started and stopped. Later test-only changes left production byte-identical to the packaged copy.

## The configured query

The query file is reviewed configuration. Contract: a `SELECT` projecting exactly `?resource ?predicate ?label`, with its own `LIMIT` as defence in depth. Example:

```sparql
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
PREFIX dct: <http://purl.org/dc/terms/>
SELECT ?resource ?predicate ?label
WHERE {
  VALUES ?predicate { rdfs:label skos:prefLabel dct:title }
  ?resource ?predicate ?label .
  # Narrow to the curated code list, e.g. by graph or namespace:
  # FILTER(STRSTARTS(STR(?resource), "https://data.source-domain.example/id/concept/"))
}
LIMIT 500
```

The tool enforces the extract contract itself, whatever the query returns: only the three label predicates (`rdfs:label`, `skos:prefLabel`, `dct:title`), only literals in the `--languages` set or untagged, and at most `--max-resources` distinct resources — a source that exceeds the bound fails the refresh with a clear message instead of producing an unbounded extract (AC-2.3; default bound 10 000, spec 094 Open Choices 2).

## Security contract

*(Status note: the bullets below describe the implemented, settled tool. AC-2.1/Open Choices 9 is **settled** — the product owner chose credential-bearing execution — and AC-2.1 is **ticked** on the final parent reactor build. The earlier anonymous-execution text is **historical**.)*

- The tool runs with the source's **public** credentials only (NFR-SEC-02, NFR-SEC-07), resolved from the **reviewed** `--config`/`--source` configuration: PUBLIC `level-credential-keys.PUBLIC` first, otherwise the reviewed source `credential-key` fallback; the secret is read via a masked `SPIEGEL_SECRET_<KEY>` placeholder and never logged. **AC-2.1 is TICKED** (Open Choices 9 settled for credential-bearing execution). Unknown/internal/misspelled keys, `--credential-key` mismatches, and an `--endpoint` that does not exactly match the reviewed source's `dataSource.url` are refused **before any HTTP request** (zero-request refusal); there is **no anonymous fallback**. *(Historical — the earlier anonymous-tool implementation that accepted no credentials is superseded; no real credentials or live owner/external-tenant verification are claimed.)*
- It runs **off-line**, never while a request is handled (NFR-SEC-06), and contacts only the configured `--endpoint`, which must **exactly match** the reviewed source's `dataSource.url` (a mismatch is refused before any HTTP request).
- The extract records its source tenant, source endpoint and retrieval date in its header, so every refresh is reviewable and traceable.

## Consumption

The tenant configures a cross-domain extract through the **explicit `label-sources.cross-domain-files` component** (a list of classpath resources), next to its vocabulary extracts in `label-sources.files`. Both groups are consumed by the existing `VocabularyLabels` with the unchanged resolution order: description graph → configured extracts (vocabulary files first, then cross-domain files, each in configured order — their namespaces are disjoint, ADR 0122 decision 1) → prefixed name → full IRI. No request-time fetching (NFR-SEC-06).

**Migration note:** a cross-domain extract currently configured as an ordinary `label-sources.files` entry is still consumed as a label source, but it does **not** receive AC-2.5 version/tag invalidation. To receive AC-2.5 versioning and entity-tag/VOID-weak-tag invalidation, **move** existing cross-domain entries from `label-sources.files` to the explicit **`label-sources.cross-domain-files`** component; vocabulary entries stay in `label-sources.files` (they remain label sources but never enter AC-2.5 versioning). A tenant that adds or moves to `cross-domain-files` sees a one-time configuration-version change on that rollout; vocabulary-only/no-cross-domain tenants keep their exact legacy digests, tags, cache keys and pages (AC-3.1).

**Refresh contract (product-owner amendment of 2026-12-26, approval B): a refresh lands at a NEW process-JVM start — a fresh OS process running the new configuration artefact (ADR 0013), explicitly NOT merely an application-context restart in the same JVM.** The CI job's reviewed merge changes the configuration artefact; the redeploy starts a fresh OS process (a new JVM), and that fresh process reads the refreshed bytes and builds one immutable `CrossDomainExtractSnapshot` per tenant, shared by the handlers (no static *snapshot* cache). Same-JVM live reload of extracts, an application-context restart within the same JVM, and shared or live-reloading caches, are **not** approved/supported and remain out of scope (a future concern if ever introduced).

**AC-2.5 status (2026-12-26): implemented on the repository side and TICKED on the final parent reactor build (offline BUILD SUCCESS).** *(The evidence detail and counts below are worker turn-3 HISTORICAL evidence — review turns 1–3; superseded by the turn-4 note and the final parent-evidence note at the end of this guide.)* Only the explicit cross-domain component joins the configuration version and the entity tags: each cross-domain extract enters in configured order with its path and the SHA-256 of its raw bytes, fingerprinted once per tenant per boot in an immutable `CrossDomainExtractSnapshot` shared by the document, collection and dataset-description (VOID) handlers (no static *snapshot* cache). A refresh at a new **process-JVM start** (a fresh OS process running a new configuration artefact — not a same-JVM live reload and not merely an application-context restart in the same JVM, both unsupported) therefore changes the configuration version, the document/collection entity tags and the VOID tag, so caches and revalidation follow. Note the bootId asymmetry for operators: document/collection entity tags (`EntityTags.weakTag`) include a random per-boot `bootId`, so they change across restarts even with unchanged extracts, while the `DatasetDescriptionHandler` VOID weak tag excludes the bootId but hashes the tenant ID, the configured data version, the configured release date, the serialized description model and — when nonempty — the cross-domain snapshot material, so it changes when **any** of those inputs changes and stays stable across restarts **only** when all are unchanged (`DataVersionIntegrationTest` proves the configured version/release date also move the tag). Vocabulary extracts never join the version, and tenants without cross-domain extracts keep their exact legacy versions, tags, cache keys and pages (AC-3.1); a tenant that adds the component sees a one-time version change on that rollout. The description cache key is unchanged under the restart-only contract (the in-memory cache is bound to one boot and never crosses a restart). Direct evidence (direct JUnit runner on a disposable snapshot of HEAD `251497f`, no Maven; earlier turn-2 notes are historical/superseded): `CrossDomainRestartTest` (bootstrap) runs the probe in **separate process JVMs** with the real Spring Binder → `ApplicationConfig` mapping and a real `InMemoryDescriptionCache` — a fixed-bootId control (only the extract bytes move: tags change, RDF payloads byte-identical, VOID HTML label refreshes Een→Twee, stale tag → 200 / current tag → 304), a random-bootId real restart (fresh cache, refreshed label, own-tag 304) and a legacy no-cross-domain control (document tags move across restarts via the bootId; VOID tags do not move *via the bootId*, though they still move if the tenant ID, data version, release date, description or snapshot changes); `LegacyByteCompatibilityTest` pins the pristine-HEAD known answers reproduced byte-for-byte at the same bootId; `CrossDomainHandlerTagTest` and `EntityTagsConfigurationVersionTest` pin real handler revalidation, same-path byte mutations and the legacy version; `ApplicationConfigLabelSourcesTest` binds through the real Spring Binder. Focused AC-2.5 tests 22/22 green; full rest-module suite 1103/1103 green; bootstrap suite 384 succeeded / 0 failed (8 skipped Ontop/Docker, 1 aborted opt-in `ExampleQueriesVerificationTest` — pre-existing/environmental). The external CI job and the first reviewed real extract remain separate blocked work; AC-2.1 is now settled/ticked.

**Turn-4 evidence note (HISTORICAL — worker direct / disposable-Surefire, attributed as such; the reviewer did not rerun tests; superseded by the final parent-evidence note at the end of this guide).** New `EndpointRouteRegistrarChainTest` (bootstrap) **5/5** proves the real registrar chain — Spring `Binder` → `ApplicationConfig` mapping → real `RequestMappingHandlerMapping` → real `EndpointRouteRegistrar` (`afterSingletonsInstantiated`) → the **registered** document and dataset-description (VOID) handlers (which the test never builds itself) with a real `InMemoryDescriptionCache`: cache size 0→1 across a request, the cross-domain HTML label rendered, and document/VOID tags that differ between a cross-domain tenant and a legacy no-cross-domain tenant. Focused **disposable Surefire** runs: bootstrap **15/15** and REST **20/20**, **BUILD SUCCESS**. Direct full-suite counts (worker direct runner): bootstrap **389 succeeded / 0 failed / 8 skipped / 1 pre-existing aborted** (opt-in `ExampleQueriesVerificationTest`) and REST **1103/1103**. Process cleanup now uses try/finally (never leaks a child JVM) and the binder-mapping test was renamed. These are worker direct/disposable-Surefire results, kept distinct from the integrated parent build that was then required; AC-2.5 was then **unticked** pending that build and review, and is now **TICKED** on the final parent reactor build (see the final parent-evidence note at the end of this guide).

**Final parent-evidence note (AC-2.5 TICKED; AC-2.1 TICKED/settled).** Combined parent verification is complete: full offline reactor **BUILD SUCCESS** — **2,063 tests, 0 failures, 0 errors, 16 skipped** across 211 current reports (REST 1,123; bootstrap 426 with 9 skipped; tools 46; application 29); focused reactor **328/328**, including AC-2.5 REST **20/20** (CrossDomainHandlerTag 3, LegacyByteCompatibility 2, EntityTagsConfigurationVersion 7, VocabularyLabels 8), AC-2.5 bootstrap **15/15** (mapping 7, restart 3, registrar chain 5), and tools **46/46**; `fmt:check` and `git diff --check` green. ac25-cache-reviewer turn 5 and label-credentials-reviewer turn 6 both report **NO BLOCKERS/HIGH/MEDIUM/LOW**. The turn-3/turn-4 worker addenda above are **historical/superseded** by this final parent evidence. The external CI job, the first reviewed real extract and live-owner evidence remain **separate blocked work**; phases 2/3 remain gated. AC-2.1/Open Choices 9 is **settled** (credential-bearing execution) and ticked for the repository-side tool; no real credentials or live owner/external-tenant verification are claimed.
