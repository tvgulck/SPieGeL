# Feature 060: A withdrawn or ended resource keeps its description with a visible status and successor (FR-URI-09, phase 2)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/060-withdrawn-resources` (feature 060)

---

## Problem Statement

FR-URI-09 wants a thing that existed but is no longer valid — a dissolved organisation, a deprecated concept, a withdrawn designation — to **keep its URI and its description, answered `200`**, with its status (`owl:deprecated`, `adms:status`, an end date such as `prov:invalidatedAtTime` or the domain's own validity period) and its successor where there is one (`dct:isReplacedBy`) visible, and the HTML page showing the status at the top with a link to the successor. Phase 1 (feature 011, ADR 0038) deliberately left the status block on the page as "a later refinement": the description already holds the status triples, because the shipped default queries fetch the resource's own triples. Phase 2 builds that refinement — and resolves the collision between the successor predicate and the move scan of ADR 0038, which answered `301` on any `dct:isReplacedBy` and would otherwise keep a withdrawn resource with a successor from ever reaching its page.

## Goals

- **Render what the store already returns.** The status and successor triples are already in the fetched description graph (the default queries fetch the resource's own triples), so the smallest change is in the HTML rendering — no new query machinery.
- A per-tenant configuration of the status predicates and the successor predicate as **ONE new nested record appended at the END** of `TenantConfiguration`/`TenantProperties`, with the shipped defaults `owl:deprecated`, `adms:status`, `prov:invalidatedAtTime` and `dct:isReplacedBy`; **default configuration leaves pages without status triples byte-identical**.
- The **HTML document page shows a status banner at the top** when a status triple is present, with the status value and, when a successor exists, a link to it; **RDF answers keep the status and successor triples from the store**.
- The lifecycle scan of the core **looks for moves/tombstones only when the description comes back empty apart from the marker**, the literal reading of FR-URI-11, so a withdrawn resource that keeps its description answers `200` and its `dct:isReplacedBy` reads as a successor. Any other triple blocks the scan, whatever its subject: referring triples of other resources (fetched by an endpoint's configured queries, ADR 0032) count towards the description exactly like the resource's own triples do, which also answers open question 49 without an extra query (amends ADR 0038, whose precedence over an ordinary description and whose answer to open question 49 are both reversed).

## Alignment with the Requirements

This section records how the implementation relates to the **literal text** of the requirements in [functional.md](../../analysis/03-requirements/functional.md), so that the requirements stay the reference and every departure stays a decision to review rather than a silent change.

### FR-URI-09 — implemented as specified

FR-URI-09 asks for a withdrawn or ended resource to keep its URI and its description, answered `200`, with its status and its successor (`dct:isReplacedBy`) visible and the HTML page showing the status at the top with a link to the successor. The banner, the status values, the successor link and the `200` answer are implemented as written. **No deviation.**

### FR-URI-11 — implemented literally

FR-URI-11 states: *"SPieGeL only looks for a move or a tombstone when a description comes back empty, so ordinary requests need no extra query."*

- **Feature 011 (ADR 0038) was the original deviation.** It let the scan *take precedence over an ordinary description*: every fetched description was scanned, so any `dct:isReplacedBy` answered `301`, even on a resource that kept its own description. That made FR-URI-09 unreachable for a withdrawn resource with a successor, because the shipped default successor predicate is the same `dct:isReplacedBy` that ADR 0038 reads as a move marker.
- **Feature 060 implements the text literally.** The scan fires only when the fetched description holds no triple apart from the lifecycle markers (`dct:isReplacedBy`, `owl:sameAs`, `spiegel:removed`), whatever the triple's subject. A withdrawn resource that keeps its description keeps its `200`; referring triples of other resources block the marker exactly like the resource's own triples do, which answers open question 49 without an extra query.
- **History:** the first version of feature 060 still let a tombstone win over referring triples, preserving ADR 0038's answer to open question 49 and deviating from the literal text in that one case. Review chose to implement the requirement literally instead — the decision, the rejected alternatives and the accepted consequence are recorded in the review-decision section of [ADR 0088](../../adr/0088-withdrawn-resources.md); ADR 0038 and open question 49 record the amendment.

| Description fetched | FR-URI-11 (literal) | Implemented |
| --- | --- | --- |
| Own triples + status/successor | `200` (not empty) | `200` |
| Only a move/tombstone marker | `301`/`410` | `301`/`410` |
| Marker + referring triples of other resources | `200` (not empty) | `200` |
| Referring triples only, no marker | `200` | `200` |

With the shipped default queries (`CONSTRUCT { ?resource ?p ?o }`) referring triples never occur, so the third row only shows on endpoints whose configured queries fetch incoming relations (ADR 0032). The consequence to be aware of: an FR-URI-10 removal — including GDPR erasure — is not answered `410` on such an endpoint while other resources still refer to the removed one; a domain that needs the tombstone to win there must not fetch incoming relations for it.

ADR 0038 is amended accordingly (see [ADR 0088](../../adr/0088-withdrawn-resources.md)): both its "scan takes precedence over an ordinary description" and its answer to open question 49 are reversed.

## Non-Goals

- **New query machinery**: no new SPARQL queries, no changes to the default queries or the query catalog; the banner renders the graph the store already returns.
- **The compact page layout** (ADR 0055), the **dataset description** and the **SPARQL result pages**: they keep `WithdrawnStatus.EMPTY` and render exactly as before, as the interactive map of feature 053 stayed disabled on the pages that do not wire it.
- **Hash-URI documents that describe several resources at once** (FR-URI-12 phase 2): a withdrawn term stays in the document with its status and successor (ADR 0031), but the per-term banner is a later phase.
- **Mapping the successor link to a document URL**: the banner links to the successor's URI as-is, like any other IRI value on the page.
- **Changes to the events endpoint** (feature 038): its configured query still lists resources with `dct:isReplacedBy` as move events, whether or not they keep a description.
- **Changes to the RDF answers, the cache key, the entity tags or the `Cache-Control` of responses.**

## User Stories

### Story 1: See that a resource is withdrawn, and where its successor lives

**As a** visitor of a domain
**I want** the page of a dissolved organisation or deprecated concept to tell me its status at the top and link me to its successor
**So that** I am not sent looking for data that is no longer valid

**Acceptance criteria:**

- [ ] **AC-1.1** Given a resource whose description carries `owl:deprecated true` and `dct:isReplacedBy <successor>`, when `GET /doc/…` with `Accept: text/html`, then `200` with a status banner at the top of the page showing the status value and a link to the successor (before the property table)
- [ ] **AC-1.2** Given the same resource, when `GET /doc/…` with `Accept: text/turtle`, then `200` with the status and successor triples from the store in the answer
- [ ] **AC-1.3** Given a resource whose description carries an end date (`prov:invalidatedAtTime`) and no successor, then the banner shows the status value and no successor link

### Story 2: Keep ordinary pages byte-identical

**As an** operator of a domain
**I want** pages without status triples to render exactly as before
**So that** the feature changes nothing for resources that are not withdrawn

**Acceptance criteria:**

- [ ] **AC-2.1** Given a resource without a status triple, when its HTML page is rendered with the default configuration, then no banner markup appears and the page is byte-identical to before feature 060 (the banner block adds not one byte where it would stand)
- [ ] **AC-2.2** Given the dataset description and the SPARQL result pages, then they render exactly as before (the banner stays disabled on the views that do not wire feature 060)

### Story 3: Configure the domain's own validity vocabulary

**As an** operator of a domain with its own status and successor predicates
**I want** to configure which predicates count as status and successor
**So that** my domain's validity period shows on the page

**Acceptance criteria:**

- [ ] **AC-3.1** Given a tenant with `withdrawn-status.status-predicates: [ex:status]` and `successor-predicate: ex:successor`, when a resource carries `ex:status` and `ex:successor`, then the banner shows that status and the successor link
- [ ] **AC-3.2** Given the same tenant, when a resource carries only a shipped-default predicate (`owl:deprecated`), then no banner shows — the configured list replaces the defaults
- [ ] **AC-3.3** Given a tenant that configures an empty `status-predicates` list, then no page carries a banner
- [ ] **AC-3.4** Given a prefixed name whose prefix is not in the tenant's prefix map, then it matches nothing and the page must not fail; a full IRI is taken as it is

### Story 4: Keep moves and tombstones working

**As a** client following a moved URI
**I want** a resource whose data is gone but for its move marker to keep answering `301`
**So that** FR-URI-08 keeps working exactly as before

**Acceptance criteria:**

- [ ] **AC-4.1** Given a description whose only own triple is `dct:isReplacedBy <new>`, when `GET /doc/…`, then `301` with `Location` the document URL of `<new>`
- [ ] **AC-4.2** Given a tombstone next to referring triples of *other* resources, then the description did not come back empty and the scan does not fire (FR-URI-11, literal): the resource answers `200` with the fetched description, and no extra query is needed (open question 49)
- [ ] **AC-4.3** Given a withdrawn resource that keeps its own description next to its marker, then `200` with the description (FR-URI-09), and no move or removal event is published

## Technical Design

- **`TenantConfiguration.WithdrawnStatus(statusPredicates, successorPredicate)`** — one group record **appended as ONE component at the END** (after `queryEditor` of feature 052), with `DEFAULT` (the shipped defaults `owl:deprecated`, `adms:status`, `prov:invalidatedAtTime`, `dct:isReplacedBy`), `EMPTY` (no status predicates; used on the views that do not wire the feature) and a compact constructor that applies the defaults for omitted settings; `TenantProperties.WithdrawnStatusProperties(List<String> statusPredicates, String successorPredicate)` likewise at the end of `TenantProperties`. All canonical-constructor call sites repo-wide gained one trailing argument (44 web-adapter test sites, 10 bootstrap test sites, 7 convenience-constructor delegations and the bootstrap mapping).
- **`ApplicationConfig.withdrawnStatusOf(tenant)`** maps the properties; `null` → `WithdrawnStatus.DEFAULT`, an empty list stays empty (disables the banner), omitted settings get the defaults. A commented `withdrawn-status` example ships in `application.yml`.
- **`HtmlView.of(…, mapSettings, withdrawnStatus)`** — a new overload at the end of the overload chain; the previous full overload delegates with `WithdrawnStatus.EMPTY` (the dataset description and SPARQL result pages render exactly as before). The new overload puts `statusBanner` in the view: `null` when no status triple matches, otherwise the status values (literals rendered through `DataDrivenRendering`, IRIs as label + link) and the successor (label + link to its URI) when a successor triple is present. Predicates are expanded with the tenant's prefix map or taken as full IRIs; an unconfigured prefix matches nothing.
- **`description.html`** shows the banner at the top of `<main>`, placed flush against `<main>` and keeping the original whitespace before the property table, so a page without a status triple renders **byte-identical** (pinned by a test assertion on the exact byte sequence `<main>\n      <table>`). The status and successor triples keep their ordinary rows — an addition, not a replacement.
- **`GetResourceService.checkLifecycle`** (amends ADR 0038): a first pass returns early when the description holds **any** triple whose predicate is not a lifecycle marker (`dct:isReplacedBy`, `owl:sameAs`, `spiegel:removed`), whatever its subject — the description did not come back empty, so no marker is read (FR-URI-11, literal); otherwise the existing scan fires as before. Referring triples (other subjects) block the marker exactly like the resource's own triples do.
- **`DocumentEndpointHandler`** passes `tenant.withdrawnStatus()` to the new `HtmlView.of` overload.

## Test Strategy

- **`GetResourceServiceTest`** (application): a withdrawn resource with its own description next to `dct:isReplacedBy` keeps its description (no `MovedException`); a tombstone on a described resource does not throw; referring triples of other resources block both a tombstone and a move marker (open question 49, literal FR-URI-11); the existing marker-only move/removal tests stay green.
- **`GetResourceServiceEventPublishingTest`**: a withdrawn resource with its own description publishes no event.
- **`WithdrawnResourcesIntegrationTest`** (web adapter, MockMvc, two tenants — shipped defaults resp. custom predicates — wiring the **real** `GetResourceService` on a stub repository, so the interplay between the lifecycle scan and the banner is tested end to end): a deprecated resource with a successor shows the banner and the link in HTML (banner before the table) and the triples in RDF; an ended resource without a successor shows only the status; a resource without a status triple renders unchanged (including the exact byte sequence at the banner position); a marker-only move still answers `301` with the mapped `Location`; a tenant with custom status predicates gets its own banner, and the shipped defaults do not apply there (nor do custom predicates on the default tenant).
- **`ApplicationConfigWithdrawnStatusTest`** (bootstrap): the shipped defaults when not configured, the configured predicates, the defaults for omitted settings, and the empty list that disables the banner.
