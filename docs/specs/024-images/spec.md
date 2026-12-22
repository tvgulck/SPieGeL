# Feature 024: Images on HTML pages (FR-HTML-14)

**Status:** Draft
**Created:** 2026-12-21
**Branch:** `feature/024-images` (feature 024)

---

## Problem Statement

FR-HTML-14: when a value is a picture (for example `foaf:depiction`, `schema:image` or `foaf:img`), the page shows the image, not only a link. Until now the HTML pages (feature 005) rendered every IRI value as a link with its label as text — a reader saw "depiction: https://images.example.org/photo42.jpg" instead of the picture, and a page could not show images served from another host because the Content-Security-Policy had no `img-src` directive.

## Goals

- A value whose predicate is one of the tenant's **image properties** (new tenant setting `image-properties`, prefixed names, default `foaf:depiction`, `schema:image`, `foaf:img`) renders as an **`<img>` element written on the server**, so the image shows without JavaScript (NFR-UI-04). The image remains a resource with its own URI, like any other value (FR-HTML-10): the `<img>` is wrapped in a link to that URI.
- The **`src`** is the image URI itself, or a **rendition URL** built from the tenant-configured URL template `image-url-template` with the `{uri}` placeholder replaced by the URL-encoded image URI (for example a thumbnail service); a thumbnail then links to the full image.
- The **`alt` text** comes from the image's label (`rdfs:label`, `skos:prefLabel`, `dct:title`, by the tenant's language priority) when present in the graph, then its description (`dct:description`, `rdfs:comment`), else the image URI.
- The hosts that serve images are part of the tenant configuration (**`image-hosts`**, list of host names) and are added to the page's Content-Security-Policy as **`img-src 'self'` plus the configured hosts** (NFR-UI-03); `default-src 'self'` and `script-src 'unsafe-inline'` stay as they are.
- The config is wired through `TenantProperties` → `ApplicationConfig` → `TenantConfiguration`, and `image-properties` entries are validated as prefixed names (they must contain `:`).

## Non-Goals

- Images inside nested blank-node rows: the nested block renders text only.
- Images on the collection, front, portal and `/sparql` editor pages: those templates render no property rows. The dataset description page (`/.well-known/void`) and the CONSTRUCT/DESCRIBE result pages of `/sparql` do render rows and are wired like the document page.
- Fetching or proxying the image bytes: SPieGeL only writes the `<img>`; the image host serves the bytes.
- Choosing the rendition per image or per viewport: one template per tenant.

## User Stories

### Story 1: See the picture on a subject page

**As a** reader of a document page
**I want** the values of the tenant's image properties shown as images
**So that** I see the picture instead of a link

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant declaring `foaf:depiction` in `image-properties` (with the `foaf` prefix configured) and a description with `foaf:depiction` → `https://images.example.org/photo42.jpg`, whose image resource has `rdfs:label` "Foto van Organisatie 42" When a client requests `GET /doc/organisatie/42` with `Accept: text/html` Then the page contains `<a href="https://images.example.org/photo42.jpg"><img src="https://images.example.org/photo42.jpg" alt="Foto van Organisatie 42"></a>`
- [ ] **AC-1.2** When the image resource has no label but a `dct:description` Then the alt text is that description; when it has neither, the alt text is the image URI
- [ ] **AC-1.3** When the value's predicate is not an image property Then the value still renders as a link with its label, and no `<img>` appears for it

### Story 2: Show a rendition from a thumbnail service

**As a** tenant
**I want** to configure a rendition URL template on the image's URI
**So that** the page shows a thumbnail that links to the full image

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant with `image-url-template: https://thumbs.example.org/thumb?src={uri}` When the page renders an image with URI `https://images.example.org/photo42.jpg` Then the `<img>` src is `https://thumbs.example.org/thumb?src=https%3A%2F%2Fimages.example.org%2Fphoto42.jpg` (the `{uri}` placeholder replaced by the URL-encoded image URI) and the surrounding link still points at the image URI

### Story 3: Allow the image hosts in the Content Security Policy

**As a** tenant whose images are served from another host
**I want** those hosts allowed in the page's CSP
**So that** the browser does not block the images

**Acceptance criteria:**

- [ ] **AC-3.1** Given a tenant with `image-hosts: [images.example.org]` When a client requests a description page as HTML Then the `Content-Security-Policy` header is `default-src 'self'; script-src 'unsafe-inline'; img-src 'self' images.example.org`
- [ ] **AC-3.2** When the tenant configures no image hosts Then the header is `default-src 'self'; script-src 'unsafe-inline'; img-src 'self'`

## Technical Design

- `TenantProperties` (bootstrap) gains `imageProperties`, `imageUrlTemplate`, `imageHosts` — **appended after `sitemapQueries`**, like `TenantConfiguration`, so every existing positional argument keeps its meaning (the lesson of the 021/022/023 semantic merge conflict). `ApplicationConfig` maps them; empty `image-properties` maps to `TenantConfiguration.DEFAULT_IMAGE_PROPERTIES` (`foaf:depiction`, `schema:image`, `foaf:img`), like the front-page blocks. `ConfigurationValidator` refuses `image-properties` entries without `:`.
- `HtmlView.of(…)` gains an overload taking `imageProperties`, `imageUrlTemplate` and the tenant's `prefixes`. The prefixed names are expanded with the prefix map (a property whose prefix is not configured matches nothing — a misconfiguration the page must not fail on, as in `InverseRelations`). A URI value whose predicate matches gets `image` (the rendition URL) and `alt` next to its `link`; `renditionUrl` replaces `{uri}` with the URL-encoded image URI, and `altOf` falls back label → description → image URI. The label/description lookup shares the language-priority helper `bestLiteral` with `labelOf`.
- `description.html` renders `<a th:href="${value.link}"><img th:src="${value.image}" th:alt="${value.alt}"></a>` when `value.image` is set; every view key is always present (SpEL map access fails on absent keys).
- New `ContentSecurityPolicy.of(tenant)` builds `default-src 'self'; script-src 'unsafe-inline'; img-src 'self'` plus the configured hosts; used by `DocumentEndpointHandler`, `DatasetDescriptionHandler` and the CONSTRUCT/DESCRIBE HTML branch of `SparqlEndpointHandler` — the three handlers that render the `description` template.
- RDF responses are unchanged: the image triple stays a plain triple in every format.

## Test Strategy

- `ImageRenderingIntegrationTest` (two tenants, matched by host, one without and one with a rendition template): `<img>` with the image URI as src and the label as alt, wrapped in the link to the image URI; alt falling back to description and then to the image URI; the CSP header with the configured image host; a non-image property still rendering as a link; the rendition template applied with the URL-encoded `{uri}`.
- `ConfigurationValidatorTest`: an `image-properties` entry without `:` is refused (FR-HTML-14); the new settings default to empty.
- The exact-CSP assertions of `HtmlRenderingIntegrationTest` and `MachineReadableHtmlIntegrationTest` are updated to include `img-src 'self'`.
