# Feature 094: Labels of resources of other domains (FR-HTML-10/11, open question 42; ADR 0122)

**Status:** Draft (per repository convention; phase 1 accepted for implementation on 2026-12-25 — ADR 0122 Accepted; phases 2/3 remain gated). Repository-side phase-1 artifacts are implemented (the `spiegel-tools` extraction tool, the consumption proof in `VocabularyLabelsIntegrationTest`, the CI-job operator guide); full phase-1 landing awaits (a) the CI job and the first reviewed extract, which live in the configuration repository outside this repository and need an owner there, and (b) the repository-side configuration-version/cache/ETag follow-through of an extract refresh with evidence (AC-2.5, still open — the current `EntityTags.configurationVersion` hashes only the tenant id and endpoints, not `labelSources`). AC-2.1 is unticked: the written criterion (source public credentials) contradicts the implemented anonymous tool — an open product choice (Open Choices 9). See the implementation note at the end.
**Created:** 2026-12-23
**Branch:** `feature/094-cross-domain-labels-design` (feature 094)

---

## Problem Statement

FR-HTML-10 shows every IRI on a page as a link, labelled where a label exists. Data often links to resources of another tenant — a concept from a code list of `algemeen` on an IMJV page — and such a link is shown by its label only when the domain's own store holds one; otherwise the reader sees the full IRI. [Open question 42](../../analysis/06-open-questions.md#architecture-and-operations) asks where those labels come from. [ADR 0021](../../adr/0021-labels-of-external-vocabularies.md) deliberately excludes this case from its vocabulary extracts, and [ADR 0026](../../adr/0026-system-boundary.md), decision 3, rules out an index built and held by SPieGeL itself, narrowing the options to: configured extracts, copies in each store, a shared label store, reading another tenant's public data source, or the IRI as it is.

The predecessor's logs show the operational risk of the lookup route: most of its work for `algemeen` came from inside — other domains resolving labels of shared resources ([Performance and availability](../../analysis/03-requirements/performance.md#the-predecessor-today), open question 36).

**At the design commit (phase 0) this spec designed only; it implemented nothing.** It compared the four options on freshness, time-outs, errors/fallback, security/access levels, cache keys and operations, and worked out a phased recommendation with acceptance criteria, a test strategy and file ownership. [ADR 0122](../../adr/0122-cross-domain-resource-labels-design.md) records the decision (Status: Accepted, 2026-12-25; repository-side phase-1 artifacts implemented; full phase-1 landing awaits the owner-external CI job and first reviewed extract, the repository-side AC-2.5 cache/ETag follow-through, and the open AC-2.1 credential choice; phases 2/3 gated).

## Should This Be Built Now? (assessment against open question 42)

**Recommendation: record the design now (this spec and ADR 0122); build phase 1 (configured extracts) on the first tenant demand for shared code-list labels; gate phase 2 (bounded public lookups) on a demonstrated need that extracts cannot meet plus a load measurement; gate phase 3 (shared label store) on structural lookup load.**

- **Open question 42 is the gate, and this design answers it.** Once ADR 0122 is accepted, the question is answered; each phase remains opt-in per tenant, so building later is a configuration decision, not a redesign.
- **The need is real and named, but its size per domain is unmeasured.** The `algemeen` code lists are the dominant known case (mostly static, changed at releases); no tenant has yet asked for cross-domain labels in SPieGeL.
- **The phases differ in cost and risk.** Phase 1 changes no runtime code **for extract consumption** — a cross-domain extract is an ordinary `label-sources.files` entry consumed by the existing `VocabularyLabels` — and puts no load on any store at request time (the separate AC-2.5 cache/ETag follow-through is runtime work and remains an open landing gate, see File Ownership). Phase 2 adds a runtime dependency between tenants and reintroduces request-time load on the source, bounded by batching and caching; it should be built only when extracts demonstrably fall short. Phase 3 is a loading-chain project with an owner of its own (ADR 0026 consequences).
- **Triggers to build:** phase 1 — a tenant configuration request naming shared resources whose labels it wants (for example a code list of `algemeen`); phase 2 — a demonstrated need extracts cannot meet (fast-changing source, or links too numerous to curate) plus measurements showing the batched, cached lookup stays within the source's bounds; phase 3 — phase-2 measurements showing structural load on operational stores.

## Goals

