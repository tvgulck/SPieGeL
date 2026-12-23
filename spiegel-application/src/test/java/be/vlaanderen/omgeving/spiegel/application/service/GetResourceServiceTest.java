package be.vlaanderen.omgeving.spiegel.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;

/**
 * Tests for the ceiling on the size of a description in {@link GetResourceService} (NFR-OPS-09, ADR
 * 0032 decision 2): a description larger than the ceiling of its tenant is cut off at the ceiling
 * and carries the incomplete mark {@code <resource> <https://w3id.org/spiegel/ns/incomplete>
 * "true"}, while a description within the ceiling is returned untouched and the repository's graph
 * is never modified.
 */
class GetResourceServiceTest {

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

  /**
   * FR-URI-08 and FR-URI-11 (feature 011, ADR 0038): a move is data in the store — a {@code
   * dct:isReplacedBy} triple on the old URI — and a description that holds only that marker answers
   * with {@link MovedException}, which the web adapter turns into {@code 301 Moved Permanently} to
   * the new URI.
   */
  @Test
  void aRecordedMoveThrowsMovedException() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://purl.org/dc/terms/isReplacedBy"),
        rdf.createIRI("https://data.example.org/id/organisatie/43"));
    ResourceRepository repository = (userContext, resource, profile) -> Optional.of(graph);

    assertThatThrownBy(
            () ->
                new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(MovedException.class)
        .hasMessageContaining("https://data.example.org/id/organisatie/43");
  }

  /**
   * FR-URI-10 and FR-URI-11 (feature 011, ADR 0038): a deliberate removal is data in the store — a
   * {@code spiegel:removed} tombstone triple — and a description that holds only that marker
   * answers with {@link RemovedException}, which the web adapter turns into {@code 410 Gone} with a
   * short tombstone.
   */
  @Test
  void aRecordedRemovalThrowsRemovedException() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI(RemovedException.REMOVED_PREDICATE),
        rdf.createLiteral("2026-12-18"));
    ResourceRepository repository = (userContext, resource, profile) -> Optional.of(graph);

    assertThatThrownBy(
            () ->
                new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(RemovedException.class);
  }

  /**
   * FR-URI-06 and FR-URI-11 (feature 011, ADR 0038): an unknown resource answers {@code 404}; the
   * scan looks for a move or a tombstone only when a description comes back empty, so an empty
   * description without a marker is not found ({@link ResourceNotFoundException}).
   */
  @Test
  void anEmptyDescriptionWithoutLifecycleIsNotFound() {
    ResourceRepository repository = (userContext, resource, profile) -> Optional.empty();

    assertThatThrownBy(
            () ->
                new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  /**
   * FR-URI-09 (feature 060, ADR 0088): a withdrawn resource that keeps its own description — a
   * label next to its {@code dct:isReplacedBy} successor — keeps its {@code 200}; the marker reads
   * as a successor, not as a move, so no {@link MovedException} is thrown and the description is
   * returned untouched.
   */
  @Test
  void aWithdrawnResourceWithItsOwnDescriptionKeepsIt() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
        rdf.createLiteral("Organisatie 42"));
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://purl.org/dc/terms/isReplacedBy"),
        rdf.createIRI("https://data.example.org/id/organisatie/43"));
    ResourceRepository repository = (userContext, resource, profile) -> Optional.of(graph);

    Graph result =
        new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(graph);
  }

  /**
   * FR-URI-09 (feature 060, ADR 0088): the same holds for a tombstone on a resource that keeps its
   * own description — the resource is withdrawn but valid, not removed; a domain records a removal
   * when the data is gone, so the marker then stands alone.
   */
  @Test
  void aTombstoneOnADescribedResourceDoesNotThrow() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
        rdf.createLiteral("Organisatie 42"));
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI(RemovedException.REMOVED_PREDICATE),
        rdf.createLiteral("2026-12-18"));
    ResourceRepository repository = (userContext, resource, profile) -> Optional.of(graph);

    Graph result =
        new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(graph);
  }

  /**
   * Open question 49, answered by the literal reading of FR-URI-11 (ADR 0088, amending ADR 0038):
   * the scan looks for a move or a tombstone only when the description comes back empty apart from
   * the markers, so <em>referring</em> triples — triples whose subject is another resource that
   * refers to the removed one, fetched by an endpoint's configured queries — block the marker just
   * like the resource's own triples do. The description is returned untouched and no extra query is
   * needed.
   */
  @Test
  void referringTriplesBlockATombstone() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI(RemovedException.REMOVED_PREDICATE),
        rdf.createLiteral("2026-12-18"));
    graph.add(
        rdf.createIRI("https://data.example.org/id/organisatie/99"),
        rdf.createIRI("http://example.org/p/refersTo"),
        rdf.createIRI(RESOURCE_URI));
    ResourceRepository repository = (userContext, resource, profile) -> Optional.of(graph);

    Graph result =
        new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(graph);
  }

  /** The same rule for a move marker (FR-URI-08): referring triples block the scan too. */
  @Test
  void referringTriplesBlockAMove() {
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI("http://purl.org/dc/terms/isReplacedBy"),
        rdf.createIRI("https://data.example.org/id/organisatie/43"));
    graph.add(
        rdf.createIRI("https://data.example.org/id/organisatie/99"),
        rdf.createIRI("http://example.org/p/refersTo"),
        rdf.createIRI(RESOURCE_URI));
    ResourceRepository repository = (userContext, resource, profile) -> Optional.of(graph);

    Graph result =
        new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(graph);
  }

  /** A graph of {@code triples} triples about the resource, each with its own predicate. */
  private Graph graphOf(int triples) {
    Graph graph = rdf.createGraph();
    for (int i = 0; i < triples; i++) {
      graph.add(
          rdf.createIRI(RESOURCE_URI),
          rdf.createIRI("http://example.org/p/" + i),
          rdf.createLiteral("value " + i));
    }
    return graph;
  }

  private ResourceRepository repositoryOf(Graph description) {
    return (userContext, resource, profile) -> Optional.of(description);
  }

  private Triple incompleteMark() {
    return rdf.createTriple(
        rdf.createIRI(RESOURCE_URI),
        rdf.createIRI(GetResourceService.INCOMPLETE_PREDICATE),
        rdf.createLiteral("true"));
  }

  @Test
  void descriptionWithinTheCeilingIsReturnedUntouched() {
    Graph description = graphOf(5);
    GetResourceService service = new GetResourceService(repositoryOf(description), 10);

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(description);
    assertThat(result.size()).isEqualTo(5);
    assertThat(result.contains(incompleteMark())).isFalse();
  }

  @Test
  void descriptionOverTheCeilingIsCutOffAndMarkedIncomplete() {
    Graph description = graphOf(15);
    GetResourceService service = new GetResourceService(repositoryOf(description), 10);

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    // Ten triples are kept, in the graph's iteration order, and the incomplete mark is added on
    // top of them.
    assertThat(result.size()).isEqualTo(11);
    assertThat(result.contains(incompleteMark())).isTrue();
    for (Triple triple : result.iterate()) {
      if (!triple.equals(incompleteMark())) {
        assertThat(description.contains(triple))
            .as("kept triple %s comes from the description", triple)
            .isTrue();
      }
    }
    // The repository's graph is never modified.
    assertThat(description.size()).isEqualTo(15);
    assertThat(description.contains(incompleteMark())).isFalse();
  }

  /**
   * NFR-OPS-09 (ADR 0032 decision 2): the ceiling on a description is configurable per tenant — a
   * tenant's own maximum wins over the shared default.
   */
  @Test
  void perTenantCeilingWinsOverTheSharedDefault() {
    Graph description = graphOf(10);
    DescriptionCeiling ceiling = new DescriptionCeiling(100, Map.of("example", 3));
    GetResourceService service = new GetResourceService(repositoryOf(description), ceiling);

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result.size()).isEqualTo(4);
    assertThat(result.contains(incompleteMark())).isTrue();
  }

  /**
   * NFR-OPS-09 (ADR 0032 decision 2): a tenant without its own ceiling falls back to the shared
   * default.
   */
  @Test
  void tenantWithoutAnOverrideUsesTheSharedDefault() {
    Graph description = graphOf(10);
    DescriptionCeiling ceiling = new DescriptionCeiling(100, Map.of("other-tenant", 3));
    GetResourceService service = new GetResourceService(repositoryOf(description), ceiling);

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(description);
  }

  @Test
  void constructorWithoutACeilingUsesTheShippedDefault() {
    Graph description = graphOf(5);
    GetResourceService service = new GetResourceService(repositoryOf(description));

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result).isSameAs(description);
    assertThat(DescriptionCeiling.DEFAULT_MAX_TRIPLES).isEqualTo(10_000);
  }

  /**
   * FR-URI-06: an unknown resource answers {@code 404} ({@link ResourceNotFoundException}), also
   * when a ceiling is configured.
   */
  @Test
  void unknownResourceStillGivesNotFound() {
    ResourceRepository empty = (userContext, resource, profile) -> Optional.empty();
    GetResourceService service = new GetResourceService(empty, 10);

    assertThatThrownBy(() -> service.getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(ResourceNotFoundException.class);
  }
}
