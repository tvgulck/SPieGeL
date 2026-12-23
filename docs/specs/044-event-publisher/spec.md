# Feature 044: Outbound event publisher for detected moves and removals (FR-ES-01 phase 1, write side)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/044-event-publisher` (feature 044)

---

## Problem Statement

FR-ES-01 phase 1 (feature 029, ADR 0056) made event streams **discoverable** and phase 2 (feature 038, ADR 0065) made SPieGeL **serve** a domain's recent events, read from the store with a configured query. Both read **data the data owner maintains** (FR-URI-11, ADR 0023). But SPieGeL itself **detects** moves and removals while answering requests — feature 011's `checkLifecycle` in `GetResourceService` answers a `dct:isReplacedBy`/`owl:sameAs` triple with `301` and a `spiegel:removed` tombstone with `410` — and that detection was invisible outside the single answer. A domain that wants its consumers notified the moment a resource moves or is removed (an inbox, a harvesting chain, a cache invalidator) had no seam to hook into. Phase 1 of the write side adds that seam: an outbound port the core publishes through, a no-op default, and an optional HTTP POST implementation to a configured inbox.

## Goals

- A new **outbound port `EventPublisher`** in the application module (`port/out`): one method `publish(Event)`, where the `Event` carries the **tenant id**, the **resource URI**, the **event type** (`"move"` or `"removal"` — the same literals as the `?type` values of the feature 038 event stream query) and the type's own field (`targetUri` for a move, `removedAt` for a removal).
- **`GetResourceService` publishes on detection**: `checkLifecycle` publishes the detected event through the port **before** throwing `MovedException`/`RemovedException`. The detection logic is unchanged; the hook is one call per lifecycle marker.
- **Publishing is best-effort and never throws** (the port's contract): a failing event stream can never break the `301`/`410` answer that detected the event.
- A **no-op default `NoOpEventPublisher`** publishes nothing; every existing `GetResourceService` constructor defaults to it, so a deployment that configures nothing behaves exactly as before.
- An optional **`HttpEventPublisher`** POSTs each event to a configured inbox URL as a **small JSON document** — `{"type":"move","resource":…,"tenant":…,"target":…}` or `{"type":"removal",…,"removedAt":…}`, absent fields omitted — using only the **JDK `java.net.http.HttpClient`** (no new dependencies), with a bounded connect and request time-out; the inbox's response is ignored.
- The tenant configures it with one new setting **`event-publishing`** (`enabled`, `inbox-url`), appended as ONE group record at the END of `TenantConfiguration`/`TenantProperties`; an enabled publishing without an inbox URL fails the boot. The bootstrap wires one HTTP publisher per enabled tenant, routed on the event's tenant id; every other tenant publishes nothing.

## Non-Goals

- **Writing to the store**: SPieGeL never writes data (ADR 0026); the port only announces what the core detected in the data.
- **New event types** (new versions, additions): phase 1 publishes only what `checkLifecycle` detects today — moves and removals.
- **Guaranteed delivery**: no retries, queue, batching or persistence; the post is synchronous and best-effort. A later phase may add these behind the same port.
- **Authentication towards the inbox** and inbox response handling: the POST is a plain JSON document; the response is ignored.
- Changes to the `/events` endpoint (feature 038), the dataset description (feature 029) or the 301/410 answers (feature 011).

## User Stories

### Story 1: Notify the domain's inbox when a resource moves

**As a** publisher of the domain
**I want** SPieGeL to POST an event to my inbox when it detects a move
**So that** my consumers learn about the new URI without polling

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `event-publishing.enabled: true` and an `inbox-url`, when a description carries a `dct:isReplacedBy` (or `owl:sameAs`) triple for the requested resource, then one event is published with type `"move"`, the resource's URI, the tenant id and the target URI, before the `301` is answered
- [ ] **AC-1.2** When the inbox is unreachable or answers an error, then the `301` is still answered and no exception propagates

### Story 2: Notify the domain's inbox when a resource is removed

**As a** publisher of the domain
**I want** SPieGeL to POST an event to my inbox when it detects a removal
**So that** my consumers can drop the resource

**Acceptance criteria:**

- [ ] **AC-2.1** Given a tenant with event publishing enabled, when a description carries a `spiegel:removed` tombstone, then one event is published with type `"removal"`, the resource's URI, the tenant id and the tombstone's timestamp (`removedAt`), before the `410` is answered

### Story 3: Keep every other deployment unchanged

**As an** operator of a deployment without event publishing
**I want** nothing to be published and nothing to change
**So that** my domain behaves exactly as before

**Acceptance criteria:**

- [ ] **AC-3.1** When the tenant configures no `event-publishing`, then the no-op publisher is used and no event leaves the deployment
- [ ] **AC-3.2** When an ordinary description (no lifecycle marker) is served, then nothing is published
- [ ] **AC-3.3** When `event-publishing.enabled` is `true` without an `inbox-url`, then the boot fails at the mapping in the bootstrap

## Technical Design

- **`EventPublisher`** (application, `port/out`): interface with `TYPE_MOVE = "move"`, `TYPE_REMOVAL = "removal"`, the nested `Event(tenantId, resourceUri, type, targetUri, removedAt)` record with the factories `Event.moved(…)` and `Event.removed(…)`, and `void publish(Event event)`. The javadoc states the never-throws contract.
- **`NoOpEventPublisher`** (application, `port/out`): the no-op default implementation.
- **`GetResourceService`**: new field `eventPublisher`; new canonical constructor `(ResourceRepository, DescriptionCeiling, EventPublisher)`; the three existing constructors delegate with `new NoOpEventPublisher()`. `checkLifecycle` becomes an instance method and publishes `Event.moved(tenantIdOf(resource), resourceUri, target)` / `Event.removed(tenantIdOf(resource), resourceUri, removedAt)` immediately before throwing.
- **`HttpEventPublisher`** (bootstrap, `be.vlaanderen.omgeving.spiegel.events`, next to the other infrastructure adapters such as `InMemoryDescriptionCache`): POSTs `HttpEventPublisher.toJson(event)` with `Content-Type: application/json` through a JDK `HttpClient` with 5-second connect and request time-outs; catches `InterruptedException` (restores the interrupt flag) and `IOException`/`RuntimeException` (swallowed — best-effort). `toJson` omits absent fields and escapes quotes, backslashes and control characters.
- **`TenantConfiguration.EventPublishing(enabled, inboxUrl)`** — one group record **appended as ONE component at the END** (after `searchSettings` of feature 035), with `EventPublishing.DEFAULT` (disabled) and a compact constructor that refuses `enabled` without an `inboxUrl`; `TenantProperties.EventPublishingProperties(Boolean enabled, URI inboxUrl)` likewise at the end of `TenantProperties`. All canonical-constructor call sites repo-wide gained one trailing argument (42 sites swept).
- **`ApplicationConfig`**: `eventPublishingOf(tenant)` maps the properties to the web adapter's type (an enabled publishing without an inbox URL fails the boot there); the `eventPublisher()` bean builds one `HttpEventPublisher` per tenant whose `event-publishing` is enabled with an `inbox-url` and returns a router on the event's tenant id that falls back to the no-op; `getResourceUseCase` takes the `EventPublisher` and passes it to `GetResourceService`.
- A **commented `application.yml` example** ships the tenant setting.

## Test Strategy

- `GetResourceServiceEventPublishingTest` (application module): a stub `EventPublisher` records its calls; a recorded move publishes exactly one `Event` with type `"move"`, the resource URI, the tenant id and the target URI before `MovedException` is thrown; a recorded removal publishes type `"removal"` with `removedAt` before `RemovedException`; an ordinary description publishes nothing; the no-op default publishes nothing and a service without a publisher behaves as before.
- `HttpEventPublisherTest` (bootstrap module, JDK `com.sun.net.httpserver.HttpServer` on an ephemeral loopback port): a move is POSTed as the exact JSON document with `Content-Type: application/json`; a removal carries `removedAt` and no `target`; absent fields are omitted; quotes, backslashes and control characters are escaped; an inbox that answers 500 and an unreachable inbox never throw.