- **One resolution order** (ADR 0122, decision 1): description graph → configured extracts (`label-sources.files`: vocabulary extracts of ADR 0054 plus phase-1 cross-domain extracts, disjoint namespaces, consulted in file order) → lookup sources in configured order (phase 2) → prefixed name → full IRI. Cross-domain labels are **presentation only**: never in RDF responses, never in the description graph (ADR 0021, decision 8).
- **Phase 1 — configured extracts of cross-domain resource labels**: Turtle files in the configuration, produced ahead of time by a tool in `spiegel-tools` that queries the source tenant's **public** endpoint, refreshed by a scheduled CI job in the configuration repository through reviewed merge requests (ADR 0021, decision 5). **No runtime change for extract consumption**: extracts are ordinary `label-sources.files` entries; the separate AC-2.5 cache/ETag follow-through is runtime work and remains an open landing gate.
- **Phase 2 — a bounded public lookup source** (gated): one batched, bounded, policy-checked query per source per page render, in the web adapter, at the **public level only**, through the source's `DataSourceBinding`, with IRIs bound as terms (NFR-SEC-04) and a namespace filter bounding which IRIs are sent.
- **Lookup caching** (decisions 5 and 8): key (source, IRI), valid per the source tenant's data version (or a configured TTL for sources outside the deployment), negative results cached, stale-if-error serving with backoff, failure metered per tenant and source, never failing the page.
- **Security by construction** (decision 8): public-only lookups and public-only extracts preserve NFR-SEC-02 and NFR-SEC-07; the caller's level is not in the lookup cache key while lookups are public-only.
- **Entity tags**: for extracts, the intended follow-through — a refresh changes the configuration version so description caches and entity tags follow (ADR 0020) — is **not yet in place** (the current `EntityTags.configurationVersion` hashes only the tenant id and endpoints, not `labelSources`) and remains an open landing gate (AC-2.5); unchanged for lookups per the ADR 0057 precedent — an explicit product choice (Open Choices).
- **Byte-compatibility**: a tenant that configures no cross-domain source sees identical pages, cache keys and entity tags.

## Non-Goals

*(Framing note: the phase-0 commit-scoped non-goals in this section — the first and the last bullet — are historical state at the original design commit, superseded by the current status, the repository-side phase-1 implementation note below, and the separate documentation commits that landed the status, traceability and open-questions updates; the standing non-goals between them are unchanged.)*

- *(Historical — phase-0 design commit, state at writing time; superseded by the current status and the repository-side phase-1 implementation note below.)* **No implementation in this feature.** The original design commit added only this spec and ADR 0122; the File Ownership section described the *later* implementation phases.
- **No index built or held by SPieGeL** (ADR 0026, decision 3; ADR 0122, decision 7): no crawling, no preloading of whole code lists into the runtime cache. Systematic collection belongs to extracts (configuration) or a loading-chain-fed store.
- **No fetching from the web while a request is handled** (NFR-SEC-06), now or in any phase.
- **No non-public lookups**: looking up labels above the public level needs a decision of its own (ADR 0122, decision 8) and is out of scope for every phase designed here.
- **No federation on the server** (ADR 0025): no `SERVICE`, no joining of data across domains in one query; a lookup source is a separate, configured, presentation-only query.
- **No change to the vocabulary-extract mechanism** of ADR 0054 beyond appending new components to the nested `LabelSources` record (insertion-position rule).
- *(Historical — phase-0 design commit, state at writing time; superseded by the separate repository-side documentation commits that landed the status, traceability and open-questions updates.)* **No changes in this commit** to `mkdocs.yml`, `docs/adr/README.md`, existing ADRs and specs, `docs/analysis/03-requirements/traceability.md`, `docs/analysis/06-open-questions.md`, POMs, `application.yml` or templates (repository convention: navigation and analysis updates land with the implementing feature).

## Users and Context

- **Readers** of domain pages who currently see full IRIs for linked resources of other domains (code-list concepts, shared classifications); they get readable link texts once the tenant configures a cross-domain source.
- **Data owners** of source domains (for example `algemeen`, publishing code lists): their public labels are consumed through reviewed extracts or bounded lookups; the namespace filter and the public-only rule bound what leaves their store.
- **Tenants** (data owners of linking domains): configure extracts (phase 1) or lookup sources (phase 2) per tenant; nothing changes without configuration.
- **The Linked Data team**: reviews extract refreshes as configuration changes; owns the shared defaults (ADR 0013).
- **Operators**: per-source metrics and bounded pools (NFR-OPS-02, ADR 0099); a slow or down source degrades link texts, never pages.

