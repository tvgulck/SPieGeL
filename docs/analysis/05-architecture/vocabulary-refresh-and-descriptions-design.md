# Vocabulary refresh and term descriptions — joint design analysis (gated, not built)

- **Status:** Design document only. **Approved to be written on 2026-12-25; implementation is gated on scope confirmation** (open decision 8). **No code was changed and no build was started.** This document designs the follow-up to [ADR 0021](../../adr/0021-labels-of-external-vocabularies.md) that feature 027 ([ADR 0054](../../adr/0054-external-vocabulary-labels-come-from-configured-extracts-with-prefixed-name-fallback.md), [spec 027](../../specs/027-vocabulary-labels/spec.md)) deliberately left out.
- **Date:** 2026-12-25
- **Context:** [ADR 0021](../../adr/0021-labels-of-external-vocabularies.md) decided that labels of external vocabulary terms come from reviewed extracts in the configuration, refreshed **ahead of time** by a tool shipped with SPieGeL (decision 5), holding per term its **kind, labels and descriptions** (decision 4), indexed **at start-up** per language (decision 7), and used for **presentation only** (decision 8). Feature 027 implemented only the **labels-only reading** of that decision ([ADR 0054](../../adr/0054-external-vocabulary-labels-come-from-configured-extracts-with-prefixed-name-fallback.md)); its spec lists the refresh tool and the descriptions as explicit **non-goals**. Separately, feature 094 phase 1 ([ADR 0122](../../adr/0122-cross-domain-resource-labels-design.md), [spec 094](../../specs/094-cross-domain-resource-labels/spec.md)) built a **different** tool in `spiegel-tools` — the cross-domain `LabelExtractTool` — which this document explicitly does **not** redesign. This document covers **two scopes together**: (1) the distinct ahead-of-time **vocabulary download/refresh and extract-writer** tool, and (2) **term kind + labels + descriptions**, start-up indexing per language, and optional **HTML property explanations**.

## 1. Purpose and the line this design draws

Two scopes, one document, because they share one extract format and one index:

1. **Scope 1 — the vocabulary refresh tool.** A **distinct** ahead-of-time **download/refresh and extract-writer** tool in `spiegel-tools` ([ADR 0026](../../adr/0026-system-boundary.md), decision 2) that downloads each configured external vocabulary from its **download URL** (the namespace IRI unless overridden, ADR 0021 decision 3) and writes the reviewed **vocabulary extract** of ADR 0021 decision 4. This is the tool ADR 0021 decision 5 called "a tool shipped with SPieGeL" and spec 027 deferred as "a separate feature". It is **not** the feature-094 cross-domain `LabelExtractTool` (§2.3).
2. **Scope 2 — kind, descriptions and their consumption.** Extend the extract content and the start-up index from **labels only** to **kind + labels + descriptions** (`rdfs:comment`, `skos:definition`, `dct:description`), indexed **per language** at start-up (ADR 0021 decisions 4 and 7), and optionally surface descriptions as **HTML property explanations** that are **presentation-only and never added to RDF responses** (ADR 0021 decision 8).

**The line.** Both scopes stay inside the boundary ADR 0021 and ADR 0026 drew: extracts are **configuration**, refreshed **ahead of time, never while a request is handled** (NFR-SEC-06); shared labels and descriptions serve **presentation only** and are **never added to RDF responses** (ADR 0021 decision 8); the scheduled **CI job lives in the configuration repository** and the **reviewed real extracts have an owner outside this repository** (§7). Nothing here builds a cross-domain index (ADR 0026 decision 3) and nothing here touches the feature-094 phases.

## 2. Current state (verified in the code at writing time, 2026-12-25)

### 2.1 What feature 027 built (labels only)

- **Configuration.** A tenant setting `label-sources.files` lists reviewed extracts as classpath resources (e.g. `vocabularies/dcterms.ttl`), wired as one nested `LabelSources`/`LabelSourcesProperties` record **appended** to `TenantProperties`/`TenantConfiguration` per the insertion-position rule (ADR 0054, decisions 1 and 5). A missing file fails the boot.
- **Runtime index.** `VocabularyLabels` (web adapter, `…/adapter/in/rest/endpoint/VocabularyLabels.java`) parses each configured classpath resource as Turtle **once at handler construction** and caches the result **per list of files** in a static `ConcurrentHashMap` (ADR 0054, decision 3). It reads **only the three label properties** — `rdfs:label`, `skos:prefLabel`, `dct:title` — into a `Map<term IRI, List<Label(text, language)>>`. `label(iri, priority)` returns the best label by the tenant's language priority via `HtmlView.rankOf`.
- **Resolution order** (ADR 0054, decision 2): description graph → configured extracts (language priority) → **prefixed name** (longest matching namespace) → **full IRI**. Property and object labels both benefit, on the document, dataset-description, `/sparql` result and collection pages.
- **Presentation only** (ADR 0054, decision 4): extract labels never enter RDF responses.
- **Shipped example.** `spiegel-bootstrap/src/main/resources/vocabularies/dcterms.ttl` holds a few well-known terms with `a rdf:Property` **kind** declarations and `rdfs:label` in `en`/`nl` — but `VocabularyLabels` **ignores the kind** and reads only the labels.

