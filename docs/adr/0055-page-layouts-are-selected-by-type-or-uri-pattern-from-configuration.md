# 0055. Page layouts are selected by type or URI pattern from configuration

- **Status:** Accepted (implemented in feature 028, branch `feature/028-page-layouts`)
- **Date:** 2026-12-22

## Context

FR-HTML-03 requires that a domain can give a kind of resource, or a URI pattern, its own page layout. Feature 005 rendered every HTML document page with the one `description` template (ADR 0027), so all resources of a domain looked the same and a tenant could not vary the layout per kind of resource without forking SPieGeL's templates.

## Decision

1. **A tenant declares layout rules.** A new tenant setting `layouts` holds a list of rules, each with a `template` (a Thymeleaf template name) and exactly one selector: a `type` (a full IRI or a prefixed name, matched against the `rdf:type`s of the described resource) or a `pattern` (a Java regex matched against the entire resource URI). An invalid rule — no template, both or neither selector, an invalid regex — fails the boot; a rule whose type's prefix is not configured matches nothing, a misconfiguration the page must not fail on, as with the image properties of [ADR 0051](0051-images-are-rendered-server-side-with-configured-renditions-and-csp-hosts.md).
2. **The first matching rule wins; no match keeps the default.** `PageLayouts.selectTemplate(…)` evaluates the rules in configuration order against the cached description graph (the `rdf:type`s of the root resource) and the resource URI, and `DocumentEndpointHandler.htmlResponse` renders the selected template instead of the fixed `description`. When no rule matches — or the tenant configures no rules — the default `description` template renders the page, exactly as before. List pages (ADR 0015) keep the default template. The template view is unchanged, so every template sees the same model; RDF responses are unchanged.
3. **One alternative template ships as an example.** `description-compact.html` is a variant of `description.html` with a compact table (values inline, comma-separated) and the same machine-readable head (ADR 0044, ADR 0048); its marker is the class `description-compact` on the table. Tenants can add their own templates to the classpath and refer to them by name.
4. **The new setting is appended to the configuration records.** `layouts` goes **after `labelSources`** (which feature 027 appended after `imageHosts`) in both `TenantProperties` and `TenantConfiguration` as ONE group record (`LayoutsProperties` / `Layouts` with its rules), not among the earlier components: this record grew by appending, and inserting a component in the middle is what caused the semantic merge conflict of features 021/022/023 — appended components keep every existing positional argument meaningful and make parallel-branch conflicts textual instead of silent. Every canonical-constructor call site gained one trailing argument; when feature 027 landed first, the rebase resolved the both-appended-at-the-end conflict as a union, keeping `labelSources` before `layouts`.

## Consequences

- A domain can give a kind of resource or a URI section its own page layout without forking SPieGeL; domains without rules keep their pages byte-for-byte as before.
- The layout is chosen per request from the same cached graph that feeds the RDF formats, so the HTML page and its data can never disagree; the choice adds no query and no cache entry.
- Only the document endpoint selects a template in this feature; the dataset description page and the `/sparql` result pages keep the default template (a possible extension).
- A rule that selects a template that does not exist fails at rendering time, not at boot: template names are not validated against the classpath.

*Amends [ADR 0027](0027-html-rendered-on-the-server.md) (the HTML rendering) and follows the configuration-appending rule of [ADR 0051](0051-images-are-rendered-server-side-with-configured-renditions-and-csp-hosts.md).*
