# Feature 062: Asynchronous event delivery with retry (FR-ES-01, phase 2 write side)

**Status:** Draft
**Created:** 2026-12-23
**Branch:** `feature/062-async-event-publisher` (feature 062)

---

## Problem Statement

Feature 044 (ADR 0071) publishes the moves and removals that SPieGeL detects in the data synchronously through `HttpEventPublisher`: the request thread that answers the `301`/`410` POSTs the event to the tenant's inbox inline, with a bounded connect and request time-out. That keeps the answer safe — a failing inbox never breaks it — but a slow or failing inbox still costs the request its latency (up to the bounded time-out), and the event is lost when the post fails: the inbox's answer is ignored, nothing is retried, nothing is metered. A domain whose inbox hiccups silently misses events, and a domain with a slow inbox pays for it on every detected move or removal.

Phase 2 of the write side (FR-URI-11, FR-ES-01) removes both costs with an **optional asynchronous mode**: events are queued and delivered on a background executor, so the request thread never waits for the inbox, and a failed delivery is **retried with a bounded backoff** before the event is dropped — logged and metered, following the metric pattern of the cache refresher (feature 048, ADR 0075). A tenant that configures nothing keeps feature 044's synchronous behaviour exactly.

## Goals

- An optional per-tenant asynchronous mode, configured with three new settings **`async`**, **`max-attempts`** and **`backoff-seconds`**, **appended at the END** of the existing `EventPublishing`/`EventPublishingProperties` group records; **default `async: false` preserves feature 044's synchronous behaviour exactly** (one best-effort attempt on the request thread, the inbox's answer ignored, nothing metered).
- In the asynchronous mode, `publish` only **queues** the event on a **single-threaded background executor per tenant**, so the request thread never waits for the inbox and **one tenant's events are delivered in the order they were detected**.
- **Bounded retry with backoff**: a failed delivery — an unreachable inbox or a non-2xx answer — is retried up to `max-attempts` times in total (the first try counts), with a fixed delay of `backoff-seconds` between two attempts; **a success stops the retrying**.
- After the last failed attempt the event is **dropped, logged and metered** on the counter `spiegel.events.publish.failures`, tagged by tenant (the metric pattern of `spiegel.cache.refresh.failures`, feature 048).
- **Shutdown is documented**: the executor stops without draining its queue, so **events still queued may be lost**; an event that cannot be queued because the publisher is already shutting down is logged and metered like a dropped one.
- Invalid settings (a `max-attempts` below 1, a negative `backoff-seconds`, an enabled publishing without an inbox URL) fail the boot at the mapping in the bootstrap, like an invalid layout rule.
- Tests that **never sleep long**: latches, a manual executor and a recording sleeper prove the request thread is not blocked, a 500 is retried the configured number of times, a success stops the retrying, and the event is dropped and metered after the last attempt.

## Non-Goals

