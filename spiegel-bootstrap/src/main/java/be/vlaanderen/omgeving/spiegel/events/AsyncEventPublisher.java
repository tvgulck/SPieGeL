package be.vlaanderen.omgeving.spiegel.events;

import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * An {@link EventPublisher} that queues every detected move or removal and delivers it on a
 * background executor (FR-ES-01, feature 062, phase 2 write side, ADR 0090), so the request thread
 * that detected the event never waits for the inbox: {@link #publish(Event)} only enqueues the
 * event and returns. The bootstrap wires one per tenant whose {@code event-publishing} enables
 * {@code async}, on a <strong>single-threaded</strong> executor, so the events of one tenant are
 * delivered in the order they were detected.
 *
 * <p>A delivery that fails — an unreachable inbox, a non-2xx answer, an interrupted attempt — is
 * retried up to {@code maxAttempts} times in total (the first try counts), with a fixed delay of
 * {@code backoffSeconds} between two attempts. A success stops the retrying. After the last failed
 * attempt the event is <strong>dropped</strong>: the drop is logged and metered on the counter
 * {@value #FAILURES_METER}, tagged by tenant, following the metric pattern of the cache refresher
 * (feature 048). Publishing never throws, so a failing inbox can never break the {@code 301}/{@code
 * 410} answer that detected the event.
 *
 * <p>On shutdown {@link #close()} stops the executor without draining it: events still queued (or
 * rejected because the executor is already shut down) may be lost; a rejected event is logged and
 * metered like a dropped one. The executor threads are daemons, so the JVM never waits for them.
 */
public class AsyncEventPublisher implements EventPublisher, AutoCloseable {

  /**
   * The counter of events that were dropped (after their last delivery attempt failed, or because
   * they could not be queued on shutdown), tagged by tenant (feature 062, ADR 0090).
   */
  public static final String FAILURES_METER = "spiegel.events.publish.failures";

  private static final Logger log = LoggerFactory.getLogger(AsyncEventPublisher.class);

  private final HttpEventPublisher delegate;
  private final ExecutorService executor;
  private final int maxAttempts;
  private final long backoffMillis;
  private final MeterRegistry registry;
  private final Sleeper sleeper;

  /**
   * Creates the asynchronous publisher that delivers every queued event to the inbox of {@code
   * delegate} on {@code executor}.
   *
   * @param delegate the synchronous publisher that makes one delivery attempt
   * @param executor the background executor the deliveries run on; single-threaded to preserve the
   *     order of one tenant's events
   * @param maxAttempts the maximum number of delivery attempts of one event, counting the first
   *     try; must be at least 1
   * @param backoffSeconds the fixed delay between two delivery attempts, in seconds; must not be
   *     negative
   * @param registry the meter registry for the drop counter; {@code null} meters nothing
   */
  public AsyncEventPublisher(
      HttpEventPublisher delegate,
      ExecutorService executor,
      int maxAttempts,
      long backoffSeconds,
      MeterRegistry registry) {
    this(delegate, executor, maxAttempts, backoffSeconds, registry, Thread::sleep);
  }

  /**
   * Creates the asynchronous publisher with a given sleeper (a recording fake in tests, so the
   * backoff is asserted without any real waiting).
   *
   * @param delegate the synchronous publisher that makes one delivery attempt
   * @param executor the background executor the deliveries run on
   * @param maxAttempts the maximum number of delivery attempts of one event, counting the first
   *     try; must be at least 1
   * @param backoffSeconds the fixed delay between two delivery attempts, in seconds; must not be
   *     negative
   * @param registry the meter registry for the drop counter; {@code null} meters nothing
   * @param sleeper sleeps the backoff between two attempts
   */
  AsyncEventPublisher(
      HttpEventPublisher delegate,
      ExecutorService executor,
      int maxAttempts,
      long backoffSeconds,
      MeterRegistry registry,
      Sleeper sleeper) {
    if (maxAttempts < 1) {
      throw new IllegalArgumentException("maxAttempts must be at least 1: " + maxAttempts);
    }
    if (backoffSeconds < 0) {
      throw new IllegalArgumentException("backoffSeconds must not be negative: " + backoffSeconds);
    }
    this.delegate = delegate;
    this.executor = executor;
    this.maxAttempts = maxAttempts;
    this.backoffMillis = backoffSeconds * 1000;
    this.registry = registry;
    this.sleeper = sleeper;
  }

  /**
   * Queues the event for delivery on the background executor and returns immediately: the calling
   * (request) thread never waits for the inbox. Best-effort and never throws; an event that cannot
   * be queued because the executor is shut down is logged and metered like a dropped event.
   */
  @Override
  public void publish(Event event) {
    try {
      executor.execute(() -> deliver(event));
    } catch (RejectedExecutionException shutdown) {
      log.warn(
          "Event {} could not be queued because the publisher is shutting down; the event is"
              + " lost",
          event);
      meter(event);
    }
  }

  /**
   * Delivers one queued event on the executor thread, with bounded retry: up to {@code maxAttempts}
   * attempts with the backoff between them; a success stops the retrying, and after the last failed
   * attempt the event is dropped, logged and metered.
   */
  private void deliver(Event event) {
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      if (delegate.tryPublish(event)) {
        if (attempt > 1) {
          log.info("Event {} was delivered after {} attempts", event, attempt);
        }
        return;
      }
      if (attempt < maxAttempts) {
        try {
          sleeper.sleep(backoffMillis);
        } catch (InterruptedException interrupted) {
          // The executor is shutting down: restore the interrupt and drop the event. This is a
          // shutdown, not an inbox failure, so nothing is metered.
          Thread.currentThread().interrupt();
          log.warn("Delivery of event {} was interrupted; the event is dropped", event);
          return;
        }
      }
    }
    log.warn("Event {} was dropped after {} failed delivery attempts", event, maxAttempts);
    meter(event);
  }

  /** Meters one lost event on the drop counter, tagged by tenant. */
  private void meter(Event event) {
    if (registry != null) {
      registry
          .counter(
              FAILURES_METER, "tenant", event.tenantId() != null ? event.tenantId() : "unknown")
          .increment();
    }
  }

  /**
   * Stops the executor without draining it: events still queued may be lost, and the daemon threads
   * never keep the JVM alive. No new events are accepted after this call.
   */
  @Override
  public void close() {
    executor.shutdown();
  }

  /** The backoff between two delivery attempts; injectable in tests so no test waits. */
  interface Sleeper {
    void sleep(long millis) throws InterruptedException;
  }
}