## User Stories

### Story 1 (phase 1): A reader sees the label of a shared code-list concept from an extract

**As a** reader of an IMJV document page
**I want** a linked concept of `algemeen`'s code list shown by its label
**So that** I read the concept's name instead of its full IRI

**Acceptance criteria:**

- [x] **AC-1.1** Given a tenant with `label-sources.files` holding a cross-domain extract that labels `https://data.omgeving.vlaanderen.be/id/concept/…` and a description graph without a label for that IRI, when a client requests `GET /doc/…` with `Accept: text/html`, then the link text is the extract's label chosen by the tenant's language priority (FR-HTML-12), and the link still points to the concept's IRI
- [x] **AC-1.2** When the description graph holds a label for the same IRI, the graph's label wins over the extract (FR-HTML-11 order, unchanged)
- [x] **AC-1.3** An IRI with no label in the graph, the extracts or any cross-domain source shows the prefixed name when the prefix map knows the namespace, else the full IRI — the link text is never empty (FR-HTML-10)
- [x] **AC-1.4** RDF responses (`text/turtle`, JSON-LD, …) are byte-identical with and without the extract: cross-domain labels never enter them (ADR 0021, decision 8)

### Story 2 (phase 1): The extraction tool produces a reviewed extract ahead of time

**As a** maintainer of the shared configuration
**I want** a tool that refreshes cross-domain extracts from the source tenant's public endpoint on a schedule
**So that** labels stay current without any request-time fetching and every change is reviewed

**Acceptance criteria:**

