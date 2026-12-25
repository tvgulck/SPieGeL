package be.vlaanderen.omgeving.spiegel.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;

/**
 * Unit test of the routing repository (ADR 0029, decision 3; feature 073, ADR 0101), with lambdas
 * as repositories, as the ADR prescribes: the router selects the target by the route key of the
 * resource, refuses an unknown key, and closes each distinct repository that holds resources once.
 */
class RoutingResourceRepositoryTest {

  private static final UserContext USER = UserContext.of("test", Set.of());
  private static final Profile PROFILE = new Profile("default");

  /** A repository that holds a resource and counts its closes. */
  private static class CloseableRepository implements ResourceRepository, AutoCloseable {
    private final AtomicInteger closes;
    private final boolean failOnClose;

    CloseableRepository(AtomicInteger closes, boolean failOnClose) {
      this.closes = closes;
      this.failOnClose = failOnClose;
    }

    @Override
    public Optional<Graph> findByResource(
        UserContext userContext, SpResource resource, Profile profile) {
      return Optional.empty();
    }

    @Override
    public void close() {
      closes.incrementAndGet();
      if (failOnClose) {
        throw new IllegalStateException("close fails");
      }
    }
  }

  private static SpResource resource(String routeKey) {
    return new SpResource("https://example.org", "/id", "BE", "document", Map.of(), routeKey);
  }