### 2.2 What is deliberately not built (the non-goals this design reconciles)

Spec 027 lists as **non-goals**: (a) **refreshing extracts** — "that tool is a separate feature"; (b) **descriptions of terms** (`rdfs:comment`, `skos:definition`) as explanations of properties — "the extracts may hold them, but this feature reads labels only"; (c) labels of resources of other domains (open question 42 — since answered by ADR 0122); (d) additional label files next to an extract taking precedence (ADR 0021 decision 6) — "extracts are consulted in the configured order only". ADR 0054 decision 1 correspondingly narrowed ADR 0021 decision 4 to "an extract holds per term its **labels**". §5 proposes the **narrow amendment** that reconciles these labels-only non-goals with ADR 0021's full decision without silently reclassifying them.

### 2.3 The feature-094 tool is a different tool (do not conflate)

`spiegel-tools` already holds `…/tools/labels/LabelExtractTool.java` and `LabelExtractor.java` (feature 094 phase 1, ADR 0122, spec 094 story 2). That tool:

- runs **one configured, bounded `SELECT`** against a **source tenant's public SPARQL endpoint** (not a vocabulary download URL);
- projects exactly **`?resource ?predicate ?label`** and keeps **only the three label predicates** — **no kind, no descriptions**;
- writes a **sorted Turtle** extract of **cross-domain resource labels**, anonymous (public only), with a default bound of **10 000** resources, default languages **`en,nl`**, default timeout **30 s**, atomic write, exit codes `0/1/2`.

Those bounds and defaults are **feature-094 deliberate readings** (spec 094 implementation note) recorded for **that** tool. This design **does not copy them** into the vocabulary refresh tool; every bound, language set and threshold for scope 1 is an **open decision** (§8). The two tools share the `spiegel-tools` module and may share serialisation/atomic-write code (ADR 0021 consequences; ADR 0026 decision 2), but they differ in **source** (vocabulary download URL vs tenant endpoint), **content** (kind + labels + descriptions of vocabulary terms vs labels of cross-domain resources) and **contract** (download-and-filter vs configured three-column `SELECT`).

## 3. Scope 1 — the vocabulary download/refresh and extract-writer tool

### 3.1 Placement and identity

- A **new, separately named tool** in `spiegel-tools` (e.g. a `…/tools/vocabulary/` package next to `…/tools/labels/`), delivered as a command-line tool per ADR 0026 decision 2. It is the "**vocabulary extractor**" ADR 0026 decision 2 names and ADR 0021 decision 5 requires. Naming it distinctly from `LabelExtractTool` keeps the two contracts reviewable apart.
- It **downloads whole vocabularies ahead of time** and **writes extracts**; it runs **off-line**, never while a request is handled (NFR-SEC-06), and contacts **only configured download URLs**.

### 3.2 Refresh flow

