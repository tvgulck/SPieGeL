# Test traceability note

**Date:** 2026-12-23
**Branch:** `documentation/requirement-test-traceability`, from `001-dereference-resource-as-rdf` (HEAD `af26417`)
**Driver:** the coverage audit against [NFR-Q-02](non-functional.md#quality): several requirements had no test that names their identifier.

## Scope and method

This change touches only `spiegel-model/src/test/**`, `spiegel-application/src/test/**` and this note. It adds **comment/javadoc references only**: no assertion, no test body and no production code was modified (the diff is 39 inserted lines, 0 deleted).

Each of the four in-scope test classes was read against the requirement texts in [functional.md](functional.md) and [non-functional.md](non-functional.md), the feature specs in `docs/specs/` and the referenced ADRs. A requirement identifier was added at a test only where that test's assertions genuinely pin the requirement — no blanket comments and no apparent coverage.

## Added references, with evidence

| Requirement | Test file | Test | Evidence that the test pins the requirement |
|---|---|---|---|
| FR-URI-08, FR-URI-11 | `spiegel-application/…/GetResourceServiceTest.java` | `aRecordedMoveThrowsMovedException` | Feeds a graph whose only triple is `<resource> dct:isReplacedBy <new>` and asserts `MovedException` carrying the new URI. FR-URI-08 requires a moved resource to answer `301` to its new URI; FR-URI-11 requires the move to be **data in the store** (`dct:isReplacedBy`), detected on the already-fetched description without an extra query. `MovedException`'s javadoc and spec 011/ADR 0038 record that the web adapter answers `301`. |
| FR-URI-10, FR-URI-11 | `spiegel-application/…/GetResourceServiceTest.java` | `aRecordedRemovalThrowsRemovedException` | Feeds a graph whose only triple is the `spiegel:removed` tombstone and asserts `RemovedException`. FR-URI-10 requires a deliberately removed description to answer `410 Gone` with a short tombstone; FR-URI-11 records the removal as data. `RemovedException`'s javadoc records the `410` mapping. |
| FR-URI-06, FR-URI-11 | `spiegel-application/…/GetResourceServiceTest.java` | `anEmptyDescriptionWithoutLifecycleIsNotFound` | An empty repository yields `ResourceNotFoundException`. FR-URI-06 requires an unknown resource to answer `404`; FR-URI-11 requires the lifecycle scan to look only when a description comes back empty, so an empty description without a marker is not found. |
| FR-URI-06 | `spiegel-application/…/GetResourceServiceTest.java` | `unknownResourceStillGivesNotFound` | Same `404` rule with a ceiling configured: the not-found answer is unaffected by NFR-OPS-09's cap. |
| NFR-OPS-09 (per-tenant clause) | `spiegel-application/…/GetResourceServiceTest.java` | `perTenantCeilingWinsOverTheSharedDefault` | A `DescriptionCeiling` with a tenant override of 3 caps that tenant's 10-triple description at 3 triples plus the incomplete mark, while the shared default is 100. NFR-OPS-09 requires the maximum to be **configurable per tenant**. |
| NFR-OPS-09 (fallback clause) | `spiegel-application/…/GetResourceServiceTest.java` | `tenantWithoutAnOverrideUsesTheSharedDefault` | A tenant without an override keeps the shared default: its 10-triple description is returned untouched under a default of 100. |
| FR-URI-11 (event clause), FR-ES-01 | `spiegel-application/…/GetResourceServiceEventPublishingTest.java` | `aDetectedMovePublishesAMoveEventBeforeTheMoveIsAnswered` | Asserts exactly one `Event.moved(tenant, resourceUri, targetUri)` published **before** `MovedException` is thrown. FR-URI-11: "A move, withdrawal or removal is also published as an event in the domain's event stream, if it has one (FR-ES-01)." |
| FR-URI-11 (event clause), FR-ES-01 | `spiegel-application/…/GetResourceServiceEventPublishingTest.java` | `aDetectedRemovalPublishesARemovalEventBeforeTheRemovalIsAnswered` | Asserts exactly one `Event.removed(tenant, resourceUri, removedAt)` published before `RemovedException` is thrown; same FR-URI-11 clause. |

## Already precise — verified and deliberately not changed

- `spiegel-model/…/AccessLevelTest.java` — class `@DisplayName("FR-AC-02: access levels form an ordered type")`; all three tests pin FR-AC-02 (ordered type, highest granted level wins, higher level permits lower). **FR-AC-01 was deliberately not added**: the model test pins no authentication (that is the web adapter's `AccessLevelIntegrationTest`, which already names FR-AC-01/02); claiming FR-AC-01 here would over-state the coverage.
- `GetResourceServiceTest` — class javadoc already names NFR-OPS-09 and describes the cut-off/mark/untouched behaviour tested by `descriptionWithinTheCeilingIsReturnedUntouched`, `descriptionOverTheCeilingIsCutOffAndMarkedIncomplete` and `constructorWithoutACeilingUsesTheShippedDefault`; `aWithdrawnResourceWithItsOwnDescriptionKeepsIt` and `aTombstoneOnADescribedResourceDoesNotThrow` already name FR-URI-09; `referringTriplesBlockATombstone` names FR-URI-11 (literal reading, open question 49) and `referringTriplesBlockAMove` names FR-URI-08.
- `GetResourceServiceEventPublishingTest` — class javadoc names FR-ES-01; `aWithdrawnResourceWithItsOwnDescriptionPublishesNothing` names FR-URI-09.
- `CrossSourceSearchServiceTest` — class javadoc names FR-SRCH-02 and describes the merge semantics each test pins; the access-level clause of FR-SRCH-02 is **not** pinned here and is not claimed.

## Deliberately left without an identifier

`anOrdinaryDescriptionPublishesNothing`, `theNoOpDefaultPublishesNothing` and `aServiceWithoutAPublisherBehavesAsBefore` pin feature 044's design (no-op default, best-effort publishing), not a clause of a requirement; adding an ID would be apparent coverage.

## Remaining gaps (honest list)

Method: an exact-match search for each of the 106 requirement identifiers of `functional.md`/`non-functional.md` over **every file under any `src/test/` directory** in the repository at this commit. Result: **56 of 106 identifiers are named in at least one test file; 50 are not.** All 50 lie outside the two modules this change may touch, so they are listed here rather than fixed.

**Functional requirements (the letter of NFR-Q-02) — 28 without a naming test:**
FR-CN-01, FR-CN-04, FR-CN-05, FR-CN-06, FR-CN-07, FR-CN-08, FR-CN-10, FR-DS-01, FR-DS-03, FR-EP-01, FR-EP-02, FR-EP-03, FR-EP-04, FR-EP-05, FR-HTML-01, FR-MT-01, FR-MT-02, FR-RA-01, FR-RA-02, FR-RA-03, FR-RA-04, FR-RA-06, FR-RA-07, FR-SPARQL-02, FR-URI-01, FR-URI-02, FR-URI-05, FR-URI-13.

**Non-functional requirements — 22 without a naming test:**
NFR-OPEN-01, NFR-OPEN-02, NFR-OPS-01, NFR-OPS-06, NFR-OPS-07, NFR-PERF-01, NFR-PERF-04, NFR-PERF-05, NFR-PRIV-01, NFR-PRIV-02, NFR-PRIV-03, NFR-Q-02, NFR-Q-03, NFR-SEC-01, NFR-SEC-02, NFR-SEC-04, NFR-SEC-05, NFR-SEC-06, NFR-SEC-07, NFR-UI-01, NFR-UI-02, NFR-UI-03.

Two honest caveats on this list:

- For several identifiers the gap is **traceability, not coverage**: tests that exercise the behaviour exist but never name the ID. Verified example: the paged-list integration tests in `spiegel-adapter-in-rest` (`InverseRelationsIntegrationTest`, `ListSearchIntegrationTest`, …) never name FR-RA-07. The same pattern is likely for other REST-adapter concerns (content negotiation, endpoint configuration); each case needs the same content review this note applied to the model/application tests.
- For others the capability is **not yet due**: FR-DS-03 has priority W, and FR-URI-05, FR-MT-01, FR-MT-02 and FR-SPARQL-02 are phase 2; NFR-PERF-04/05 are measured targets rather than unit-testable behaviour. NFR-Q-02 and NFR-Q-03 are meta-requirements about this very traceability and the language of the code.

## Test run

Command (Java 21.0.13.1, Homebrew `openjdk@21`):

```
mvn -s /tmp/maven-settings-central.xml test -Dmaven.legacyLocalRepo=true -pl spiegel-model,spiegel-application -am
```

Result: **BUILD SUCCESS** (4.9 s). All tests compiled with `release 21` and passed:

| Module | Test class | Tests | Failures | Errors | Skipped |
|---|---|---|---|---|---|
| spiegel-model | `AccessLevelTest` | 3 | 0 | 0 | 0 |
| spiegel-application | `GetResourceServiceTest` | 13 | 0 | 0 | 0 |
| spiegel-application | `GetResourceServiceEventPublishingTest` | 6 | 0 | 0 | 0 |
| spiegel-application | `CrossSourceSearchServiceTest` | 9 | 0 | 0 | 0 |
| **Total** | | **31** | **0** | **0** | **0** |

Reactor: `SPieGeL` SUCCESS, `SPieGeL :: Model` SUCCESS, `SPieGeL :: Application` SUCCESS.
