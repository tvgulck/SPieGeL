# Feature 027: Labels of external vocabularies (FR-HTML-11)

**Status:** Draft (per repository convention; implementation status is tracked in ADR 0054)
**Created:** 2026-12-22
**Branch:** `feature/027-vocabulary-labels` (feature 027)

---

## Problem Statement

FR-HTML-11: pages also show readable labels for terms of external vocabularies (for example DCTERMS, SKOS, DCAT, schema.org). Until now the HTML pages (feature 005) showed a property or object IRI by its label in the description graph only; without one, the reader saw the full IRI — `http://purl.org/dc/terms/title` instead of "titel". Fetching a vocabulary from the web while a request is handled is ruled out (NFR-SEC-06), and loading every external ontology into every store means maintaining the same ontologies many times ([ADR 0021](../../adr/0021-labels-of-external-vocabularies.md)).

## Goals

- A new tenant setting **`label-sources.files`** lists **reviewed extracts of external vocabularies** as classpath resources, e.g. `vocabularies/dcterms.ttl` (ADR 0021, decision 2). An extract holds per term its labels (`rdfs:label`, `skos:prefLabel`, `dct:title`); SPieGeL ships one small example extract with well-known terms (`dct:title`, `dct:creator`, `skos:prefLabel`, labels in nl/en) at `spiegel-bootstrap/src/main/resources/vocabularies/dcterms.ttl`.
- The **label of an IRI on an HTML page is resolved in order** (FR-HTML-11):
  1. the label already present in the **description graph** (today's behaviour, FR-HTML-10/12);
  2. the configured **vocabulary extracts**, the label chosen by the tenant's language priority (FR-HTML-12);
  3. the fallback: a **prefixed name** when the tenant's prefix map knows the namespace (the longest matching namespace wins), else the **full IRI**.
- The extracts are **parsed once at handler construction and cached** per list of files; looking up a label needs no query. **Vocabularies are never fetched from the web** (NFR-SEC-06).
- Property and object labels both benefit, on the document pages, the dataset description page, the CONSTRUCT/DESCRIBE result pages of `/sparql` and the collection pages. Shared labels serve **presentation only**: they are never added to the RDF responses (ADR 0021, decision 8).
- The config is wired through `TenantProperties` → `ApplicationConfig` → `TenantConfiguration`; `labelSources` is appended as **one single component at the end** of both records, so every existing positional argument keeps its meaning.

## Non-Goals

- Refreshing extracts: a tool shipped with SPieGeL downloads the vocabularies and writes the extracts ahead of time (ADR 0021, decision 5); that tool is a separate feature. This feature only reads the configured extracts.
- Descriptions of terms (`rdfs:comment`, `skos:definition`) as explanations of properties: the extracts may hold them, but this feature reads labels only.
- Labels of resources of other domains (open question 42): their links show the IRI unless the domain's own store holds a label.
- Additional label files next to an extract taking precedence (ADR 0021, decision 6): extracts are consulted in the configured order only.

## User Stories

### Story 1: Read a property label of an external vocabulary

**As a** reader of a document page
**I want** a property such as `dct:title` shown by its label
**So that** I read "titel" instead of the full IRI

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `label-sources.files: ["vocabularies/dcterms.ttl"]` holding `dct:title rdfs:label "titel"@nl, "title"@en` and a description with `dct:title` as predicate and no label for it in the graph, When a client requests `GET /doc/…` with `Accept: text/html` Then the property row shows `titel` (the tenant's language priority `nl`, then `en`, chooses between the extract's labels)
- [ ] **AC-1.2** When the description graph holds a label for the same IRI Then the graph's label wins over the extract

### Story 2: Fall back to a prefixed name or the full IRI

**As a** reader of a document page
**I want** an IRI without any label shown as short as possible
**So that** the page stays readable

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant whose prefix map knows the `dct` namespace and an IRI `http://purl.org/dc/terms/description` with no label in the graph or the extracts, When the page renders Then the property row shows `dct:description`
- [ ] **AC-2.2** When no configured prefix matches the IRI and no label exists anywhere Then the full IRI shows

### Story 3: See object labels from the extracts

**As a** reader of a document page
**I want** a linked object whose IRI is a vocabulary term shown by its label
**So that** I read "voorkeurslabel" instead of the full IRI

**Acceptance criteria:**

- [ ] **AC-3.1** Given an object IRI in the configured extract with no label in the graph, When the page renders Then the link text is the extract's label and the link still points to the object's IRI

## Technical Design

- New `VocabularyLabels` (web adapter, endpoint package): `load(TenantConfiguration.LabelSources)` parses each configured classpath resource as Turtle once and caches the result per list of files in a static `ConcurrentHashMap`; a missing file fails the boot, like a missing example query. `label(iri, priority)` returns the best label by the tenant's language priority (the same ranking as `HtmlView.rankOf`), or `null`.
- `HtmlView` gains an overload of `of(…)` and of `labelOf(…)` taking the `VocabularyLabels` and the tenant's prefixes; the label resolution order is graph label → extract label → prefixed name (longest matching namespace in the prefix map) → full IRI. The existing overloads delegate with empty label sources and keep their behaviour.
- `DocumentEndpointHandler`, `DatasetDescriptionHandler`, `SparqlEndpointHandler` and `CollectionEndpointHandler` load the tenant's `VocabularyLabels` in their constructor and pass it to `HtmlView`.
- New nested config records `TenantConfiguration.LabelSources(files)` and `TenantProperties.LabelSourcesProperties(files)`, appended as one component at the end of both records; `ApplicationConfig.labelSourcesOf` maps the YAML `label-sources.files` to the adapter's type.

## Test Strategy

- `VocabularyLabelsIntegrationTest` (modelled on `HtmlRenderingIntegrationTest`): a property whose IRI is in the test extract shows its label by language priority; a graph label wins over the extract; an IRI with a known prefix but no label shows the prefixed name; an unknown IRI shows the full IRI; an object whose IRI is in the extract shows the extract's label as link text. The test extract lives at `src/test/resources/vocabularies/test-vocabulary.ttl`.
