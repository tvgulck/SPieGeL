# 0052. The data version is configured tenant metadata and flows into the dataset description (pav:version/pav:createdOn), the sitemap lastmod and the entity tag

- **Status:** Accepted (implemented in feature 025, branch `001-dereference-resource-as-rdf`)
- **Date:** 2026-12-21

## Context

FR-META-01 requires the dataset description to carry the version of the data (`pav:version` and its release date); FR-HTML-16 requires the sitemap's `lastmod` to be the release date. Feature 006 built the dataset description from fixed configuration facts; feature 018 built the sitemap with the compute date as `lastmod`. A version derived from the store would be costly and is not yet available.

## Decision

- The version and release date are **configured tenant metadata** (`version`, `release-date` next to the other dataset facts), mapped into `TenantConfiguration.DatasetMetadata`.
- The description publishes them as **`pav:version`** (plain literal) and **`pav:createdOn`** (`xsd:date`) in the PAV namespace — chosen over `dct:issued` because the requirement names PAV explicitly.
- The sitemap's `lastmod` is the release date when configured, else the compute date; the description's weak ETag hashes the version and release date along with the content, so a new version invalidates caches.

## Consequences

- Harvesters and clients can cite and cache a specific data version; a release is a configuration change.
- Deriving the version from the data itself (a version graph or triple counts) remains an open later step; until then the configured value is the single source of truth.
