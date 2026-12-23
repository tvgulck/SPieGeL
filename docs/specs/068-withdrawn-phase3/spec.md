# Feature 068: Withdrawn resources phase 3 — the status banner on every description view, per-term banners in hash-URI documents, and the successor's document URL (FR-URI-09, phase 3)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/068-withdrawn-phase3` (feature 068)

---

## Problem Statement

FR-URI-09 wants a withdrawn or ended resource to keep its URI and its description, answered `200`, with its status and its successor visible and the HTML page showing the status at the top with a link to the successor. Phase 2 (feature 060, ADR 0088) built the banner on the default document page and deliberately left three non-goals, which this feature implements as one feature because they share `HtmlView` and the two description templates:

1. **The compact page layout** (ADR 0055), **the dataset description** and **the SPARQL result pages** kept `WithdrawnStatus.EMPTY`: a withdrawn resource showed its status banner only on the default document page.
2. **Hash-URI documents that describe all their fragments** (FR-URI-12 phase 2, feature 061, ADR 0089): a withdrawn term stayed in the document with its status and successor triples, but the fragments list showed only the term's label — its status was visible solely in the document-level description and the term's ordinary rows, not with the term.
3. **The successor link** pointed at the successor's raw URI, like any other IRI value on the page, so a visitor following it landed on an `id` URI instead of the successor's document page.

## Goals

- **Wire the existing `WithdrawnStatus` into the compact layout, the dataset description and the SPARQL result pages**, so a withdrawn resource shows its status banner there too; **pages without status triples stay byte-identical** (not one byte added where the banner would stand).
- **In a hash-URI document that describes all its fragments, show each withdrawn term's status and successor with the term**, in both description templates; a term without a status triple renders byte-identical, and no per-fragment `404`, `301` or `410` is attempted.
- **Map the successor link to the successor's document URL** using the serving endpoint's URI and path templates — the same mapping ADR 0038 uses for a move's `Location` — and document what happens when the successor does not match any template: the raw successor URI is kept, exactly like a move's `Location`.
- **No new configuration and no new queries**: the feature reuses the tenant's existing `withdrawn-status` settings and the description graph the store already returns; the shared configuration records and the bootstrap are untouched.
- **The RDF answers, the cache key, the entity tags and the `Cache-Control` of responses are unchanged**, as in phase 2.

## Non-Goals

- **New query machinery**: no new SPARQL queries, no changes to the default queries or the query catalog; the banners render the graph the store already returns.
- **A cross-endpoint successor mapping**: the mapping uses the serving endpoint's templates only, like ADR 0038's move `Location`; trying every document endpoint of the tenant (as the sitemap's `ResourceToDocumentMapper` does for its own purpose) is a possible later refinement.
- **Mapping status-value IRIs or the ordinary property rows**: only the successor link inside the banner is mapped; every other IRI value on the page keeps its raw URI (an addition, not a replacement).
- **The SPARQL query editor page** (`sparql.html`): it does not render through `HtmlView` and describes no single resource, so no banner is wired there.
- **Changes to the events endpoint** (feature 038), **the lifecycle scan** of ADR 0088, and **per-fragment profiles or negotiation** (named open in ADR 0089).
- **Changes to the shared configuration records or the bootstrap**: any new setting would have had to be module-local with documented defaults; this feature needs none.

## User Stories

### Story 1: See the status banner on every description view

**As a** visitor of a domain
**I want** a withdrawn resource to show its status banner on the compact page layout, the dataset description and the SPARQL result pages as well
**So that** the status is visible whichever view I land on

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant whose layout rule selects `description-compact` and a resource whose description carries `owl:deprecated true` and `dct:isReplacedBy <successor>`, when `GET /doc/…` with `Accept: text/html`, then `200` with the compact table and the status banner at the top of `<main>` (before the table), showing the status value and the successor link
- [ ] **AC-1.2** Given the same tenant and a resource without a status triple on the compact layout, then the page renders byte-identical to before phase 3 (the exact byte sequence `<main>\n      <table class="description-compact">` is pinned)
- [ ] **AC-1.3** Given the dataset description without a status triple on the dataset, when `GET /.well-known/void` with `Accept: text/html`, then the page renders byte-identical to before phase 3 (no banner markup, the exact byte sequence `<main>\n      <table>`)
- [ ] **AC-1.4** Given a SPARQL CONSTRUCT result graph that carries a status triple on the service URI, when the result is negotiated as `text/html`, then the result page shows the status banner; given a result graph without one, then the page renders byte-identical to before phase 3

### Story 2: See each withdrawn term's status and successor in a hash-URI document

**As a** consumer of a vocabulary whose terms are dereferenceable through one document
**I want** every withdrawn term to show its status and its successor next to its label in the fragments list
**So that** I can see which terms are no longer valid without opening each term's rows

**Acceptance criteria:**

- [ ] **AC-2.1** Given a document endpoint with `describes: document-and-fragments` whose description holds a term with `owl:deprecated true` and `dct:isReplacedBy <successor>`, when the document is rendered as HTML, then the term's entry in the fragments list carries its status value and its successor link, in the default and in the compact template
- [ ] **AC-2.2** Given a term without a status triple, then its entry renders byte-identical to before phase 3 (the exact `<li>` bytes are pinned); given a term with only a successor triple (a moved term), then no per-term banner shows — the successor lives inside the banner only, as on the document page (ADR 0088)
- [ ] **AC-2.3** Given the default mode (`describes: resource`) or a list page, then nothing changes: no fragments block, no per-term banner

### Story 3: Follow the successor link to the successor's document page

**As a** visitor following a successor link
**I want** the link to lead to the successor's document URL
**So that** I land on a page rather than on a bare `id` URI

**Acceptance criteria:**

- [ ] **AC-3.1** Given a withdrawn resource whose successor matches the serving endpoint's resource template, when the HTML page is rendered, then the banner's successor link is the document URL filled into the endpoint's path template (e.g. `…/id/organisatie/44` becomes `…/doc/organisatie/44`), while the successor triple keeps its ordinary row with the raw URI and the RDF answers are unchanged
- [ ] **AC-3.2** Given a successor that does not match the serving endpoint's template (another endpoint's pattern or another host), then the banner keeps the raw successor URI — the same fallback ADR 0038 uses for a move's `Location`
- [ ] **AC-3.3** Given the dataset description or a SPARQL result page (no document endpoint whose templates could map the successor), then the banner keeps the raw successor URI

