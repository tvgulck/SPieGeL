# Cross-domain label extracts: the refresh CI job (feature 094 phase 1)

Feature 094 phase 1 ([ADR 0122](../adr/0122-cross-domain-resource-labels-design.md), [spec 094](../specs/094-cross-domain-resource-labels/spec.md)) delivers cross-domain labels as **configured extracts**: Turtle files in the shared configuration, produced ahead of time by the extraction tool in the `spiegel-tools` module and consumed at runtime as ordinary `label-sources.files` entries — no request-time fetching, and no runtime change **for extract consumption** (the separate AC-2.5 cache/ETag follow-through is runtime work and remains an unimplemented repository-side landing gate — see Consumption below).

The **scheduled CI job that refreshes the extracts lives in the configuration repository, outside this repository**, and needs an owner (ADR 0026 consequences). This guide is the contract that job implements.

## What the job does

1. Checks out this repository (for the tool) and the configuration repository (for the extracts).
2. Runs the extraction tool against the source tenant's **public** SPARQL endpoint with a configured, bounded query.
3. On success, opens a **reviewed merge request** in the configuration repository with the refreshed extract; on failure, reports the failure and leaves the previous extract untouched (the tool exits `2` and writes nothing).

Recommended cadence: **nightly** (spec 094, Open Choices 3 — matching the source domains' release-day change pattern). Recommended placement: extracts under a distinct classpath directory **`labels/`** next to `vocabularies/`, so reviewers can tell them apart; both are consumed identically (Open Choices 4).

## Running the tool

Prerequisites: a checkout of this repository, Java 21, Maven.

```bash
# 1. Build the tool and assemble its runtime classpath (run from the SPieGeL checkout).
mvn -pl spiegel-tools -am package \
    org.apache.maven.plugins:maven-dependency-plugin:3.10.0:copy-dependencies \
    -DoutputDirectory=target/lib

# 2. Run one extraction. The query file is reviewed configuration (see below).
java -cp "spiegel-tools/target/classes:spiegel-tools/target/lib/*" \
    be.vlaanderen.omgeving.spiegel.tools.labels.LabelExtractTool \
    --endpoint https://data.source-domain.example/sparql \
    --query-file labels/source-domain.rq \
    --out labels/source-domain.ttl \
    --source-tenant source-domain \
    --max-resources 10000 \
    --languages en,nl
```

Exit codes: `0` success (a one-line report on stdout), `1` usage error, `2` extraction failure (the report on stderr names the failure; **the previous extract at `--out` stays untouched**, because the tool writes atomically). The job must treat `2` as "keep the previous extract and alert", not as a reason to delete or truncate it.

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

*(Status note, 2026-12-25 documentation audit: the bullets below describe the implemented tool. Anonymous execution is the implemented deviation/evidence, **not an approved settled security contract** — AC-2.1 is unticked and the credential question is an explicit open product choice, spec 094 Open Choices 9.)*

- The tool is **anonymous** — the *implemented* behaviour/evidence, not an approved settled contract: phase 1 extracts **public** labels only (NFR-SEC-02, NFR-SEC-07) and it accepts no credentials. **AC-2.1 is still UNTICKED**: the written criterion requires execution with the source's **public credentials only**, which contradicts this anonymous implementation. Open product choice (spec 094, Open Choices 9): either approve an anonymous-contract amendment (ADR/criterion) or require credential-bearing execution with implementation/evidence. Authenticated extraction remains a decision of its own; no approval is invented here.
- It runs **off-line**, never while a request is handled (NFR-SEC-06), and contacts only the configured `--endpoint`.
- The extract records its source tenant, source endpoint and retrieval date in its header, so every refresh is reviewable and traceable.

## Consumption

No runtime change is needed **for extract consumption**: the refreshed file is an ordinary `label-sources.files` classpath entry. The tenant configures it next to its vocabulary extracts, and the existing resolution order applies unchanged: description graph → configured extracts (file order) → prefixed name → full IRI. **AC-2.5 is still unticked:** a refresh changes the configuration artefact, but the configuration version — and with it the description caches and entity tags — does **not** yet follow, because the current `EntityTags.configurationVersion` hashes only the tenant id and endpoints, not `labelSources`. That repository-side configuration-version/cache/ETag follow-through (with evidence) remains an unimplemented landing gate (AC-2.5, ADR 0020; spec 094 File Ownership and Implementation Order), alongside the external CI job and first reviewed real extract.
