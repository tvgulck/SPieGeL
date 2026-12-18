# 0034. Negotiate the profile of a description per request: `_profile`, then `Accept-Profile`, then the endpoint's default

- **Status:** Accepted (implemented in feature 007, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-18

## Context

The queries that define a description are configured per profile of a document endpoint (ADR 0032), but the web side served only the `default` profile. FR-CN-03 asks for [W3C Content Negotiation by Profile](https://www.w3.org/TR/dx-prof-conneg/): the client names a profile and the response says which one was used. The request flow (step 7) already sketched the rule; this ADR decides it.

## Decision

- The profile is negotiated per request, in this order: the **`_profile` query parameter** (the bookmarkable URL of a profile, like `_format` for a format) overrides the **`Accept-Profile` header**, whose entries — profile names or URIs with optional quality values — are weighed against the profiles the endpoint offers, best quality first; a URI matches a profile by its last path or fragment segment. When nothing is asked for, or the request names no offered profile, **the endpoint's default profile applies** (ADR 0032, decision 4) — a request for an unknown profile is answered, not refused, so a stale bookmark never breaks.
- The default profile is resolved at bootstrap: `default` for an endpoint without profiles, the single profile when there is one, the configured `default-profile` when there are several (the validator refuses the configuration otherwise, AC-5.11).
- Every `200`/`304` carries **`Content-Profile`** with the chosen profile, and **`Vary: Accept-Profile`** when the header decided it (FR-CN-06); a `_profile` URL needs no `Vary`. The profile takes part in the cache key and thereby in the entity tag (ADR 0020), so profiles of one resource are cached and revalidated separately; the media type stays out of the key.
- The negotiated profile is passed to the use case as the `Profile`, so the SPARQL adapter selects the configured queries of that profile (ADR 0032). List requests (ADR 0015) keep their `list` profile; HTML pages (ADR 0027) are negotiated the same way.

## Consequences

- One endpoint serves several views of the same resource, chosen by the client in one standard way, and a client always learns which view it got.
- Caching stays correct without new machinery: the profile joins the existing cache key and tag.
- An unknown profile degrades to the default instead of an error, which keeps old bookmarks working; the trade-off is that a typo is silent — visible in `Content-Profile`.
- A profile per media type (a lighter HTML profile) and profile discovery documents remain open refinements.
