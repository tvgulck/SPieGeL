package be.vlaanderen.omgeving.spiegel.events;

import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The event publisher of one deployment (FR-ES-01, feature 044, phase 1 write side; phase 2,
 * feature 062, ADR 0090): routes every detected event to the publisher of its tenant id and falls
 * back to a no-op for a tenant that publishes nothing (or for an event without a tenant id), so one
 * tenant's inbox never receives another tenant's events. When the deployment stops, {@link
 * #close()} closes the publishers that hold resources — the {@link AsyncEventPublisher}s, whose
 * executors stop without draining, so events still queued may be lost.
 */
public class RoutingEventPublisher implements EventPublisher, AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(RoutingEventPublisher.class);

  private final Map<String, EventPublisher> publishers;
  private final EventPublisher fallback;

  /**
   * Creates the router over the given publishers, by tenant id, with the given fallback for every
   * other tenant.
   *
   * @param publishers the publisher of each tenant that publishes, by tenant id
   * @param fallback the publisher of every other tenant (the no-op)
   */
  public RoutingEventPublisher(Map<String, EventPublisher> publishers, EventPublisher fallback) {
    // A HashMap copy, not Map.copyOf: an event without a tenant id must fall back to the no-op,
    // and the immutable maps reject a null key.
    this.publishers = new HashMap<>(publishers);
    this.fallback = fallback;
  }

  @Override
  public void publish(Event event) {
    publishers.getOrDefault(event.tenantId(), fallback).publish(event);
  }

  /** Closes every publisher that holds resources; a failing close never breaks the others. */
  @Override
  public void close() {
    publishers.values().stream()
        .filter(AutoCloseable.class::isInstance)
        .map(AutoCloseable.class::cast)
        .forEach(
            publisher -> {
              try {
                publisher.close();
              } catch (Exception closeFailure) {
                log.warn("Closing an event publisher failed: {}", closeFailure.toString());
              }
            });
  }
}
