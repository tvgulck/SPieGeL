package be.vlaanderen.omgeving.spiegel.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher;
import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher.Event;
import be.vlaanderen.omgeving.spiegel.application.port.out.NoOpEventPublisher;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;

/**
 * Tests for the event publishing of {@link GetResourceService} (FR-ES-01, feature 044, phase 1
 * write side): a detected move or removal publishes one event through the {@link EventPublisher}
 * with the resource's URI, its tenant and the event type, before the move or removal is answered;
 * an ordinary description publishes nothing, and the no-op default publishes nothing either.
 */
class GetResourceServiceEventPublishingTest {

  private static final UserContext USER = UserContext.of("anonymous", Set.of());
  private static final Profile PROFILE = new Profile("default");
  private static final String RESOURCE_URI = "https://data.example.org/id/organisatie/42";
  private static final SpResource RESOURCE =
      new SpResource(
          "https://data.example.org",
          "/id/organisatie",
          "42",
          "document",
          Map.of(),
          "example:/doc/{concept}/{id}");

  private final SimpleRDF rdf = new SimpleRDF();

  /** A stub {@link EventPublisher} that records every published event. */
  private static final class RecordingEventPublisher implements EventPublisher {
    private final List<Event> events = new ArrayList<>();

    @Override
    public void publish(Event event) {
      events.add(event);
    }
  }

  /**
   * FR-URI-11's event clause and FR-ES-01 (feature 044, phase 1 write side): a detected move is
   * also published as an event — with the resource's URI, its tenant and the target URI — before
   * the move is answered, so the domain's event stream can announce what the data already records.
   */
  @Test
  void aDetectedMovePublishesAMoveEventBeforeTheMoveIsAnswered() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://purl.org/dc/terms/isReplacedBy"),
        rdf.createIRI("https://data.example.org/id/organisatie/43"));
    RecordingEventPublisher publisher = new RecordingEventPublisher();
    GetResourceService service =
        new GetResourceService(repositoryOf(graph), DescriptionCeiling.defaults(), publisher);

    assertThatThrownBy(() -> service.getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(MovedException.class);

    assertThat(publisher.events)
        .containsExactly(
            Event.moved("example", RESOURCE_URI, "https://data.example.org/id/organisatie/43"));
    Event event = publisher.events.get(0);
    assertThat(event.type()).isEqualTo(EventPublisher.TYPE_MOVE);
    assertThat(event.resourceUri()).isEqualTo(RESOURCE_URI);
    assertThat(event.tenantId()).isEqualTo("example");
    assertThat(event.targetUri()).isEqualTo("https://data.example.org/id/organisatie/43");
    assertThat(event.removedAt()).isNull();
  }

  /**
   * FR-URI-11's event clause and FR-ES-01 (feature 044, phase 1 write side): a detected removal is
   * also published as an event — with the resource's URI, its tenant and the removal timestamp —
   * before the removal is answered.
   */
  @Test
  void aDetectedRemovalPublishesARemovalEventBeforeTheRemovalIsAnswered() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI(RemovedException.REMOVED_PREDICATE),
        rdf.createLiteral("2026-12-18"));
    RecordingEventPublisher publisher = new RecordingEventPublisher();
    GetResourceService service =
        new GetResourceService(repositoryOf(graph), DescriptionCeiling.defaults(), publisher);

    assertThatThrownBy(() -> service.getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(RemovedException.class);

    assertThat(publisher.events)
        .containsExactly(Event.removed("example", RESOURCE_URI, "2026-12-18"));
    Event event = publisher.events.get(0);
    assertThat(event.type()).isEqualTo(EventPublisher.TYPE_REMOVAL);
    assertThat(event.resourceUri()).isEqualTo(RESOURCE_URI);
    assertThat(event.removedAt()).isEqualTo("2026-12-18");
    assertThat(event.targetUri()).isNull();
  }

  @Test
  void anOrdinaryDescriptionPublishesNothing() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://example.org/p/name"),
        rdf.createLiteral("Bestuur"));
    RecordingEventPublisher publisher = new RecordingEventPublisher();
    GetResourceService service =
        new GetResourceService(repositoryOf(graph), DescriptionCeiling.defaults(), publisher);

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(graph);
    assertThat(publisher.events).isEmpty();
  }

  /**
   * FR-URI-09 (feature 060, ADR 0088): a withdrawn resource that keeps its own description next to
   * its {@code dct:isReplacedBy} successor is not a detected move — no event is published and the
   * description is served with its {@code 200}.
   */
  @Test
  void aWithdrawnResourceWithItsOwnDescriptionPublishesNothing() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://example.org/p/name"),
        rdf.createLiteral("Bestuur"));
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://purl.org/dc/terms/isReplacedBy"),
        rdf.createIRI("https://data.example.org/id/organisatie/43"));
    RecordingEventPublisher publisher = new RecordingEventPublisher();
    GetResourceService service =
        new GetResourceService(repositoryOf(graph), DescriptionCeiling.defaults(), publisher);

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(graph);
    assertThat(publisher.events).isEmpty();
  }

  @Test
  void theNoOpDefaultPublishesNothing() {
    NoOpEventPublisher noOp = new NoOpEventPublisher();

    assertThatCode(
            () ->
                noOp.publish(
                    Event.moved(
                        "example", RESOURCE_URI, "https://data.example.org/id/organisatie/43")))
        .doesNotThrowAnyException();
    assertThatCode(() -> noOp.publish(Event.removed("example", RESOURCE_URI, "2026-12-18")))
        .doesNotThrowAnyException();
  }

  @Test
  void aServiceWithoutAPublisherBehavesAsBefore() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://purl.org/dc/terms/isReplacedBy"),
        rdf.createIRI("https://data.example.org/id/organisatie/43"));

    // The constructors without an EventPublisher default to the no-op publisher: the move is
    // still answered, and nothing is published.
    assertThatThrownBy(
            () ->
                new GetResourceService(repositoryOf(graph))
                    .getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(MovedException.class)
        .hasMessageContaining("https://data.example.org/id/organisatie/43");
  }

  private ResourceRepository repositoryOf(Graph description) {
    return (userContext, resource, profile) -> Optional.of(description);
  }
}