- **Changes to the synchronous mode**: with `async` false (the default), the delivery stays exactly feature 044's — a single best-effort attempt on the request thread whose outcome is ignored; `max-attempts` and `backoff-seconds` only apply to the asynchronous delivery and are ignored otherwise.
- **Changes to the event port or the detection logic**: `EventPublisher.publish(Event)` keeps its best-effort, never-throws contract; `GetResourceService` still publishes before it answers `301`/`410`, and the no-op default is unchanged.
- **Persistent queuing**: the queue is in memory, per boot; a restart loses whatever was queued (see shutdown below). A durable outbox or an LDES-flavoured inbox (ADR 0078) is a later phase.
- **Exponential backoff with jitter** (the cache refresher's feature 056 policy): the event retry uses one fixed, configured delay between attempts — an inbox is a single endpoint per tenant, not many simultaneous failing entries.
- **Delivery guarantees across tenants**: the ordering guarantee holds per tenant executor; events of different tenants are delivered on different executors with no ordering between them.
- **New event types**: only the moves and removals that `checkLifecycle` detects are published, as in phase 1.

## User Stories

### Story 1: A slow inbox never costs the request its latency

**As a** visitor of a domain whose inbox is slow
**I want** the `301`/`410` answer that detected the move or removal to return without waiting for the inbox
**So that** my request is not delayed by the domain's event stream

**Acceptance criteria:**

- [ ] **AC-1.1** Given a tenant with `event-publishing.enabled: true`, `inbox-url` configured and `async: true`, when a move or removal is detected, then `publish` only queues the event on the tenant's background executor and returns; the request thread never waits for the inbox
- [ ] **AC-1.2** The queued event is delivered on the background executor as the same JSON POST as phase 1 (type, resource, tenant, and `target` or `removedAt`)

### Story 2: A failing inbox is retried, then the event is dropped visibly

**As an** operator of a domain whose inbox hiccups
**I want** a failed delivery to be retried a bounded number of times with a backoff, and the final loss to be logged and metered
**So that** a short outage costs no events and a long one is visible on the dashboards

**Acceptance criteria:**

- [ ] **AC-2.1** Given `async: true` with `max-attempts: 3` and `backoff-seconds: 1`, when the inbox answers 500 (or is unreachable), then the event is POSTed up to 3 times in total, with a 1 s delay between two attempts
- [ ] **AC-2.2** When an attempt succeeds (a 2xx answer), then no further attempt happens
- [ ] **AC-2.3** When the last attempt fails, then the event is dropped, the drop is logged, and the counter `spiegel.events.publish.failures` is incremented once with the tenant tag
- [ ] **AC-2.4** Publishing never throws: a failing inbox never breaks the `301`/`410` answer that detected the event, in either mode

### Story 3: One tenant's events stay in order, and shutdown is honest about loss

**As an** operator of a domain that harvests the inbox in order
**I want** one tenant's events delivered in the order they were detected, and a documented shutdown behaviour
**So that** the inbox never sees a removal before the move that caused it, and I know what a restart costs

**Acceptance criteria:**

- [ ] **AC-3.1** Given `async: true`, when several events of one tenant are published, then they are delivered in publish order (single-threaded executor per tenant)
- [ ] **AC-3.2** When the deployment stops, then the executor is shut down without draining its queue: events still queued may be lost, and an event published after the shutdown is logged and metered like a dropped event instead of throwing

### Story 4: A tenant that configures nothing changes nothing

**As an** operator of a deployment without asynchronous publishing
**I want** the event publishing to behave exactly as feature 044 shipped it
**So that** my domain is unaffected by the feature

**Acceptance criteria:**

- [ ] **AC-4.1** When the tenant configures no `event-publishing`, then the no-op publisher is used and no event leaves the deployment
- [ ] **AC-4.2** When the tenant enables publishing without `async` (or with `async: false`), then the delivery is synchronous with a single best-effort attempt on the request thread, the inbox's answer is ignored and nothing is metered — exactly feature 044; `max-attempts` and `backoff-seconds` do not apply
- [ ] **AC-4.3** When a setting is invalid (`max-attempts` below 1, a negative `backoff-seconds`, an enabled publishing without an `inbox-url`), then the boot fails at the mapping in the bootstrap
- [ ] **AC-4.4** When a tenant enables `async` with only `enabled`, `inbox-url` and `async: true`, then the shared defaults apply (`max-attempts: 3`, `backoff-seconds: 1`)

## Technical Design

- **`TenantConfiguration.EventPublishing(enabled, inboxUrl, async, maxAttempts, backoffSeconds)`** — the three new components are **appended at the END** of the existing group record (after `inboxUrl` of feature 044), per the insertion-position rule, so every existing positional argument keeps its meaning; `EventPublishing.DEFAULT` is now `new EventPublishing(false, null, false, DEFAULT_MAX_ATTEMPTS, DEFAULT_BACKOFF_SECONDS)` with `DEFAULT_MAX_ATTEMPTS = 3` and `DEFAULT_BACKOFF_SECONDS = 1`, and the compact constructor validates `maxAttempts >= 1` and `backoffSeconds >= 0` next to the existing enabled-needs-an-inbox rule. `TenantProperties.EventPublishingProperties(Boolean enabled, URI inboxUrl, Boolean async, Integer maxAttempts, Long backoffSeconds)` gains the same three trailing components. All canonical-constructor call sites repo-wide are swept (the `DEFAULT` constant and the bootstrap mapping; the properties record is only bound by Spring, so it has no explicit call sites).
- **`HttpEventPublisher.tryPublish(Event)`** (bootstrap, `events` package) — one delivery attempt that POSTs the event and **reports the outcome**: `true` on a 2xx answer, `false` on any other answer, on an unreachable inbox or when interrupted; never throws. The existing `publish(Event)` now delegates to it and ignores the outcome, so phase 1's synchronous behaviour is byte-for-byte the same request with the same bounded time-outs.
- **`AsyncEventPublisher`** (bootstrap, `events` package, new) — an `EventPublisher` that wraps an `HttpEventPublisher`: `publish` only enqueues `() -> deliver(event)` on the given executor and returns (a `RejectedExecutionException` after shutdown is caught, logged and metered, never thrown). `deliver` runs on the executor thread: up to `maxAttempts` attempts of `tryPublish`, a fixed `backoffSeconds` delay between two attempts through an injectable `Sleeper` (a recording fake in tests, so no test waits), a success returns immediately, and after the last failed attempt the event is dropped with a warning log and one increment of `spiegel.events.publish.failures` tagged by tenant (`unknown` when the event has no tenant id) on the injectable `MeterRegistry` (`null` meters nothing). An interrupt during the backoff restores the interrupt flag and drops the event without metering it as an inbox failure (it is a shutdown, not a failure). `close()` shuts the executor down **without draining it**. Implements `AutoCloseable`.
- **`RoutingEventPublisher`** (bootstrap, `events` package, new) — replaces the routing lambda of the feature-044 bean: routes on the event's tenant id with a no-op fallback (a `HashMap` copy, so an event without a tenant id still falls back — the immutable maps reject a null key), and implements `AutoCloseable` to close the publishers that hold resources (the async executors) when the deployment stops; a failing close never breaks the others.
- **`ApplicationConfig`**: `eventPublishingOf(tenant)` maps the three new properties with the shared defaults for omitted settings (invalid settings fail the boot at the mapping, like an invalid layout rule); the `eventPublisher()` bean now takes an `ObjectProvider<MeterRegistry>`, builds one `HttpEventPublisher` per enabled tenant and wraps it in an `AsyncEventPublisher` when `async` is true, on a **single-threaded daemon executor per tenant** (thread name `spiegel-event-publisher-<tenant>`; daemon, so it never keeps the JVM alive), and returns the `RoutingEventPublisher`. A commented `application.yml` example ships the new keys.
- **Ordering and shutdown, stated plainly**: one tenant's events are delivered in publish order because its executor is single-threaded; there is no ordering between tenants. On shutdown the router closes the async publishers, whose executors stop without draining: events still queued may be lost, the daemon threads never delay the JVM exit, and an event published after the shutdown is logged and metered like a dropped event.

## Test Strategy

- `AsyncEventPublisherTest` (bootstrap, `events` package): a manual executor proves `publish` only queues (no delivery attempt on the calling thread) and a latch-blocked inbox with `assertTimeoutPreemptively` proves the request thread returns while the inbox is still blocked; an always-500 inbox with a recording sleeper proves a 500 is retried the configured number of times with the configured backoff between attempts; a 500-500-204 inbox proves a success stops the retrying and nothing is metered; an unreachable inbox proves the drop after the last attempt is metered once with the tenant tag; a real single-threaded executor proves one tenant's events are delivered in publish order; a shut-down executor proves a rejected event is metered and never throws; an interrupting sleeper proves the interrupt path drops without metering and restores the flag; `close` stops the executor without draining the queue.
- `HttpEventPublisherTest` (bootstrap): the phase-1 tests stay green unchanged, plus three new tests — `tryPublish` reports `true` on a 2xx, `false` on a 500 and `false` on an unreachable inbox.
- `ApplicationConfigEventPublishingTest` (bootstrap): the mapping is disabled with the shared defaults when the tenant configures none, maps the configured values (including `async`, `maxAttempts`, `backoffSeconds`), applies the defaults for omitted settings, and fails the boot on an invalid `max-attempts`, a negative `backoff-seconds` or an enabled publishing without an inbox URL.
- `EventPublishingBindingTest` (bootstrap, `config` package): the YAML keys `event-publishing.enabled`, `inbox-url`, `async`, `max-attempts` and `backoff-seconds` bind, and the group is absent when not configured.
- `GetResourceServiceEventPublishingTest` (application) and every other feature-044 test stay green unchanged: the port, the detection logic and the no-op default are untouched.
