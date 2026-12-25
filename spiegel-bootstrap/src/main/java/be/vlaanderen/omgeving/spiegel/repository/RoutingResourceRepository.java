package be.vlaanderen.omgeving.spiegel.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The routing repository of one deployment (ADR 0029, decision 3; feature 073, ADR 0101): the only
 * {@link ResourceRepository} bean. It holds one repository per configured data source and selects
 * the target of a request by the route key of the resource — the opaque endpoint key the web
 * adapter fills in from the tenant and the endpoint it matched (ADR 0031, decision 11), {@code
 * tenantId:endpointPath}, which the core passes on without interpreting it. The core is not
 * changed: {@code GetResourceService} keeps one {@code ResourceRepository}.
 *
 * <p>Every route is validated at start-up (ADR 0029, decision 5): an endpoint that refers to no
 * repository stops the boot, so an unknown route key at runtime means a programming error, not a
 * misconfiguration, and fails with an {@link IllegalStateException} that names the key.
 *
 * <p>Per-level routing (ADR 0116, work item B, option 2): a route's targets hold a default
 * repository plus an optional repository per access level, keyed by the upper-case level name. The
 * target of a request is the repository of the caller's access level ({@code
 * UserContext.accessLevel()}) when the route names one for that level, and the default repository
 * otherwise — the same fallback semantics as the credential selection of {@code
 * SparqlEndpointRepository.authorizationFor}. The level already travels in the port method, so the
 * port is unchanged. A route without per-level targets behaves exactly as before.
 *
 * <p>The repositories are plain objects, not Spring beans (ADR 0029, decision 2), so when the
 * deployment stops, {@link #close()} closes the ones that hold resources — the JDBC connection
 * pools — each distinct repository once, even when several routes or levels share it.
 */
public class RoutingResourceRepository implements ResourceRepository, AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(RoutingResourceRepository.class);

  /**
   * The repositories of one route (ADR 0116, work item B): the default repository every level falls
   * back to, plus the repository of each access level the endpoint routes separately.
   *
   * @param defaultRepository the repository of the endpoint's own data source or the tenant's
   *     default; required
   * @param byLevel the repository per access level, keyed by the upper-case level name ({@code
   *     INTERNAL}, {@code CONFIDENTIAL}, ...); empty when the endpoint routes no level separately
   */
  public record RouteTargets(
      ResourceRepository defaultRepository, Map<String, ResourceRepository> byLevel) {

    public RouteTargets {
      Objects.requireNonNull(defaultRepository, "defaultRepository");
      byLevel = byLevel == null ? Map.of() : Map.copyOf(byLevel);
    }

    /** The targets of a route without per-level routing: every level uses the default. */
    public static RouteTargets of(ResourceRepository defaultRepository) {
      return new RouteTargets(defaultRepository, Map.of());
    }

    /**
     * The repository of the caller's access level, normalized to the upper-case level name; the
     * default repository when the route names no repository for that level (the credential-fallback
     * semantics of ADR 0116).
     */
    ResourceRepository select(String accessLevel) {
      String level = normalize(accessLevel);
      return byLevel.getOrDefault(level, defaultRepository);
    }

    /** The upper-case level name; {@code PUBLIC} for an absent or blank level. */
    public static String normalize(String accessLevel) {
      return accessLevel == null || accessLevel.isBlank()
          ? "PUBLIC"
          : accessLevel.trim().toUpperCase(Locale.ROOT);
    }
  }

  private final Map<String, RouteTargets> byRoute;

  /**
   * Creates the router over the given repositories, by route key ({@code tenantId:endpointPath}),
   * without per-level routing: every level of a route uses its repository.
   *
   * @param byRoute the repository of each route; several routes may share one repository
   */
  public RoutingResourceRepository(Map<String, ResourceRepository> byRoute) {
    this.byRoute = new HashMap<>();
    byRoute.forEach((route, repository) -> this.byRoute.put(route, RouteTargets.of(repository)));
  }

  private RoutingResourceRepository(Map<String, RouteTargets> byRoute, boolean targets) {
    this.byRoute = new HashMap<>(byRoute);
  }

  /**
   * Creates the router over the given per-route targets, by route key ({@code
   * tenantId:endpointPath}) (ADR 0116, work item B, option 2).
   *
   * @param byRoute the targets of each route; several routes may share repositories
   */
  public static RoutingResourceRepository withTargets(Map<String, RouteTargets> byRoute) {
    return new RoutingResourceRepository(byRoute, true);
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource resource, Profile profile) {
    RouteTargets targets = byRoute.get(resource.configid());
    if (targets == null) {
      throw new IllegalStateException(
          "No repository configured for route '" + resource.configid() + "'");
    }
    return targets
        .select(userContext == null ? null : userContext.accessLevel())
        .findByResource(userContext, resource, profile);
  }

  /**
   * Closes every distinct repository that holds resources; a failing close never breaks the others.
   */
  @Override
  public void close() {
    Set<ResourceRepository> distinct = new HashSet<>();
    byRoute
        .values()
        .forEach(
            targets -> {
              distinct.add(targets.defaultRepository());
              distinct.addAll(targets.byLevel().values());
            });
    distinct.stream()
        .filter(AutoCloseable.class::isInstance)
        .map(AutoCloseable.class::cast)
        .forEach(
            repository -> {
              try {
                repository.close();
              } catch (Exception closeFailure) {
                log.warn("Closing a resource repository failed: {}", closeFailure.toString());
              }
            });
  }
}