- [ ] **AC-2.1** The tool runs a configured, bounded label query against the source tenant's endpoint with the source's **public** credentials only; it never runs while a request is handled (NFR-SEC-06) *(unticked 2026-12-25 documentation audit: the written criterion requires the source's public credentials, but the implemented tool is anonymous and accepts no credentials — contradiction recorded in the implementation note and Open Choices 9, not silently resolved)*
- [x] **AC-2.2** The extract is sorted Turtle holding per resource IRI only its labels (`rdfs:label`, `skos:prefLabel`, `dct:title`) in the interface languages and untagged literals, and records its source tenant, source endpoint and retrieval date (ADR 0021, decision 4)
- [x] **AC-2.3** An extract holds at most the configured maximum number of resources; a source that exceeds it fails the refresh with a clear message instead of producing an unbounded extract (size bound; Open Choices 2)
- [x] **AC-2.4** When the source is down or the query fails, the previous extract stays and the refresh report names the failure (ADR 0021, decision 5 consequences)
- [ ] **AC-2.5** A refresh changes the configuration version, so description caches and entity tags follow (ADR 0020; ADR 0021 consequences)

### Story 3 (phase 1): A tenant without cross-domain extracts is byte-identical

**As a** maintainer of existing tenants
**I want** nothing to change when no cross-domain extract is configured
**So that** all current behaviour and tests are untouched

**Acceptance criteria:**

- [x] **AC-3.1** Given a tenant whose `label-sources.files` holds only vocabulary extracts (or none), every page, cache key and entity tag is exactly as before feature 094
- [x] **AC-3.2** All existing `VocabularyLabelsIntegrationTest` and HTML rendering assertions stay green unchanged

### Story 4 (phase 2): A lookup source resolves labels in one batched query per render

**As a** tenant with links to a fast-changing source domain
**I want** the labels of those linked resources looked up in the source's store
**So that** readers see current labels that no extract refresh cadence can guarantee

**Acceptance criteria:**

- [ ] **AC-4.1** Given a tenant with a configured lookup source (data source, namespace filter) and a page whose description holds unlabelled IRIs matching that filter, when the HTML page renders, then exactly **one** bounded query per source runs per render — never one per IRI — with the candidate IRIs bound as terms in a `VALUES` clause (NFR-SEC-04)
- [ ] **AC-4.2** The query runs through the source's `DataSourceBinding` at the **public level** with the source's public credentials, is policy-checked like any query (ADR 0011), and stays within the source's timeout (10 s default) and result bound
- [ ] **AC-4.3** IRIs matching no configured namespace filter are never sent to any source; the lookup runs in the web adapter after the description is loaded and before rendering — the core and the description queries are unchanged, and rendering itself still queries nothing
- [ ] **AC-4.4** The looked-up label is chosen by the tenant's language priority and consulted after the configured extracts and before the prefixed-name fallback (ADR 0122, decision 1)

### Story 5 (phase 2): Lookup results are cached per source data version, negatives included

**As an** operator protecting the source tenant's store
**I want** repeated pages to run no repeated lookups
**So that** the predecessor's `algemeen` load pattern does not return

**Acceptance criteria:**

- [ ] **AC-5.1** The lookup cache key is (source name, IRI); an entry is valid for the source tenant's current data version when the source is a tenant of the same deployment, else for the configured TTL (NFR-OPS-03 fallback)
- [ ] **AC-5.2** A negative result (the source has no label for the IRI) is cached under the same validity, so unlabelled IRIs do not hammer the source
- [ ] **AC-5.3** When the source tenant's data version changes, the next render refreshes the affected entries (background refresh with refresh-ahead, ADR 0087/0105 family); a repeated request within one data version runs no lookup query
- [ ] **AC-5.4** The cache holds only request-driven individual results; no mechanism preloads or crawls a source's labels into it (ADR 0122, decision 7)

### Story 6 (phase 2): A failing lookup degrades to the fallback, never fails the page

**As a** reader
**I want** the page to stay usable when the source domain is slow or down
**So that** a cross-domain dependency never breaks my page

**Acceptance criteria:**

- [ ] **AC-6.1** On timeout or error, the stale entry is served within the stale-if-error bound; beyond it, the link falls back to the prefixed name or the full IRI (FR-HTML-10); the page never fails because of a lookup (contrast request-flow step 12 for description queries)
- [ ] **AC-6.2** The failure is metered per tenant and source and backed off (the `CacheRefreshProperties` family semantics); a failed lookup is retried only after the backoff
- [ ] **AC-6.3** RDF responses and the entity tag are unaffected by lookup failures (presentation only)

### Story 7 (phase 2): Public-only lookups disclose nothing

**As a** security officer
**I want** cross-domain lookups to run at the public level only, whatever the caller's level
**So that** no existence of non-public resources leaks and least privilege holds (NFR-SEC-02, NFR-SEC-07)

**Acceptance criteria:**

- [ ] **AC-7.1** A lookup runs with the source's public credentials for every caller, including authenticated ones; a resource that exists only above the public level yields no label, indistinguishable from a non-existent one
- [ ] **AC-7.2** The caller's access level is not part of the lookup cache key while lookups are public-only (the cached label does not depend on the caller; NFR-SEC-03); a public caller and an authenticated caller share one entry
- [ ] **AC-7.3** Only configured data sources are contacted (NFR-SEC-06); the lookup query is configured or shipped, never caller-supplied, and contains no `SERVICE` clause (ADR 0011, ADR 0025)

### Story 8 (phase 2): Misconfiguration is refused at start-up

**As a** maintainer
**I want** invalid lookup-source configuration refused at start-up with all violations named
**So that** a broken label source never reaches production

**Acceptance criteria:**

- [ ] **AC-8.1** A lookup source naming a data source that is not configured under `spiegel.data-sources`, an empty or malformed namespace filter, or a configured query that is not a `SELECT` are configuration violations, all named, one stops start-up
- [ ] **AC-8.2** A tenant without lookup sources boots and behaves exactly as before (AC-3 pattern)

### Story 9 (phase 3, gated): A shared label store is read as an ordinary data source

**As a** platform owner facing structural lookup load on operational stores
**I want** SPieGeL to read labels from a loading-chain-fed shared label store
**So that** the lookup load moves off the operational stores without SPieGeL holding cross-domain data itself (ADR 0026, decision 3)

**Acceptance criteria:**

- [ ] **AC-9.1** The shared label store is configured as an ordinary entry under `spiegel.data-sources` and consumed through the same lookup mechanism as phase 2; SPieGeL builds and holds nothing of its own
- [ ] **AC-9.2** The store holds public labels only, fed by the loading chain from an explicit allowlist of public graphs

## Technical Design

- **Phase 1 — no runtime change for extract consumption** (the separate AC-2.5 cache/ETag follow-through is runtime work and remains an open landing gate, see File Ownership). A cross-domain extract is an ordinary `label-sources.files` classpath entry: `VocabularyLabels.parse` already indexes every subject IRI with a label property, and `HtmlView.labelOf` already consults it after the description graph and before the prefixed-name fallback. The new work is (a) the **extraction tool**, the first tool of the new Maven module `spiegel-tools` (ADR 0026, decision 2 — the module arrives with its first tool; if the vocabulary extractor of ADR 0021, decision 5 lands first, the two share the module and their query/reading code), which runs a configured bounded `SELECT` against the source's public endpoint and writes sorted Turtle per AC-2.2/2.3; and (b) the **scheduled CI job in the configuration repository** (outside this repository), which runs the tool and opens the reviewed merge request. Convention recommendation: cross-domain extracts live under a distinct classpath directory (for example `labels/`) next to `vocabularies/`, so reviewers can tell them apart; both are consumed identically.
- **Phase 2 — configuration** (`spiegel-bootstrap …/config/TenantProperties.java`, `ApplicationConfig.java`, `ConfigurationValidator.java`; web adapter `…/adapter/in/rest/configuration/TenantConfiguration.java`): the nested `LabelSourcesProperties` / `TenantConfiguration.LabelSources` records gain an **appended** component `lookups` — a list of `LookupSourceProperties(name, dataSource, namespaces, query, ttlSeconds)` — per the insertion-position rule of ADR 0054, decision 5; `files` keeps its meaning and position. `ApplicationConfig.labelSourcesOf` maps the new component; the validator enforces AC-8.1–8.2. `ttlSeconds` is the fixed-lifetime fallback for sources that are not tenants of the same deployment (NFR-OPS-03); `query` defaults to the shipped bounded label query.
- **Phase 2 — lookup component** (new, `…/adapter/in/rest/endpoint/CrossDomainLabels.java` next to `VocabularyLabels.java`): given the description model, it collects unlabelled candidate IRIs, matches them against each source's namespace filter, and runs one batched query per source per render through the source's `DataSourceBinding` at the public level (the ADR 0057 pattern: bounded, policy-checked, public level, HTML only). Its cache is keyed (source name, IRI), holds all languages (priority applied at render time, as `VocabularyLabels.label` does), is valid per the source tenant's data version as known to the deployment (the same version holder the description cache uses, ADR 0020) or per `ttlSeconds`, caches negative results, and follows the web-adapter refresh family (refresh-ahead, stale-if-error, backoff, failure metering per tenant and source — ADR 0087/0105). It never preloads or crawls (AC-5.4).
- **Phase 2 — rendering**: `DocumentEndpointHandler`, `DatasetDescriptionHandler`, `SparqlEndpointHandler` and `CollectionEndpointHandler` (the four that already load `VocabularyLabels`, spec 027) also load the tenant's lookup sources and pass them to `HtmlView`; `HtmlView` gains an overload of `labelOf(…)`/of(…) taking the cross-domain labels, consulted **after** `VocabularyLabels` and **before** the prefixed-name fallback. Existing overloads delegate with empty sources and keep their behaviour.
- **Phase 3 — shared label store**: no new SPieGeL mechanism; the store is an ordinary `spiegel.data-sources` entry consumed by the phase-2 component. The store itself and its loading-chain feed are outside this repository and have an owner of their own (ADR 0026 consequences).
- **Unchanged by design:** the core (`spiegel-application`), `VocabularyLabels`'s existing behaviour, the query policy, all templates, all POMs in this design commit. **No new Maven dependencies** in the runtime; the phase-1 tool reuses the SPARQL client code the adapters already use. *(Design-time note, superseded for one item: this line originally also listed the description cache-key and entity-tag code as unchanged, but the AC-2.5 follow-through requires touching `EntityTags`/cache-key code — now an open phase-1 landing gate, see File Ownership.)*

## File Ownership

Files **owned** by the later implementation phases (changed during their implementation):

| File | Phase | Change |
|---|---|---|
| `spiegel-tools/pom.xml` and module sources (new module; first tool) | 1 | the cross-domain label extraction tool (AC-2.1–2.4); shares code with the adapters per ADR 0026, decision 2 |
| configuration repository: extract files under `labels/` and the CI job | 1 | reviewed extract refreshes (outside this repository) |
| `…/adapter/in/rest/endpoint/EntityTags.java` and the description cache-key code | 1 | AC-2.5 follow-through (open landing gate): include `labelSources` in the configuration version so an extract refresh changes description caches and entity tags; with tests. Required runtime follow-through — not yet implemented, no evidence claimed |
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/config/TenantProperties.java` | 2 | append `lookups` to `LabelSourcesProperties` + javadoc |
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/ApplicationConfig.java` | 2 | map `lookups` in `labelSourcesOf` |
| `spiegel-bootstrap/src/main/java/be/vlaanderen/omgeving/spiegel/config/ConfigurationValidator.java` | 2 | lookup-source validation (AC-8.1–8.2) |
| `…/adapter/in/rest/configuration/TenantConfiguration.java` | 2 | append `lookups` to `LabelSources` + accessor |
| `…/adapter/in/rest/endpoint/CrossDomainLabels.java` (new) | 2 | the batched public lookup, its cache and refresh policy (AC-4, AC-5, AC-6, AC-7) |
| `…/adapter/in/rest/endpoint/HtmlView.java` | 2 | overloads consulting cross-domain labels after `VocabularyLabels` |
| `…/endpoint/DocumentEndpointHandler.java`, `DatasetDescriptionHandler.java`, `SparqlEndpointHandler.java`, `CollectionEndpointHandler.java` | 2 | load lookup sources, pass to `HtmlView` |
| `spiegel-bootstrap/src/main/resources/application.yml` | 2 | documented example of a lookup source (commented, like `label-sources`) |
| new tests (below) | 1–2 | per Test Strategy |

Files **explicitly not touched** by the implementation phases: `mkdocs.yml`, `docs/adr/README.md` (navigation entries are a separate docs commit per repository convention), all existing ADRs and specs except the status fields of ADR 0122 and this spec when a phase lands, `docs/analysis/03-requirements/traceability.md` and `docs/analysis/06-open-questions.md` (updated only when a phase lands and question 42 is answered), all POMs except the new `spiegel-tools` module POM of phase 1, `VocabularyLabels.java`'s parsing and caching behaviour, the core module, all templates. *(The description cache-key and entity-tag code is removed from this exclusion: the AC-2.5 follow-through will touch `EntityTags`/cache-key code — now owned by phase 1, see the table above.)*

## Test Strategy

- **Phase 1 — `CrossDomainLabelExtractorTest`** (new, `spiegel-tools`): a fake public endpoint serves labels; the tool writes sorted Turtle per AC-2.2, bounds the extract per AC-2.3, keeps the previous extract and reports the failure per AC-2.4, and never uses non-public credentials. *(AC-2.1 is unticked: the written criterion requires the source's public credentials, but the tool accepts no credentials — see the implementation-note contradiction and Open Choices 9; the earlier "verified by construction: only the public credential key is read" claim is withdrawn.)*
- **Phase 1 — `VocabularyLabelsIntegrationTest` extended** (web adapter): a cross-domain extract file in `src/test/resources/labels/` resolves an object IRI's label by language priority (AC-1.1), the graph label wins (AC-1.2), the prefixed-name/IRI fallback is unchanged (AC-1.3), and RDF responses are byte-identical (AC-1.4); existing assertions unchanged (AC-3.1–3.2).
- **Phase 2 — `CrossDomainLabelsIntegrationTest`** (new, web adapter, MockMvc, modelled on `ThesaurusHierarchyIntegrationTest` and `VocabularyLabelsIntegrationTest`): one batched query per source per render with bound terms (AC-4.1), public-level credentials and policy check (AC-4.2, AC-7.1, AC-7.3), namespace filter (AC-4.3), resolution order after extracts (AC-4.4), cache validity per source data version and TTL fallback (AC-5.1), negative caching (AC-5.2), refresh on data-version change (AC-5.3), no preloading (AC-5.4), stale-if-error then fallback with the page still `200` (AC-6.1–6.3), caller-level-independent cache key (AC-7.2), byte-compatibility without lookup sources (AC-8.2).
- **Phase 2 — `ConfigurationValidatorTest`**: every AC-8.1 violation named; valid lookup configurations pass.
- **Phase 2 — load test** (gate evidence for building phase 2 at all): a page with N unlabelled cross-domain IRIs causes one query per source per render and zero on cache hit; measured load on a fake source stays within its bounds at twice the expected peak (NFR-PERF-04 headroom).
- **Existing suites stay green unchanged**: every HTML rendering, vocabulary-label, cache and entity-tag assertion — the byte-compatibility evidence.
- **Red-first**: wire the story integration tests before the components exist and demonstrate the current full-IRI behaviour.

## Risks

- **Load on the source tenant's store** (the predecessor's `algemeen` lesson): mitigated by batching (one query per source per render), caching per source data version, negative caching, the namespace filter and the source's bounded pool; phase 2 is gated on a load measurement, and phase 3 exists for the structural case.
- **Stale labels under an unchanged entity tag** (phase 2): accepted deliberately per the ADR 0057 precedent; mitigated by the lookup cache's own validity and refresh-ahead; revisit if clients prove confused (Open Choices 5).
- **Extract size and refresh lag** (phase 1): large code lists grow the configuration artefact and the in-memory index; mitigated by the size bound (AC-2.3) and the curated scope; fast-changing sources are exactly what phase 2 is for.
- **Configuration as a data copy**: extracts duplicate public labels into configuration; accepted — they are reviewed, versioned and public by construction, and the domain's own graph label always wins.
- **Cross-tenant dependency confusion**: operators must see which source a degraded link text came from; mitigated by per-source failure metering and logging (AC-6.2).

## Implementation Order

1. **Phase 0 (design commit — historical):** ADR 0122 (then Proposed) and this spec (then Draft) only; no code was added in that commit. Completed — ADR 0122 is now Accepted and the repository-side phase-1 artifacts are implemented (see the status line and the implementation note).
2. **Phase 1 — extracts:** the `spiegel-tools` module with the extraction tool, the CI job in the configuration repository, the first reviewed cross-domain extract, the extended `VocabularyLabelsIntegrationTest`, and the AC-2.5 cache/ETag follow-through (`EntityTags`/cache-key code + tests — open landing gate, not yet implemented). Built on the first tenant demand. No runtime change for extract consumption; the AC-2.5 follow-through is separate runtime work.
3. **Phase 2 — lookup source:** configuration and validation, the `CrossDomainLabels` component with its cache and refresh policy, the `HtmlView` and handler wiring, tests of stories 4–8, and the load measurement. Built only on demonstrated need plus load evidence.
4. **Phase 3 — shared label store:** a loading-chain project with its own owner; SPieGeL gains only a data-source entry. Built only if phase-2 measurements show structural load.
5. **Landing:** when a phase ships, update the status fields of ADR 0122 and this spec, the traceability entry for FR-HTML-10/11 and open question 42, and the docs navigation — each as its own commit per repository convention.

## Open Choices

Product decisions to settle **before** each phase's implementation (ADR 0122, Consequences); each lists the recommendation:

1. **Phase-1 scope:** curated, widely linked and slow-changing sets such as the `algemeen` code lists (**recommended**) versus extracts for arbitrary cross-domain links (rejected for phase 1; that is what phases 2/3 are for).
2. **Extract size bound:** a documented default maximum of resources per extract, for example 10,000 (**recommended**) versus unbounded extracts (rejected: ADR 0021's QUDT concern applies to code lists too) — the exact number is ours to pick with the first real code list.
3. **Refresh cadence:** a nightly scheduled CI job (**recommended**, matching `algemeen`'s release-day change pattern) versus on-release triggers from the loading chain versus manual refreshes.
4. **Extract placement:** a distinct classpath directory such as `labels/` next to `vocabularies/` (**recommended**, for review clarity) versus mixed into the existing `vocabularies/` directory (consumed identically; only reviewer ergonomics differ).
5. **Entity tag for lookup-sourced labels:** unchanged, enrichment follows its own cache validity per the ADR 0057 precedent (**recommended**) versus including the label sources' data versions in every HTML entity tag (couples tenants' release cadences; ADR 0122, decision 9).
6. **Lookup cache key:** (source name, IRI) + source data version or TTL, caller level excluded while public-only (**recommended**, ADR 0122, decision 8) versus always including the caller's level (fragments the cache without changing what is served).
7. **Lookup query:** the shipped default bounded `SELECT` with a `VALUES` clause, overridable per source (**recommended**) versus a fully tenant-written query per source (allowed as the override, not as the only option).
8. **Build gates:** phase 1 on first tenant demand, phase 2 on demonstrated need plus load measurement, phase 3 on structural load (**recommended**) versus building all phases now regardless of evidence.
9. **Extraction credentials (AC-2.1 contradiction):** the written AC-2.1 requires execution with the source's **public credentials only**, but the implemented tool is **anonymous and accepts no credentials**. Either (a) approve an ADR/criterion amendment for anonymous public-endpoint execution with no credentials (the implemented behaviour), or (b) require credential-bearing execution and provide the implementation and evidence. This is an explicit open product choice; AC-2.1 stays unticked until it is settled — no approval is invented here.

## Implementation Note (phase 1)

The repository-side phase-1 artifacts are implemented in three commits on branch `001-dereference-resource-as-rdf`: the `spiegel-tools` module with the extraction tool (`17631fa`), the consumption proof in `VocabularyLabelsIntegrationTest` (`f53273d`), and this note with the CI-job operator guide (`docs/how-to/label-extract-ci-job.md`). **No runtime production code changed for extract consumption** in these commits — a cross-domain extract is an ordinary `label-sources.files` entry, as designed; the separate AC-2.5 cache/ETag follow-through (runtime) remains an open landing gate (below).

**Evidence per acceptance criterion:**

- **AC-1.1, AC-1.2, AC-1.4** — `VocabularyLabelsIntegrationTest` gained a cross-domain extract in the tool's exact output format (`src/test/resources/labels/algemeen-code-list.ttl`, header included) as a second `label-sources.files` entry, plus three tests: the extract's label shows as link text by language priority with the link target unchanged; a graph label wins over the extract; extract-only labels never enter RDF responses. **AC-1.3** is pinned by the pre-existing tests (`knownPrefixWithoutLabelShowsThePrefixedName`, `unknownIriShowsTheFullIri`), unchanged and green.
- **AC-2.1 — contradiction recorded (criterion unticked):** the written criterion requires execution with the source's **public credentials only**, but the implemented tool runs one configured `SELECT` against the source's public endpoint, off-line, and is **anonymous on purpose (no credentials accepted**; public labels only, NFR-SEC-02/07). These do not match; the discrepancy is an explicit open product choice (Open Choices 9), not silently resolved.
- **AC-2.2** — the extract is sorted Turtle (subject, predicate, language, text), holds only the three label predicates in the interface languages or untagged, and its header records source tenant, source endpoint and retrieval date; `LabelExtractorTest` pins the byte-exact output and round-trips it through Jena's Turtle reader.
- **AC-2.3** — the distinct-resource bound (default 10 000) fails the refresh with a clear message; tested with a previous extract in place, which stays byte-identical.
- **AC-2.4** — an unreachable source fails with a report naming the failure; the previous extract stays untouched (atomic write); tested, and the CLI exit codes (0/1/2) are verified both in-JVM and as a real process.
- **AC-3.1, AC-3.2** — the full existing suite stays green unchanged (1.591 tests over 18 modules from the root, 0 failures); the five original `VocabularyLabelsIntegrationTest` tests are untouched.
- **AC-2.5 stays unticked**: the current `EntityTags.configurationVersion` hashes only the tenant id and endpoints, not `labelSources`, so an extract refresh does **not** yet change the configuration version, description caches or entity tags. The repository-side configuration-version/cache/ETag follow-through (with evidence) is an additional landing gate for full phase-1 landing, alongside the owner-external CI job and first reviewed real extract.

**Deliberate readings** (recorded per repository convention):

1. **Default bound 10 000 resources** (Open Choices 2 recommendation); configurable via `--max-resources`.
2. **Query contract `?resource ?predicate ?label`** — three columns, so the tool can enforce the label-predicate set itself whatever the query returns; the configured query should carry its own `LIMIT` as defence in depth (documented in the operator guide with a reviewed example).
3. **Anonymous tool** — no credentials accepted in phase 1; authenticated extraction is a decision of its own. *(This deliberate reading conflicts with the written AC-2.1, which requires the source's public credentials; see the AC-2.1 contradiction note and Open Choices 9.)*
4. **Default languages `en,nl`** (the interface languages), configurable via `--languages`.
5. **CI invocation** — `mvn -pl spiegel-tools -am package` plus `maven-dependency-plugin:copy-dependencies` and a plain `java -cp` run; verified in this environment for build, classpath assembly, CLI wiring and exit codes. **Live end-to-end verification (2026-12-25):** a run against the local Docker Fuseki (`http://localhost:3030/test/sparql`, named graph `https://data.omgeving.vlaanderen.be/graph/test` with two labelled organisations) exited `0` and wrote the expected sorted extract (2 resources, 4 labels, header with source tenant, endpoint and retrieval date). Docker-published ports are reachable from the development sandbox even though process-to-process loopback is not; the HTTP path is additionally covered by the in-JVM tests against a stub SPARQL/JSON endpoint.

**Remaining for phase 1 to be fully landed:** (a) the CI job in the configuration repository and the first reviewed real extract — both need an owner outside this repository (ADR 0026 consequences; spec 094 Implementation Order step 2); and (b) the repository-side configuration-version/cache/ETag follow-through of an extract refresh with evidence (AC-2.5, still open — the current `EntityTags.configurationVersion` hashes only the tenant id and endpoints, not `labelSources`). Phases 2 and 3 remain gated as designed.
