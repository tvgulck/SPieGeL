package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.model.AccessLevel;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Turns the caller's bearer token into a {@link UserContext} and an access level (FR-AC-01/02,
 * request flow step 3): the resource server has already decoded the JWT, this filter reads its
 * claims — the username from {@code sub} (or {@code preferred_username}), the roles from the {@code
 * roles} claim — and maps the roles to the levels the tenant configures, taking the highest
 * (FR-AC-02). An unauthenticated caller is anonymous at the {@code public} level. Both are set as
 * request attributes for the handlers: the cache key carries the access level (NFR-SEC-03) and the
 * use case gets the {@code UserContext}.
 */
@Component
// After the Spring Security filter chain (order -100), so the decoded JWT is in the
// SecurityContext; after TenantFilter, so the tenant's role mapping is available.
@Order(-90)
public class AuthenticationFilter extends OncePerRequestFilter {

  /** Request attribute holding the caller's {@link UserContext}. */
  public static final String USER_CONTEXT_ATTRIBUTE =
      AuthenticationFilter.class.getName() + ".userContext";

  /** Request attribute holding the caller's access level name, e.g. {@code public}. */
  public static final String ACCESS_LEVEL_ATTRIBUTE =
      AuthenticationFilter.class.getName() + ".accessLevel";

  /** The JWT claim the roles are read from. */
  public static final String ROLES_CLAIM = "roles";

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    UserContext userContext = UserContext.of("anonymous", Set.of(), "public");
    AccessLevel level = AccessLevel.PUBLIC;
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication instanceof JwtAuthenticationToken jwtAuthentication
        && jwtAuthentication.getToken() != null) {
      Jwt jwt = jwtAuthentication.getToken();
      String username = claim(jwt, "preferred_username", jwt.getSubject());
      Set<String> roles = new LinkedHashSet<>();
      for (GrantedAuthority authority : jwtAuthentication.getAuthorities()) {
        roles.add(stripPrefix(authority.getAuthority()));
      }
      Object rolesClaim = jwt.getClaim(ROLES_CLAIM);
      if (rolesClaim instanceof Collection<?> collection) {
        collection.forEach(role -> roles.add(String.valueOf(role)));
      }
      // OQ 44: the level must be known before the context is built — the outbound repositories
      // select per-level targets and credentials by UserContext.accessLevel() (FR-AC-03).
      level = levelOf(request, roles);
      userContext = UserContext.of(username, roles, level.name().toLowerCase(Locale.ROOT));
    }
    request.setAttribute(USER_CONTEXT_ATTRIBUTE, userContext);
    request.setAttribute(ACCESS_LEVEL_ATTRIBUTE, level.name().toLowerCase(Locale.ROOT));
    chain.doFilter(request, response);
  }

  /** The caller's access level: the highest level the tenant grants to any of their roles. */
  private static AccessLevel levelOf(HttpServletRequest request, Set<String> roles) {
    Object attribute = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    if (!(attribute instanceof TenantConfiguration tenant)) {
      return AccessLevel.PUBLIC;
    }
    Map<String, String> roleLevels = tenant.roleAccessLevels();
    if (roleLevels == null || roleLevels.isEmpty()) {
      return AccessLevel.PUBLIC;
    }
    AccessLevel highest = AccessLevel.PUBLIC;
    for (String role : roles) {
      String levelName = roleLevels.get(role);
      if (levelName == null) {
        continue;
      }
      try {
        AccessLevel granted = AccessLevel.valueOf(levelName.trim().toUpperCase(Locale.ROOT));
        if (granted.compareTo(highest) > 0) {
          highest = granted;
        }
      } catch (IllegalArgumentException ignored) {
        // An unknown level name in the configuration is refused at start-up; here it is ignored.
      }
    }
    return highest;
  }

  private static String stripPrefix(String authority) {
    return authority != null && authority.startsWith("ROLE_") ? authority.substring(5) : authority;
  }

  private static String claim(Jwt jwt, String name, String fallback) {
    Object value = jwt.getClaim(name);
    return value != null ? String.valueOf(value) : fallback;
  }
}