1. The **configuration repository's shared defaults** (ADR 0013; ADR 0026 decision 5) hold the **list of vocabularies**, each with a **namespace** and a **download URL** that is the namespace IRI unless overridden (ADR 0021 decision 3 — e.g. XSD and schema.org are downloaded from a repository instead). A tenant can add vocabularies of its own the same way (ADR 0021 decision 2). **The initial list and its overrides are owner-external** (§8, open decision 2).
2. A **scheduled CI job in the configuration repository** runs the tool per vocabulary and opens a **reviewed merge request** that the Linked Data team reviews like any configuration change (ADR 0021 decision 5). **The job and its cadence are owner-external** (§8, open decisions 3 and 7); this repository supplies the tool and the operator contract, as `docs/how-to/label-extract-ci-job.md` does for feature 094.
3. For each vocabulary the tool **downloads** the RDF from the download URL (content-negotiated), **filters** it down to what pages need (ADR 0021 decision 4: per term in the namespace, its **kind**, **labels** and **descriptions**, in the interface languages and untagged literals only), and **writes the extract** as **sorted Turtle** recording its **source URL and retrieval date**.
4. **On failure** (the vocabulary's site is down or no longer negotiates RDF) the **previous extract stays** and the merge request **says which vocabulary could not be retrieved** (ADR 0021 consequences). The write is **atomic**, as the feature-094 tool already does.
5. A refresh changes the **configuration version**, so description caches and entity tags follow (ADR 0020; ADR 0021 consequences).

### 3.3 What the tool deliberately does not do

- It does **not** run a tenant-configured `SELECT` against a SPARQL endpoint (that is the feature-094 contract).
- It does **not** fetch anything while a request is handled, and it does **not** let a tenant point it at an arbitrary URL outside the reviewed configuration list (NFR-SEC-06).
- It does **not** decide the interface-language set, any size bound, or the refresh cadence — those are open decisions (§8).

## 4. Scope 2 — kind, descriptions, start-up indexing and HTML explanations

### 4.1 Proposed extract format

The extract keeps the **sorted, diff-readable Turtle** of ADR 0021 decision 4 and of the shipped `dcterms.ttl` example, extended to carry what decision 4 already specified. Per term in the namespace:

```turtle
# Vocabulary extract (ADR 0021, decision 4). Sorted Turtle; refreshed ahead of time (NFR-SEC-06).
# Source URL: <download URL>
# Retrieved: <date>
@prefix dct:  <http://purl.org/dc/terms/> .
@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
@prefix skos: <http://www.w3.org/2004/02/skos/core#> .

dct:title a rdf:Property ;                 # kind: property
  rdfs:label   "title"@en, "titel"@nl ;    # labels: rdfs:label, skos:prefLabel, dct:title
  rdfs:comment "A name given to the resource."@en, "Een naam …"@nl .
                       # descriptions: rdfs:comment, skos:definition, dct:description
```

- **Kind**: `class`, `property` or `other` (ADR 0021 decision 4), carried as an `rdf:type` (`rdfs:Class`/`owl:Class` → class; `rdf:Property`/`owl:ObjectProperty`/… → property; anything else → other). **The exact type→kind mapping is an open decision** (§8, open decision 5); the shipped example already uses `a rdf:Property`.
- **Labels**: `rdfs:label`, `skos:prefLabel`, `dct:title`. **Descriptions**: `rdfs:comment`, `skos:definition`, `dct:description`.
- **Languages**: only the **interface languages** (open question 27 — still open) and **untagged** literals (ADR 0021 decision 4). **No language default is fixed here** (§8, open decision 1).
- **Header**: source URL and retrieval date, so every refresh is reviewable and two refreshes of unchanged data diff cleanly apart from the date.

This format is **backward-compatible** with the runtime today: `VocabularyLabels` reads only the label properties and ignores kind and descriptions, so an enriched extract is consumed exactly as a labels-only one until scope 2 lands.

### 4.2 Start-up indexing per language (ADR 0021, decision 7)

- At **start-up** (today: at **handler construction**, cached per file list — ADR 0054 decision 3), SPieGeL builds an index from the configured extracts holding **per term IRI: its kind, and its labels and descriptions per language**. Looking up a label or description needs **no query**.
- The index **extends** `VocabularyLabels` rather than replacing it: the existing `label(iri, priority)` behaviour and the resolution order of ADR 0054 decision 2 are **unchanged**; kind and descriptions are **additional** lookups (`kind(iri)`, `description(iri, priority)`) that default to "absent" for extracts that do not carry them. Per the insertion-position rule (ADR 0054 decision 5), any new configuration component is **appended**, and a tenant that configures nothing sees **byte-identical** pages, cache keys and entity tags.
- **Memory** must be checked for large vocabularies such as QUDT (ADR 0021 consequences: 81 000 triples, mostly labels in many languages) — this is why the language filter of decision 4 matters and why any size bound is an open decision (§8, open decision 4), not a copied feature-094 number.

### 4.3 Optional HTML property explanations (presentation-only)

- **Optional and opt-in.** Where a page renders a **property** row, the term's **description** (chosen by the tenant's language priority, as labels are) **may** be shown as an **explanation** — e.g. a `title` tooltip or an expandable help text next to the property label. ADR 0021 decision 8 explicitly allows descriptions "as explanations of properties"; whether to build this at all, and in what presentation form, is a **product decision** (§8, open decision 6). Recommendation: build only on demonstrated reader need, opt-in per tenant.
- **Presentation-only, never in RDF.** Explanations are rendered in **HTML only** and are **never added to RDF responses or the description graph** (ADR 0021 decision 8). RDF responses remain byte-identical with and without them.
- **Degrade, never fail.** A missing description means **no explanation**; the page and the link text are unaffected (the FR-HTML-10 fallback keeps the link text non-empty). Explanations follow the same "presentation must degrade, never fail a page" principle ADR 0122 applied to cross-domain labels.
- **Kind** is indexed alongside but has **no rendering consumer in this design**; any future use (e.g. distinguishing class from property links) is a separate decision.

