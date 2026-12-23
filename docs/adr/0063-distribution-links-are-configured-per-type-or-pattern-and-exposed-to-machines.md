# 0063. Distribution links are configured per type or pattern and exposed to machines

- **Status:** Accepted (implemented in feature 036, branch `feature/036-distribution-links`)
- **Date:** 2026-12-23

## Context

FR-HTML-13 wants a subject page to link to the thing in the other forms in which it is published — its feature in an OGC API Features collection or WFS layer, a map viewer centred on it — configured per kind of resource, as templates filled from the URI, each with its media type where it has one. ADR 0019 decision 4 already reserves the machine-readable side: where such a link has a media type, it is also given as `<link rel="alternate" type="…">` and as a `Link` header. Users who arrive from a map viewer through the thing's URI must be able to go back the same way (ADR 0007). Hard-coding the links would make every deployment edit the handler; deriving them from the description graph would confuse the thing's own properties with the way it is published elsewhere.

## Decision

- A tenant configures **`distributions`**: a list of rules, each with a **`label`**, a **`url-template`** whose `{uri}` placeholder is filled with the described resource's URI **as-is** (so the template may use it in a path as well as in a query parameter, as the map viewer of ADR 0059 does), an optional **`media-type`**, and exactly one selector — **`type`** (a full IRI or a prefixed name expanded with the tenant's prefix map, matched against the resource's `rdf:type`s) or **`pattern`** (a Java regex matched against the entire resource URI). The group record is **appended as ONE component at the END** of `TenantConfiguration` and `TenantProperties`, per the insertion-position rule of features 027–033.
- On the HTML document page **every matching rule applies, in configuration order** — unlike the layout rules of ADR 0055, where the first match wins alone, because a thing can have several distributions. The matches render as a server-written **'Also available as'** section; a rule whose type's prefix is not configured matches nothing, a misconfiguration the page must not fail on.
- A matching rule **with a `media-type`** also produces a **`<link rel="alternate">`** in the page's head and a **`Link` header with `rel="alternate"` on the HTML response**, so machines follow a thing from SPieGeL to its other forms as ADR 0019 decision 4 intends. Phase 1 puts the header on the HTML response only, where the `<link>` lives; the RDF representations keep their format alternates unchanged. A rule without a media type only shows in the visible section.
- An invalid rule (no label or url-template, both or neither of type and pattern, an invalid regex) fails the boot at the mapping in the bootstrap, like the layout rules of ADR 0055. List pages and RDF answers are unaffected; a tenant without rules renders exactly as before.

## Consequences

- A thing's other distributions are configuration, not code and not data: a new rule appears at the next boot, and nothing is fetched from the web while a request is handled (NFR-SEC-06).
- Humans and machines get the same links from the same matches: the visible section, the `<link rel="alternate">` and the `Link` header can never disagree, because one matcher feeds all three.
- The `{uri}` placeholder is filled as-is, not URL-encoded: a template that takes the URI as a query parameter must expect it unencoded, as with the map viewer's `{uri}`; a later phase can add an encoded variant if a template needs one.
