# Feature 036: Links to other distributions of the same thing (FR-HTML-13)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/036-distribution-links` (feature 036)

---

## Problem Statement

FR-HTML-13: a subject page can link to the thing in other forms in which it is published, for example its feature in an OGC API Features collection or WFS layer, or a map viewer centred on it. The links are configured per kind of resource, as templates filled from the URI, each with its media type where it has one. A link with a media type, such as `application/geo+json`, is also given to machines as `<link rel="alternate">` and as a `Link` header (ADR 0019, decision 4). Until now a thing's other distributions had no way onto its SPieGeL page: they were neither part of the description graph nor configurable.

## Goals

- A tenant setting **`distributions`**: a list of distribution rules, each with a **`label`**, a **`url-template`** with the `{uri}` placeholder (filled with the described resource's URI as-is, so the template may use it in a path as well as in a query parameter), an optional **`media-type`**, and exactly one selector — **`type`** (a full IRI or a prefixed name expanded with the tenant's prefix map, matched against the `rdf:type`s of the described resource) or **`pattern`** (a Java regex that must match the entire resource URI).
- On the HTML **document page** of a resource, **every matching rule applies**, in configuration order — unlike the layout rules of feature 028, the first match does not win alone. The matches render as a server-written **'Also available as'** section, so the links show without JavaScript.
- A matching rule **with a `media-type`** also produces a **`<link rel="alternate" type="…" href="…">`** in the page's `<head>` and a **`Link` header with `rel="alternate"`** on the HTML response, so machines find the distribution too (ADR 0019, decision 4). A rule without a media type only shows in the visible section.
- A resource that matches no rule shows nothing; a tenant without rules keeps its pages exactly as they were. List pages and RDF answers are unchanged.
- An invalid rule (no `label` or `url-template`, both or neither of `type` and `pattern`, an invalid regex) **fails the boot** at the mapping in the bootstrap, like the layout rules of feature 028. A rule whose type's prefix is not configured matches nothing — a misconfiguration the page must not fail on.

## Non-Goals

- Filling the template from the data (FR-HTML-13 mentions "the URI's variables or from the data"): phase 1 fills only `{uri}` with the resource URI, as the map viewer of feature 032 does.
- The `Link` header on the RDF representations: ADR 0019 decision 4 words it "on every format"; phase 1 puts it on the HTML response only, where the `<link rel="alternate">` lives. The RDF variants keep their format alternates unchanged.
- Distribution links on list pages, the front page, the dataset description page or the portal: only the HTML document page of a single resource.
- Discovering distributions from the data or from the web: the rules are configuration, so a new rule appears at the next boot; nothing is fetched (NFR-SEC-06).

## User Stories

### Story 1: Go from the thing to its other distributions

**As a** visitor of a subject page
**I want** links to the thing's other distributions, such as its feature in an OGC API Features collection or a map viewer centred on it
**So that** I can go back the way I came when I arrived from a map viewer through the thing's URI (ADR 0007)

**Acceptance criteria:**

- [ ] **AC-1.1** Given a distribution rule with `type` `ex:Feature` and `url-template` `https://api.example.org/features?uri={uri}`, when `GET /doc/…` as HTML of a resource typed `ex:Feature`, then the page shows an 'Also available as' section with the rule's `label` linking to the template filled with the resource URI
- [ ] **AC-1.2** Given a rule with a `pattern` matching the resource URI, when the page renders, then that rule's link shows too — every matching rule applies, in configuration order
- [ ] **AC-1.3** When a matching rule has a `media-type`, then the page's `<head>` carries `<link rel="alternate" type="…" href="…">` and the HTML response carries a `Link` header with `rel="alternate"` for it; a matching rule without a `media-type` produces neither
- [ ] **AC-1.4** When no rule matches the resource, then the page shows no 'Also available as' section and no distribution alternate, exactly as before

## Technical Design

- `TenantConfiguration.Distributions` (a group record holding `List<DistributionRule>`) and `TenantConfiguration.DistributionRule(label, urlTemplate, mediaType, type, pattern)` are **appended as ONE component at the END** of `TenantConfiguration` (after `portalEntries`); `TenantProperties.DistributionsProperties` / `DistributionRuleProperties` likewise at the end of `TenantProperties` — the insertion-position rule of features 027–033, so every existing positional argument keeps its meaning. `Distributions.EMPTY` when the tenant configures none; the rule's compact constructor validates it (label and url-template present, exactly one of type/pattern, a valid regex).
- `ApplicationConfig.distributionsOf(tenant)` maps the properties to the web adapter's type; an invalid rule fails the boot there.
- New `DistributionLinks.matching(distributions, model, rootUri, prefixes)` (web adapter, modelled on `PageLayouts`): evaluates every rule against the description graph — `type` against the `rdf:type`s of the root resource, `pattern` against the entire resource URI — and returns one `{label, url, mediaType}` entry per match, in configuration order, the `url` being the template with `{uri}` replaced by the resource URI as-is.
- `DocumentEndpointHandler.htmlResponse` puts the matches in the view as `distributions` (empty on list pages), passes the matches with a media type to `HtmlEmbed.enrich(…)` as extra alternates (a new overload; the existing signature delegates), and appends a `Link` header `<url>; rel="alternate"; type="…"` per such match to the HTML response.
- `description.html` renders the 'Also available as' section from `distributions`; the head's existing `alternates` loop renders the extra `<link rel="alternate">` entries. `HtmlView.of` declares the `distributions` key empty so every template can rely on it.

## Test Strategy

- `DistributionLinksIntegrationTest` (modelled on `HtmlRenderingIntegrationTest` and `MapsIntegrationTest`): a resource of a configured type shows the distribution link in the body, the alternate link in `<head>` and the `Link` header; the rule without a media type shows only in the body; a non-matching resource shows nothing in body and headers; `{uri}` is filled with the resource URI.