## 5. Reconciliation — a proposed narrow amendment to spec 027 / ADR 0054

The labels-only scope of feature 027 was a **phasing choice**, not a reclassification of ADR 0021 — but nothing currently says so, and ADR 0054 decision 1 reads as if the extract holds "labels" only. Rather than silently reclassifying those non-goals, this design proposes a **narrow, dated amendment** (to be applied only when scope is confirmed, as its own docs commit per repository convention):

1. **Append an amendment note to ADR 0054** recording that decision 1's "labels" wording and decision 3's `VocabularyLabels` describe the **feature-027 labels-only increment**; that **ADR 0021 decisions 4 and 7 (kind + labels + descriptions, indexed per language) remain the target**; and that their realisation is designed in this document and **gated on scope confirmation**. ADR 0054's decisions themselves are **not rewritten**.
2. **Update spec 027's non-goals** to point at this design: non-goal (a) "refreshing extracts" is **confirmed and now designed** as scope 1 (the separate feature it always said it was); non-goal (b) "descriptions" is **confirmed as out of feature 027's scope** and **proposed** as scope 2 here, not retroactively reclassified as having been in scope.
3. **No change to ADR 0021** — its decisions 4–8 already say what this design designs; this document is the follow-up that implements them.

This keeps the history honest: feature 027 shipped labels-only **on purpose**, and the descriptions/refresh work is a **new, separately gated** increment.

## 6. Acceptance criteria (design level — no build started)

**Scope 1 — refresh tool:**

- **AC-1.1** The tool downloads a configured vocabulary from its download URL (namespace IRI by default, overridable per ADR 0021 decision 3) off-line and writes a sorted-Turtle extract per §4.1, recording source URL and retrieval date.
- **AC-1.2** The extract holds per term only its **kind**, **labels** and **descriptions** in the kept languages and untagged literals; axioms and other languages are left out (ADR 0021 decision 4).
- **AC-1.3** On download or negotiation failure the **previous extract stays byte-identical** and the report names the vocabulary that could not be retrieved (ADR 0021 consequences); the write is atomic.
- **AC-1.4** The tool is **distinct** from the feature-094 `LabelExtractTool`: it accepts a download URL/list, not a tenant endpoint + three-column `SELECT`, and its contract is documented separately.

**Scope 2 — kind, descriptions, indexing, explanations:**

- **AC-2.1** At start-up the index holds per term its **kind** and its **labels and descriptions per language**; lookup needs no query (ADR 0021 decision 7).
- **AC-2.2** The label resolution order of ADR 0054 decision 2 is **unchanged**; a tenant that configures nothing sees **byte-identical** pages, cache keys and entity tags.
- **AC-2.3** Where explanations are enabled, a property row shows the term's description in the negotiated language; RDF responses are **byte-identical** with and without explanations (ADR 0021 decision 8).
- **AC-2.4** A term with no description shows **no explanation** and the page is unaffected (degrade, never fail).
- **AC-2.5** An enriched extract (kind + descriptions present) is consumed **exactly as before** by the unmodified labels-only runtime (backward compatibility, §4.1).

## 7. Test strategy (design level)

- **Scope 1 — tool tests** (new, `spiegel-tools`, modelled on `LabelExtractorTest`): a stub HTTP server serves a small ontology; the tool writes the expected sorted Turtle (kind + labels + descriptions, kept languages only), records source URL and retrieval date, fails cleanly on an unreachable source leaving the previous extract untouched, and round-trips its output through Jena's Turtle reader. CLI exit codes verified in-JVM and as a real process, as feature 094 did.
- **Scope 2 — index tests** (web adapter): an enriched test extract yields kind and per-language descriptions; `label(iri, priority)` is unchanged; a labels-only extract yields absent kind/description without error (AC-2.5).
- **Scope 2 — rendering tests** (modelled on `VocabularyLabelsIntegrationTest`): with explanations enabled a property row shows the description in the negotiated language; RDF responses are byte-identical (AC-2.3); a missing description leaves the page unchanged (AC-2.4); existing HTML/label/cache/entity-tag assertions stay green unchanged (byte-compatibility evidence).
- **Red-first**, per repository convention: wire the story tests before the components exist.