  private static Graph graphOf(String label) {
    SimpleRDF rdf = new SimpleRDF();
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI("https://example.org/id/BE"),
        rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
        rdf.createLiteral(label));
    return graph;
  }

  @Test
  void routesToTheRepositoryOfTheRouteKey() {
    ResourceRepository csv = (user, resource, profile) -> Optional.of(graphOf("csv"));
    ResourceRepository json = (user, resource, profile) -> Optional.of(graphOf("json"));
    RoutingResourceRepository router =
        new RoutingResourceRepository(
            Map.of("example:/doc/{concept}/{id}", csv, "example:/json/{concept}/{id}", json));

    Optional<Graph> csvDescription =
        router.findByResource(USER, resource("example:/doc/{concept}/{id}"), PROFILE);
    Optional<Graph> jsonDescription =
        router.findByResource(USER, resource("example:/json/{concept}/{id}"), PROFILE);

    assertThat(csvDescription).isPresent();
    assertThat(jsonDescription).isPresent();
    assertThat(csvDescription.get().toString()).contains("csv");
    assertThat(jsonDescription.get().toString()).contains("json");
  }

  @Test
  void severalRoutesMayShareOneRepository() {
    AtomicInteger calls = new AtomicInteger();
    ResourceRepository shared =
        (user, resource, profile) -> {
          calls.incrementAndGet();
          return Optional.of(graphOf("shared"));
        };
    RoutingResourceRepository router =
        new RoutingResourceRepository(
            Map.of("example:/doc/{concept}/{id}", shared, "example:/ns/{concept}", shared));

    router.findByResource(USER, resource("example:/doc/{concept}/{id}"), PROFILE);
    router.findByResource(USER, resource("example:/ns/{concept}"), PROFILE);

    assertThat(calls).hasValue(2);
  }

  @Test
  void anUnknownRouteKeyFailsWithAClearMessage() {
    RoutingResourceRepository router =
        new RoutingResourceRepository(
            Map.of("example:/doc/{concept}/{id}", (user, resource, profile) -> Optional.empty()));

    assertThatIllegalStateException()
        .isThrownBy(() -> router.findByResource(USER, resource("example:/other"), PROFILE))
        .withMessageContaining("example:/other");
  }

  @Test
  void aResourceWithoutRouteKeyFailsWithAClearMessage() {
    RoutingResourceRepository router =
        new RoutingResourceRepository(
            Map.of("example:/doc/{concept}/{id}", (user, resource, profile) -> Optional.empty()));

    assertThatIllegalStateException()
        .isThrownBy(() -> router.findByResource(USER, resource(null), PROFILE))
        .withMessageContaining("No repository configured for route");
  }

  @Test
  void closeClosesEachDistinctRepositoryOnce() {
    AtomicInteger closes = new AtomicInteger();
    CloseableRepository shared = new CloseableRepository(closes, false);
    Map<String, ResourceRepository> byRoute = new HashMap<>();
    byRoute.put("example:/doc/{concept}/{id}", shared);
    byRoute.put("example:/ns/{concept}", shared);
    byRoute.put("example:/json/{concept}/{id}", (user, resource, profile) -> Optional.empty());
    RoutingResourceRepository router = new RoutingResourceRepository(byRoute);

    router.close();

    // Two routes share one closeable repository: it is closed once, not twice.
    assertThat(closes).hasValue(1);
  }

  @Test
  void aFailingCloseNeverBreaksTheOthers() {
    AtomicInteger closes = new AtomicInteger();
    Map<String, ResourceRepository> byRoute = new HashMap<>();
    byRoute.put("example:/doc/{concept}/{id}", new CloseableRepository(closes, true));
    byRoute.put("example:/ns/{concept}", new CloseableRepository(closes, false));
    RoutingResourceRepository router = new RoutingResourceRepository(byRoute);

    router.close();

    assertThat(closes).hasValue(2);
  }

  /** The description a caller of the given access level receives for the document route. */
  private static String descriptionOf(RoutingResourceRepository router, String level) {
    UserContext user = level == null ? USER : new UserContext("test", Set.of(), level);
    Optional<Graph> description =
        router.findByResource(user, resource("example:/doc/{concept}/{id}"), PROFILE);
    assertThat(description).isPresent();
    return description.get().toString();
  }

  @Test
  void routesEachAccessLevelToTheRepositoryNamedForIt() {
    // ADR 0116, work item B, option 2: the caller's access level selects the repository; a level
    // the route does not name falls back to the default repository (credential-fallback semantics).
    ResourceRepository defaultRepo = (user, resource, profile) -> Optional.of(graphOf("default"));
    ResourceRepository internal = (user, resource, profile) -> Optional.of(graphOf("internal"));
    ResourceRepository confidential =
        (user, resource, profile) -> Optional.of(graphOf("confidential"));
    RoutingResourceRepository router =
        RoutingResourceRepository.withTargets(
            Map.of(
                "example:/doc/{concept}/{id}",
                new RoutingResourceRepository.RouteTargets(
                    defaultRepo, Map.of("INTERNAL", internal, "CONFIDENTIAL", confidential))));

    assertThat(descriptionOf(router, "internal")).contains("internal");
    assertThat(descriptionOf(router, "INTERNAL")).contains("internal");
    assertThat(descriptionOf(router, "confidential")).contains("confidential");
    assertThat(descriptionOf(router, "public")).contains("default");
    assertThat(descriptionOf(router, "SECRET")).contains("default");
    assertThat(descriptionOf(router, null)).contains("default");
  }

  @Test
  void aRouteWithoutPerLevelTargetsBehavesExactlyAsBefore() {
    // PIN: the convenience constructor wraps every repository as the default of its route, so every
    // level is served by it, as before the per-level routing existed.
    ResourceRepository csv = (user, resource, profile) -> Optional.of(graphOf("csv"));
    RoutingResourceRepository router =
        new RoutingResourceRepository(Map.of("example:/doc/{concept}/{id}", csv));

    assertThat(descriptionOf(router, "INTERNAL")).contains("csv");
    assertThat(descriptionOf(router, "public")).contains("csv");
  }

  @Test
  void closeClosesEachDistinctRepositoryOnceAcrossLevels() {
    AtomicInteger closes = new AtomicInteger();
    CloseableRepository shared = new CloseableRepository(closes, false);
    CloseableRepository other = new CloseableRepository(closes, false);
    RoutingResourceRepository router =
        RoutingResourceRepository.withTargets(
            Map.of(
                "example:/doc/{concept}/{id}",
                new RoutingResourceRepository.RouteTargets(
                    shared, Map.of("INTERNAL", shared, "CONFIDENTIAL", other))));

    router.close();

    // The default repository is also the INTERNAL repository: it is closed once, not twice.
    assertThat(closes).hasValue(2);
  }
}
