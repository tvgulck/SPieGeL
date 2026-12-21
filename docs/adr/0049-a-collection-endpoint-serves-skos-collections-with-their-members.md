# 0049. A collection endpoint serves a SKOS collection with its members: the description graph plus a `hydra:Collection` at the request URI in RDF, a label-and-members page in HTML

- **Status:** Accepted (implemented in feature 022, branch `feature/022-collection-endpoint`)
- **Date:** 2026-12-20

## Context

FR-HTML-05 wants users to explore beyond one resource, among other things *the members of a collection*. A SKOS collection's members are `skos:member` triples in its description, so a collection was reachable as an ordinary document (feature 002) — but no endpoint kind presented it *as a collection*. The paged lists of ADR 0015 page large properties on the document URIs; they answer `?_property=…` requests, not a collection's own URL. `EndpointProperties.Kind` has reserved `COLLECTION` since ADR 0031 (decision 2), waiting for this feature.

## Decision

- A new endpoint kind **`collection`**, **configured like a `document` endpoint**: a path template and a resource template, with the same validator rules (resource template required, its variables declared by the path, `describes`, profiles). It is not part of the default endpoint set (ADR 0031, decision 13).
- `CollectionEndpointHandler` follows the document endpoint's pattern throughout: the resource URI is resolved with the shared `ResourceUriTemplates` arithmetic (extracted from `DocumentEndpointHandler`), the description graph is fetched through the `GetResourceUseCase` and served from the `DescriptionCache` with the `EntityTags` of ADR 0020, content/profile/language negotiation is the same, and a recorded move answers 301 (mapped back through the endpoint's templates) and a recorded removal 410 with a tombstone for a public caller, 404 otherwise.
- **In RDF** the answer is the description graph — `skos:member` triples included — plus `<request URI> a hydra:Collection` with one `hydra:member` per `skos:member` object (`HydraListPage.addCollection`), and `foaf:primaryTopic`/`foaf:page` between the request URI and the collection (FR-URI-07). There is **no paging**: a member list that outgrows a description is paged through the document endpoint's ADR 0015 lists. Because the graph holds a `hydra:Collection`, the JSON-LD variants use the fixed Hydra context (ADR 0015, decision 10).
- **As HTML** the answer is an own `collection.html` page: the collection's label as the title and the members as links, each shown by its label chosen by the tenant's language priority (FR-HTML-10), like a document page; the page language is negotiated per FR-HTML-12 and the page carries the machine-readable extras of ADR 0044.
- The `TenantFilter` takes a format suffix off a `collection` endpoint's URLs too, so `.ttl`/`.jsonld`/… work as on a document.

## Consequences

- A SKOS collection gets a first-class URL that serves humans and machines from one cached graph: members are links to their own URIs, which redirect to their document pages (FR-URI-02).
- The description queries decide what a collection page shows (FR-RA-06): member labels must be fetched by the description, as on a document page.
- Open follow-ups, outside this feature: paging and searching very large member lists (ADR 0015 lists with `skos:member` declared large, FR-SRCH-01), links to configured collection endpoints on the front page, and the remaining parts of FR-HTML-05 (incoming relations, thesaurus hierarchy, catalogue structure).
