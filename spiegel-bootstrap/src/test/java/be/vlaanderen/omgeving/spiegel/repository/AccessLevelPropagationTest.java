package be.vlaanderen.omgeving.spiegel.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * OQ 44 propagation test: the {@link UserContext} the inbound {@link AuthenticationFilter} puts on
 * the request is what the outbound {@link RoutingResourceRepository} selects per-level targets with
 * (ADR 0116, work item B) — the same level feeds the credential selection of the SPARQL ports
 * ({@code authorizationFor}, FR-AC-03). The level the filter computes must reach that selection: an
 * authenticated caller whose role the tenant maps to INTERNAL must be served by the INTERNAL
 * repository, not the default (public) one; an anonymous caller keeps the default.
 */
class AccessLevelPropagationTest {

  private static final String ROUTE = "example:/doc/{concept}/{id}";
  private static final Profile PROFILE = new Profile("default");

  private final AuthenticationFilter filter = new AuthenticationFilter();

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  /** Runs the real filter over the request and returns the context it sets as attribute. */
  private UserContext filterContext(MockHttpServletRequest request) throws Exception {
    filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
    return (UserContext) request.getAttribute(AuthenticationFilter.USER_CONTEXT_ATTRIBUTE);
  }

  private static MockHttpServletRequest requestWithTenant() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    TenantConfiguration tenant = mock(TenantConfiguration.class);
    when(tenant.roleAccessLevels())
        .thenReturn(Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"));
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant);
    return request;
  }

  private static void authenticate(String username, List<String> roles) {
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .subject(username)
            .claim("preferred_username", username)
            .claim(AuthenticationFilter.ROLES_CLAIM, roles)
            .issuedAt(Instant.parse("2024-01-01T00:00:00Z"))
            .expiresAt(Instant.parse("2030-01-01T00:00:00Z"))
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
  }

  private static ResourceRepository repository(String label) {
    return (user, resource, profile) -> Optional.of(graphOf(label));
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

  private static SpResource resource() {
    return new SpResource("https://example.org", "/id", "BE", "document", Map.of(), ROUTE);
  }

  private RoutingResourceRepository router() {
    return RoutingResourceRepository.withTargets(
        Map.of(
            ROUTE,
            new RoutingResourceRepository.RouteTargets(
                repository("default"),
                Map.of(
                    "INTERNAL", repository("internal"),
                    "CONFIDENTIAL", repository("confidential")))));
  }

  private static String servedBy(UserContext context, RoutingResourceRepository router) {
    Optional<Graph> description = router.findByResource(context, resource(), PROFILE);
    assertThat(description).isPresent();
    return description.get().toString();
  }

  @Test
  void anonymousCallerIsServedByTheDefaultRepository() throws Exception {
    UserContext context = filterContext(requestWithTenant());

    assertThat(context.accessLevel()).isEqualTo("public");
    assertThat(servedBy(context, router())).contains("default");
  }

  @Test
  void mappedRoleReachesThePerLevelRepository() throws Exception {
    authenticate("jane", List.of("beheerder"));

    UserContext context = filterContext(requestWithTenant());

    // OQ 44: the context must carry the mapped level, or the outbound selection stays public.
    assertThat(context.accessLevel()).isEqualTo("internal");
    assertThat(servedBy(context, router())).contains("internal");
  }

  @Test
  void highestMappedRoleReachesTheHighestPerLevelRepository() throws Exception {
    authenticate("jane", List.of("beheerder", "domeinbeheerder"));

    UserContext context = filterContext(requestWithTenant());

    assertThat(context.accessLevel()).isEqualTo("confidential");
    assertThat(servedBy(context, router())).contains("confidential");
  }
}