## 8. Open decisions (not invented here)

Each lists a recommendation **only where an ADR already provides one**; bounds, language defaults, thresholds and owners are **not** copied from feature 094 without an explicit decision.

1. **Interface-language set kept in extracts.** Open question 27 is **still open**. ADR 0021 decision 4 defers to it. *Recommendation (from ADR 0021):* keep the interface languages plus untagged literals, whatever OQ 27 decides; do **not** hard-code `en,nl` — feature 094's `en,nl` default is a feature-094 reading, not inherited here.
2. **The vocabulary list and download-URL overrides.** Lives in the configuration repository's shared defaults (ADR 0013; ADR 0026 decision 5). *Recommendation (from ADR 0021 decision 3):* namespace IRI by default, overridden for XSD/schema.org-style cases. **Owner-external** (Linked Data team); the initial list is theirs to seed.
3. **Refresh cadence of the configuration-repository CI job.** ADR 0021 decision 5 says "a scheduled job" without a cadence; vocabularies "rarely change" (ADR 0021 context). *Recommendation:* set by the configuration-repository owner; a slower cadence than feature 094's nightly cross-domain job may suffice. **Owner-external.**
4. **Extract size bound / in-memory index bound.** ADR 0021 consequences flag QUDT-scale vocabularies but set **no bound**. Feature 094's 10 000 default is **that** tool's decision (spec 094 Open Choices 2). *Recommendation (from ADR 0021 consequences):* **measure first** ("must be checked for large vocabularies such as QUDT") before fixing any number.
5. **Type→kind mapping.** Which `rdf:type`s map to class/property/other. *Recommendation:* a small documented mapping defaulting unmapped types to `other` (ADR 0021 decision 4 names the three kinds).
6. **Whether to build HTML property explanations at all, and their form.** ADR 0021 decision 8 **permits** explanations but does not mandate them. *Recommendation:* opt-in per tenant, presentation-only, built only on demonstrated reader need.
7. **Owner of the configuration-repository CI job and the first reviewed real extracts.** **Owner-external** (ADR 0026 consequences; spec 094 implementation note names the same gap for feature 094). Not assigned here.
8. **Scope confirmation (the implementation gate).** Product-owner confirmation of the scope — both scopes together, or phased (scope 1 first, scope 2 on need) — before any build. **This document is approved to be written; implementation is gated on this confirmation.**

## 9. Risks

- **Conflating the two `spiegel-tools` extractors.** The feature-094 `LabelExtractTool` and this scope-1 tool both "write label extracts"; merging their contracts would blur the vocabulary-download and cross-domain-query concerns. Mitigated by distinct naming, packages and operator guides (§2.3, §3.1).
- **Index memory for large vocabularies** (QUDT-scale, ADR 0021 consequences). Mitigated by the decision-4 language filter and by measuring before fixing any bound (open decision 4).
- **Refresh failures** when a vocabulary site is down or stops negotiating RDF. Mitigated by keeping the previous extract and naming the failure in the merge request (ADR 0021 consequences; AC-1.3).
- **Silent scope creep of feature 027's non-goals.** Mitigated by the explicit narrow amendment of §5 rather than reclassification.
- **Presentation/rdf leakage.** Explanations must never enter RDF responses. Mitigated by AC-2.3 byte-identical RDF assertions and the ADR 0021 decision 8 rule.

## 10. Non-goals and no-build status

- **No code, no build.** This commit adds only this document and its `mkdocs.yml` nav entry. No Java, no other docs, no `application.yml`.
- **Not the feature-094 tool.** No change to `LabelExtractTool`/`LabelExtractor`, to ADR 0122, or to spec 094; feature-094 phases 2/3 stay behind their own gates.
- **No cross-domain index** built or held by SPieGeL (ADR 0026 decision 3); no request-time fetching from the web, now or later (NFR-SEC-06).
- **No owners, language defaults, refresh bounds or thresholds invented**; all are open decisions (§8).
- **No silent reclassification** of spec 027/ADR 0054 non-goals; the narrow amendment of §5 is **proposed**, not applied.
- **Description explanations are optional** and presentation-only; kind has no rendering consumer in this design.
- Additional label files next to an extract taking precedence (ADR 0021 decision 6) remain a **separate, still-unimplemented** decision, out of scope here (spec 027 non-goal d).
