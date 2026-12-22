# 0054. External vocabulary labels come from configured extracts, with prefixed-name fallback

- **Status:** Accepted (implemented in feature 027, branch `feature/027-vocabulary-labels`)
- **Date:** 2026-12-22

## Context

FR-HTML-11 requires that pages show readable labels for terms of external vocabularies (DCTERMS, SKOS, DCAT, schema.org). [ADR 0021](0021-labels-of-external-vocabularies.md) decided that these labels come from reviewed extracts in the configuration, consulted after the domain's own data source and before the fallback of FR-HTML-10, and that vocabularies are never fetched from the web while a request is handled (NFR-SEC-06). Feature 005 rendered an IRI without a label in the description graph as the full IRI, so a reader saw `http://purl.org/dc/terms/title` instead of "titel".

## Decision

1. **A tenant configures its label sources.** A new tenant setting `label-sources.files` lists reviewed extracts of external vocabularies as classpath resources, e.g. `vocabularies/dcterms.ttl`. An extract holds per term its labels (`rdfs:label`, `skos:prefLabel`, `dct:title`, ADR 0021 decision 4); SPieGeL ships one small example extract with well-known terms in nl/en. A missing file fails the boot, like a missing example query file.
2. **The label of an IRI is resolved in order:** the label present in the description graph (FR-HTML-10/12, today's behaviour), then the configured extracts — the label chosen by the tenant's language priority (FR-HTML-12) — then a **prefixed name** when the tenant's prefix map knows the namespace (the longest matching namespace wins), else the **full IRI**. Property and object labels both benefit, on the document pages, the dataset description page, the CONSTRUCT/DESCRIBE result pages of `/sparql` and the collection pages.
3. **The extracts are parsed once at handler construction and cached** per list of files (`VocabularyLabels`, a static cache keyed by the file list); looking up a label needs no query, and nothing is fetched from the web (ADR 0021, decisions 5 and 7).
4. **Shared labels serve presentation only.** They are used in HTML link texts and are never added to the RDF responses, which hold only what the data sources return (ADR 0021, decision 8).
5. **The new setting is appended to the configuration records.** `labelSources` goes **after `imageHosts`** in both `TenantProperties` and `TenantConfiguration` as one single component (a nested `LabelSources` / `LabelSourcesProperties` record holding the file list), not among the earlier components: this record grew by appending, and inserting a component in the middle is what caused the semantic merge conflict of features 021/022/023 — appended components keep every existing positional argument meaningful and make parallel-branch conflicts textual instead of silent.

## Consequences

- A reader sees "titel" for `dct:title` and `dct:description` for an unlabelled term of a known namespace, instead of full IRIs; terms of unknown namespaces still show their full IRI, so the link text is never empty (FR-HTML-10).
- One reviewed copy of each external vocabulary's labels, maintained in the configuration, serves every tenant that references it; a refresh changes the configuration version and is reviewed like any other configuration change (ADR 0021).
- A domain still wins over the shared source: a label in the description graph always beats the extract, so a tenant can give its own labels for external terms.
- Pages whose tenant configures prefixes now show prefixed names for unlabelled IRIs of those namespaces where they showed full IRIs before; clients that asserted the exact link text must accept the shorter form.
- Labels of resources of other domains stay unsolved until open question 42 is answered: until then their links show the IRI, unless the domain's own store holds a label.

*Implements the shared-source decision of [ADR 0021](0021-labels-of-external-vocabularies.md) and amends [ADR 0027](0027-html-rendered-on-the-server.md) (the HTML rendering).*
