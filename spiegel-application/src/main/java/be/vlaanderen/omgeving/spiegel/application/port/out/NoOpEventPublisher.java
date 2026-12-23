package be.vlaanderen.omgeving.spiegel.application.port.out;

/**
 * The no-op default {@link EventPublisher} (FR-ES-01, feature 044): publishes nothing. A tenant
 * that configures no event publishing gets this publisher, so detecting a move or removal behaves
 * exactly as before feature 044.
 */
public final class NoOpEventPublisher implements EventPublisher {

  @Override
  public void publish(Event event) {
    // No-op: the default publishes nothing.
  }
}
