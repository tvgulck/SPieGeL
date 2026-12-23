# 0038. A move or removal is data on the resource itself; the document endpoint answers 301 or 410

- **Status:** Accepted (implemented in feature 011, branch `001-dereference-resource-as-rdf`; amended by [ADR 0088](0088-withdrawn-resources.md) on 2026-12-23)
- **Date:** 2026-12-18

## Context

FR-URI-08 wants a moved resource to answer `301` to its new URI; FR-URI-10 wants a deliberately removed one to answer `410` with a tombstone; FR-URI-11 decides where the fact is recorded: a move or removal of a single URI is **data in the store**, a move of a whole pattern is **configuration**. ADR 0016 keeps `301`/`410` out of the problem-details scheme: they are answers about the resource, not errors. Open question 49 worried that a removed resource others still refer to would get a `200` instead of `410`.

## Decision

- A **move** is recorded as `<old> dct:isReplacedBy <new>` (or `owl:sameAs <new>` where both denote the same thing); a **removal** as `<old> <https://w3id.org/spiegel/ns/removed> "timestamp"`. The core (`GetResourceService`) scans the already-fetched description for these predicates — no extra query on ordinary requests (FR-URI-11) — and throws `MovedException`/`RemovedException`. The scan takes precedence over an ordinary description, answering open question 49: a tombstone wins over referring triples.
- The document endpoint answers `301` with `Location` set to the **document URL of the new resource** (the new URI matched against the endpoint's resource template, filled into its path template); the new id URI then leads through the `303` redirect to its doc (FR-URI-02).
- It answers `410` with a short tombstone — the removal triple in the negotiated RDF format, or an HTML page saying what happened — **only to a public caller**; a non-public caller gets the same `404` as a nonexistent resource (FR-URI-06/10). A move is answered to every level.
- An empty description without a recorded fact stays `404`. `301`/`410` are not stored in the description cache.

## Consequences

- Data owners record moves and removals in the data, without a deployment; SPieGeL's HTTP behaviour follows automatically.
- Removal is never disclosed to non-public callers, and a tombstone never carries the old data.
- Withdrawn-but-valid resources (FR-URI-09) keep their `200`; event-stream publication of moves and removals (FR-ES-01) remains a separate feature.

## Amendment (2026-12-23, ADR 0088)

Feature 060 (FR-URI-09, phase 2) reverses the two parts of this decision that deviated from the literal text of FR-URI-11. The scan no longer takes precedence over an ordinary description: it fires only when the description comes back empty apart from the lifecycle markers, so a withdrawn resource that keeps its description keeps its `200` and its `dct:isReplacedBy` reads as a successor. And a tombstone no longer wins over referring triples: triples whose subject is another resource count towards the description and block the marker, so open question 49 is answered by the same rule — a removed resource to which others still refer answers `200` on an endpoint whose configured queries fetch those incoming relations, with no extra query. See [ADR 0088](0088-withdrawn-resources.md) and the spec of feature 060.
