package be.vlaanderen.omgeving.spiegel.application.port.out;

/**
 * Outbound port for publishing lifecycle events to a domain's event stream (FR-ES-01, feature 044,
 * phase 1, write side). When the core detects that a resource moved or was removed (FR-URI-08/10,
 * feature 011), it publishes an event through this port; the default implementation {@link
 * NoOpEventPublisher} publishes nothing, and an HTTP implementation POSTs the event as a small JSON
 * document to a configured inbox URL. The port only announces what the core detected in the data;
 * it never writes to the data source itself.
 *
 * <p>Publishing is best-effort: an implementation <strong>never throws</strong>, so a failing inbox
 * can never break the {@code 301}/{@code 410} answer that detected the event.
 */
public interface EventPublisher {

  /**
   * Event type of a detected move (FR-URI-08/11): the resource carries a {@code dct:isReplacedBy}
   * or {@code owl:sameAs} triple. The type literal matches the {@code ?type} values of the event
   * stream query of feature 038.
   */
  String TYPE_MOVE = "move";

  /**
   * Event type of a detected removal (FR-URI-10/11): the resource carries a {@code spiegel:removed}
   * tombstone triple. The type literal matches the {@code ?type} values of the event stream query
   * of feature 038.
   */
  String TYPE_REMOVAL = "removal";

  /**
   * One detected lifecycle event (FR-ES-01, feature 044).
   *
   * @param tenantId the id of the tenant that owns the resource, from the resource's config id;
   *     {@code null} when the resource has none
   * @param resourceUri the URI of the affected resource
   * @param type the event type: {@link #TYPE_MOVE} or {@link #TYPE_REMOVAL}
   * @param targetUri the URI the resource moved to, from the move triple; {@code null} unless the
   *     type is {@link #TYPE_MOVE}
   * @param removedAt the timestamp of the removal, from the tombstone triple's literal; {@code
   *     null} unless the type is {@link #TYPE_REMOVAL}, or when the tombstone carries no timestamp
   */
  record Event(
      String tenantId, String resourceUri, String type, String targetUri, String removedAt) {

    /** The event of a detected move of {@code resourceUri} to {@code targetUri}. */
    public static Event moved(String tenantId, String resourceUri, String targetUri) {
      return new Event(tenantId, resourceUri, TYPE_MOVE, targetUri, null);
    }

    /** The event of a detected removal of {@code resourceUri}, removed at {@code removedAt}. */
    public static Event removed(String tenantId, String resourceUri, String removedAt) {
      return new Event(tenantId, resourceUri, TYPE_REMOVAL, null, removedAt);
    }
  }

  /**
   * Publishes one detected lifecycle event. Best-effort and never throws: an implementation
   * swallows its own failures, so the answer that detected the event (a {@code 301} or {@code 410})
   * is never broken by a failing event stream.
   *
   * @param event the detected event
   */
  void publish(Event event);
}
