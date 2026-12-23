# 0071. Detected moves and removals are published through an outbound event-publisher port, with an optional HTTP POST to a configured inbox

- **Status:** Accepted (implemented in feature 044, branch `feature/044-event-publisher`)
- **Date:** 2026-12-23

## Context

FR-ES-01 wants a domain's event stream to announce what changed: moves, removals, new versions. The read side already exists — feature 029 made event streams discoverable in the dataset description (ADR 0056) and feature 038 serves the domain's recent events from a configured query (ADR 0065) — but both read **data the data owner maintains in the store** (FR-URI-11, ADR 0023). SPieGeL itself detects moves and removals while answering requests (feature 011: `checkLifecycle` in `GetResourceService` throws `MovedException`/`RemovedException` on a `dct:isReplacedBy`/`owl:sameAs` or `spiegel:removed` triple), yet that detection stayed invisible outside the single 301/410 answer. A domain that wants its consumers notified — an inbox, a harvesting chain, a cache invalidator — had no seam to hook into. The write side must not write to the store (SPieGeL never writes data, ADR 0026) and must never break the 301/410 answer that detected the event.

## Decision

- A new **outbound port `EventPublisher`** (application module, `port/out`) with one method `publish(Event)`. The `Event` record carries the **tenant id**, the **resource URI**, the **event type** (`"move"` or `"removal"` — the same literals as the `?type` values of the feature 038 event stream query, so the write side and the read side of FR-ES-01 speak one vocabulary) and the type's own field (`targetUri` for a move, `removedAt` for a removal).
- **`GetResourceService` publishes before it answers**: `checkLifecycle` publishes the detected event through the port and then throws `MovedException`/`RemovedException` as before. The detection logic itself is unchanged; the hook is one call per lifecycle marker. Publishing is **best-effort and never throws** — the port's contract — so a failing event stream can never turn a 301/410 into a 500.
- The **no-op default `NoOpEventPublisher`** (application module) publishes nothing; every existing constructor of `GetResourceService` defaults to it, so a deployment that configures nothing behaves exactly as before feature 044.
- An optional **`HttpEventPublisher`** (bootstrap module, next to the other infrastructure adapters such as `InMemoryDescriptionCache`) POSTs each event to a configured inbox URL as a **small JSON document** — `{"type":"move","resource":…,"tenant":…,"target":…}` or `{"type":"removal",…,"removedAt":…}`, absent fields omitted — using only the **JDK `java.net.http.HttpClient`** (no new dependencies), with a bounded connect and request time-out. The inbox's response is ignored; a later phase may queue or batch the posts.
- The tenant configures it with one new setting **`event-publishing`** (`enabled`, `inbox-url`): the group record `EventPublishing`/`EventPublishingProperties` is **appended as ONE component at the END** of `TenantConfiguration`/`TenantProperties` (after `searchSettings` of feature 035), per the insertion-position rule of features 027–038; all canonical-constructor call sites repo-wide gained one trailing argument. An enabled publishing without an inbox URL fails the boot at the mapping in the bootstrap, like an invalid layout rule.
- The bootstrap wires **one `HttpEventPublisher` per tenant** whose `event-publishing` is enabled with an `inbox-url`, behind a single `EventPublisher` bean that routes on the event's tenant id; every other tenant gets the no-op, so one tenant's inbox never receives another tenant's events. The bean feeds the `GetResourceService` behind `GetResourceUseCase`.

## Consequences

- A domain can notify its consumers the moment SPieGeL detects a move or removal, without SPieGeL writing to the store and without changing the 301/410 answers; the events it publishes carry the same type literals the `/events` endpoint (feature 038) reads from the store, so pushed and polled streams agree.
- The seam stays replaceable: the core knows only `EventPublisher`, so a later phase can add a queued, batched or LDES-flavoured publisher — or a non-HTTP inbox — without touching the detection logic.
- Publishing is synchronous in phase 1: a slow inbox delays the detecting answer by at most the bounded time-out, never breaks it. A deployment with a slow inbox should watch this, and a later phase may make the post asynchronous.
- The event carries the tenant id and the resource URI, never caller data: nothing personal flows to the inbox (ADR 0018), and the inbox URL is operator-configured, not caller-influenced.
- Phase 1 publishes only what `checkLifecycle` detects (moves, removals); new versions and other event types are deliberate non-goals until the data model records them.
