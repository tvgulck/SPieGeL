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

  @Test
  void anEmptyDescriptionWithoutLifecycleIsNotFound() {
    ResourceRepository repository = (userContext, resource, profile) -> Optional.empty();

    assertThatThrownBy(
            () ->
                new GetResourceService(repository).getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(ResourceNotFoundException.class);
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

  @Test
  void perTenantCeilingWinsOverTheSharedDefault() {
    Graph description = graphOf(10);
    DescriptionCeiling ceiling = new DescriptionCeiling(100, Map.of("example", 3));
    GetResourceService service = new GetResourceService(repositoryOf(description), ceiling);

    Graph result = service.getResourceDescription(USER, RESOURCE, PROFILE);

    assertThat(result.size()).isEqualTo(4);
    assertThat(result.contains(incompleteMark())).isTrue();
  }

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

  @Test
  void unknownResourceStillGivesNotFound() {
    ResourceRepository empty = (userContext, resource, profile) -> Optional.empty();
    GetResourceService service = new GetResourceService(empty, 10);

    assertThatThrownBy(() -> service.getResourceDescription(USER, RESOURCE, PROFILE))
        .isInstanceOf(ResourceNotFoundException.class);
  }
}
