package be.vlaanderen.omgeving.spiegel.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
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
 * <p>The repositories are plain objects, not Spring beans (ADR 0029, decision 2), so when the
 * deployment stops, {@link #close()} closes the ones that hold resources — the JDBC connection
 * pools — each distinct repository once, even when several routes share it.
 */
public class RoutingResourceRepository implements ResourceRepository, AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(RoutingResourceRepository.class);

  private final Map<String, ResourceRepository> byRoute;

  /**
   * Creates the router over the given repositories, by route key ({@code tenantId:endpointPath}).
   *
   * @param byRoute the repository of each route; several routes may share one repository
   */
  public RoutingResourceRepository(Map<String, ResourceRepository> byRoute) {
    this.byRoute = new HashMap<>(byRoute);
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource resource, Profile profile) {
    ResourceRepository target = byRoute.get(resource.configid());
    if (target == null) {
      throw new IllegalStateException(
          "No repository configured for route '" + resource.configid() + "'");
    }
    return target.findByResource(userContext, resource, profile);
  }

  /**
   * Closes every distinct repository that holds resources; a failing close never breaks the others.
   */
  @Override
  public void close() {
    new HashSet<>(byRoute.values())
        .stream()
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