## Technical Design

- **`HtmlView.of` — two new overloads at the END of the overload chain**; every previous overload keeps its meaning and delegates with `WithdrawnStatus.EMPTY` or a `null` mapper (the insertion-position rule). (i) `(…, renderRules, mapViewerUrlTemplate, geometryPredicates, withdrawnStatus)`: like the map-viewer-link overload but with the banner computed from `withdrawnStatus`; the interactive map stays disabled (`new MapSettings(template, predicates, null, null, false)`), exactly as before. The dataset description and the SPARQL CONSTRUCT/DESCRIBE result pages call it with `tenant.withdrawnStatus()`. (ii) `(…, mapSettings, withdrawnStatus, successorDocumentUrl)`: the full overload with a trailing `Function<String, String>` mapper for the successor link; the previous full overload delegates with `null` (raw URI).
- **`HtmlView.statusBanner`** is now package-private and computed for any subject (was: private, root only); the successor link is `successorDocumentUrl.apply(uri)` when a mapper is given and returns non-null, otherwise the raw URI. The banner is `null` when no status triple is present, and the successor shows only inside a banner (a successor triple without a status triple yields no banner) — both rules unchanged from phase 2.
- **`DocumentEndpointHandler.htmlResponse`** passes `this::successorDocumentUrl` to the new full overload; **`successorDocumentUrl`** delegates to `ResourceUriTemplates.documentUrlOf(tenant, endpoint, uri)` — the same mapping a move's `Location` uses (ADR 0038), including its fallback: a URI that matches no template is returned as-is.
- **`DocumentEndpointHandler.fragmentsOf`** returns `List<Map<String, Object>>` and puts a `statusBanner` on every fragment entry, computed with the tenant's settings and the same mapper; the sort stays by URI.
- **`description.html` and `description-compact.html`**: the compact template gains the page-level banner section, flush against `<main>`; both templates render the per-term banner inline as `<span class="fragment-status"> (Status: …; Successor: …)</span>`, flush against the term's own link so a term without a status triple renders byte-identical. The rendered markup stays ASCII, like every rendered template text so far (non-ASCII appears only in prototype-only comments, which never reach the rendered page).
- **No configuration changes**: `TenantConfiguration`, `EndpointConfiguration` and the bootstrap are untouched. The javadoc of `WithdrawnStatus.EMPTY` still names the dataset description and the SPARQL result pages as views that do not wire the feature; refreshing that shared comment is left to central integration.

## Test Strategy

- **`WithdrawnPhase3IntegrationTest`** (REST adapter, MockMvc, the real `GetResourceService` on a stub repository that mirrors the query-catalog contract of the all-fragments mode, plus a stub `QueryPort` for the SPARQL endpoint; one tenant with the shipped default withdrawn-status settings, two document endpoints — default and all-fragments mode — a SPARQL endpoint, and layout rules selecting the compact template): 10 tests — the compact banner with the mapped successor link and the byte-identical compact page; the byte-identical dataset description; the SPARQL result page with and without a status triple on the service URI (banner with the raw successor URI, byte-identical without); the per-term status and successor in a default and a compact hash-URI document (exactly the two withdrawn terms, the moved term without a banner, the mapped in-document successor and the no-template fallback); the byte-identical fragments block (exact `<li>` bytes); the mapped successor document URL on the default page with the raw URI kept in the ordinary row; and the no-template fallback on a document page.
- **`HtmlViewStatusBannerTest`** (view level): 5 tests pinning the new map-viewer-link overload (banner computed with the tenant's settings, `null` with `EMPTY` and on the previous overload), the full overload's mapper (mapped link, `null`-mapper and null-returning mapper keep the raw URI), and the per-subject banner used by the fragments block (including the moved-term rule).
- **The existing feature 060/061 tests stay green unchanged** (`WithdrawnResourcesIntegrationTest`, `HashUriFragmentsIntegrationTest`), as do the page-layout, SPARQL, meta-ops and move/removal tests: the raw successor URI still appears in the ordinary property rows, so the phase 2 assertions hold.
- **Module build**: `mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest -am` — BUILD SUCCESS, 361 tests (346 before this feature, plus the 15 new ones).
