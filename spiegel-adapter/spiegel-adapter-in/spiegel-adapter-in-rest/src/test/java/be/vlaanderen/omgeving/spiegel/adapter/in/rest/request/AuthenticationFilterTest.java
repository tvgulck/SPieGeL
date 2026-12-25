package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * OQ 44 regression test (FR-AC-01/02): the outbound {@link UserContext} the filter sets as a
 * request attribute must carry the caller's real access level, not the {@code public} default — the
 * outbound repositories select per-level targets and credentials by {@code
 * UserContext.accessLevel()} (FR-AC-03). The separate access-level request attribute must agree
 * with the context, and the anonymous behaviour must stay exactly as before.
 */
class AuthenticationFilterTest {

  private static final Map<String, String> ROLE_LEVELS =
      Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL");

  private final AuthenticationFilter filter = new AuthenticationFilter();

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  private static MockHttpServletRequest requestWithTenant() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    TenantConfiguration tenant = mock(TenantConfiguration.class);
    when(tenant.roleAccessLevels()).thenReturn(ROLE_LEVELS);
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant);
    return request;
  }

  private static void authenticate(
      String username, List<String> rolesClaim, String... authorities) {
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .subject(username)
            .claim("preferred_username", username)
            .claim(AuthenticationFilter.ROLES_CLAIM, rolesClaim)
            .issuedAt(Instant.parse("2024-01-01T00:00:00Z"))
            .expiresAt(Instant.parse("2030-01-01T00:00:00Z"))
            .build();
    List<GrantedAuthority> granted =
        Arrays.stream(authorities).map(SimpleGrantedAuthority::new).collect(Collectors.toList());
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, granted));
  }

  private UserContext doFilter(MockHttpServletRequest request) throws Exception {
    filter.doFilterInternal(request, new MockHttpServletResponse(), (req, res) -> {});
    return (UserContext) request.getAttribute(AuthenticationFilter.USER_CONTEXT_ATTRIBUTE);
  }

  private static String levelAttribute(MockHttpServletRequest request) {
    return (String) request.getAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE);
  }

  @Test
  void anonymousCallerIsPublicInContextAndAttribute() throws Exception {
    MockHttpServletRequest request = requestWithTenant();

    UserContext context = doFilter(request);

    assertThat(context.username()).isEqualTo("anonymous");
    assertThat(context.roles()).isEmpty();
    assertThat(context.accessLevel()).isEqualTo("public");
    assertThat(levelAttribute(request)).isEqualTo("public");
  }

  @Test
  void authenticatedCallerGetsMappedLevelInContextAndAttribute() throws Exception {
    authenticate("jane", List.of("beheerder"));
    MockHttpServletRequest request = requestWithTenant();

    UserContext context = doFilter(request);

    assertThat(context.username()).isEqualTo("jane");
    assertThat(context.roles()).containsExactly("beheerder");
    // OQ 44: the outbound context must carry the mapped level, not the public default.
    assertThat(context.accessLevel()).isEqualTo("internal");
    assertThat(levelAttribute(request)).isEqualTo("internal");
  }

  @Test
  void highestMappedLevelWinsInContextAndAttribute() throws Exception {
    authenticate("jane", List.of("beheerder", "domeinbeheerder"));
    MockHttpServletRequest request = requestWithTenant();

    UserContext context = doFilter(request);

    assertThat(context.accessLevel()).isEqualTo("confidential");
    assertThat(levelAttribute(request)).isEqualTo("confidential");
  }

  @Test
  void unmappedRoleStaysPublicInContextAndAttribute() throws Exception {
    authenticate("jane", List.of("onbekend"));
    MockHttpServletRequest request = requestWithTenant();

    UserContext context = doFilter(request);

    assertThat(context.username()).isEqualTo("jane");
    assertThat(context.roles()).containsExactly("onbekend");
    assertThat(context.accessLevel()).isEqualTo("public");
    assertThat(levelAttribute(request)).isEqualTo("public");
  }

  @Test
  void authoritiesAreStrippedAndCombinedWithTheRolesClaim() throws Exception {
    authenticate("jane", List.of("beheerder"), "ROLE_domeinbeheerder");
    MockHttpServletRequest request = requestWithTenant();

    UserContext context = doFilter(request);

    assertThat(context.roles()).containsExactlyInAnyOrder("beheerder", "domeinbeheerder");
    assertThat(context.accessLevel()).isEqualTo("confidential");
    assertThat(levelAttribute(request)).isEqualTo("confidential");
  }

  @Test
  void authenticatedCallerWithoutTenantStaysPublic() throws Exception {
    authenticate("jane", List.of("beheerder"));
    MockHttpServletRequest request = new MockHttpServletRequest();

    UserContext context = doFilter(request);

    assertThat(context.username()).isEqualTo("jane");
    assertThat(context.roles()).containsExactly("beheerder");
    assertThat(context.accessLevel()).isEqualTo("public");
    assertThat(levelAttribute(request)).isEqualTo("public");
  }

  @Test
  void usernameFallsBackToTheSubject() throws Exception {
    Jwt jwt =
        Jwt.withTokenValue("token")
            .header("alg", "RS256")
            .subject("jane")
            .claim(AuthenticationFilter.ROLES_CLAIM, List.of("beheerder"))
            .issuedAt(Instant.parse("2024-01-01T00:00:00Z"))
            .expiresAt(Instant.parse("2030-01-01T00:00:00Z"))
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    MockHttpServletRequest request = requestWithTenant();

    UserContext context = doFilter(request);

    assertThat(context.username()).isEqualTo("jane");
    assertThat(context.accessLevel()).isEqualTo("internal");
    assertThat(levelAttribute(request)).isEqualTo("internal");
  }
}
