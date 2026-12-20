package be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Prepares an incoming request for endpoint matching: resolves the tenant, drops its path prefix
 * (never shown in a response, FR-EP-04 / AC-1.8) and takes a format suffix off the last path
 * segment, for document, redirect and collection endpoints (FR-3, ADR 0031 decision 9: the other
 * kinds are matched on the path as sent, so a static file such as {@code /context/v3.jsonld} keeps
 * its name). The tenant and the suffix are set as request attributes.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class TenantFilter extends OncePerRequestFilter {

  /** Request attribute holding the format suffix that was taken off the path, e.g. {@code .ttl}. */
  public static final String FORMAT_SUFFIX_ATTRIBUTE = TenantFilter.class.getName() + ".suffix";

  /** The recognised format suffixes (FR-3). */
  public static final Set<String> FORMAT_SUFFIXES =
      Set.of("ttl", "nt", "rdf", "jsonld", "rj", "html");

  /** The parsed path templates of the endpoint paths, cached by template. */
  private static final ConcurrentHashMap<String, PathPattern> PATTERNS = new ConcurrentHashMap<>();

  private final TenantResolver tenantResolver;

  public TenantFilter(TenantResolver tenantResolver) {
    this.tenantResolver = tenantResolver;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Optional<TenantConfiguration> tenant = tenantResolver.resolve(request);
    HttpServletRequest effective = request;
    if (tenant.isPresent()) {
      // FR-META-02: every response of a tenant whose licence is configured carries it as a Link
      // header (RFC 8288), next to the alternate links the handlers add.
      if (tenant.get().dataset() != null && tenant.get().dataset().licence() != null) {
        response.addHeader("Link", "<" + tenant.get().dataset().licence() + ">; rel=\"license\"");
      }
      String path = request.getRequestURI();
      String prefix = tenant.get().matchPathPrefix();
      if (prefix != null && path.startsWith(prefix)) {
        path = path.substring(prefix.length());
      }
      String suffix = suffixOf(tenant.get(), path);
      if (suffix != null) {
        path = path.substring(0, path.length() - suffix.length());
      }
      effective = new PathWrapper(request, path);
      effective.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant.get());
      if (suffix != null) {
        effective.setAttribute(FORMAT_SUFFIX_ATTRIBUTE, suffix);
      }
    }
    chain.doFilter(effective, response);
  }

  /**
   * The format suffix to take off the path, or {@code null}. A suffix is taken off only when the
   * path, or the path without the suffix, matches a {@code document}, {@code redirect} or {@code
   * collection} endpoint of the tenant (ADR 0031, decision 9): a {@code static} endpoint such as
   * {@code /context/{*file}} is matched on the path as sent, so {@code /context/v1.jsonld} keeps
   * its name. The {@code collection} endpoint negotiates its format like a document endpoint
   * (feature 022), so its URLs take a format suffix too.
   */
  private static String suffixOf(TenantConfiguration tenant, String path) {
    String suffix = takeFormatSuffix(path);
    if (suffix == null) {
      return null;
    }
    String withoutSuffix = path.substring(0, path.length() - suffix.length());
    if (matchesKind(tenant, path)
        || matchesKind(tenant, withoutSuffix)
        || withoutSuffix.equals(DatasetDescriptionHandler.PATH)
        || matchesSparql(tenant, withoutSuffix)) {
      // Feature 006/008: the dataset description at /.well-known/void and the /sparql endpoint also
      // take a format suffix.
      return suffix;
    }
    return null;
  }

  /** Whether the path matches a {@code sparql} endpoint of the tenant. */
  private static boolean matchesSparql(TenantConfiguration tenant, String path) {
    PathContainer container = PathContainer.parsePath(path);
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      if (endpoint.kind() == EndpointConfiguration.Kind.SPARQL
          && PATTERNS
              .computeIfAbsent(
                  endpoint.path(), template -> PathPatternParser.defaultInstance.parse(template))
              .matches(container)) {
        return true;
      }
    }
    return false;
  }

  /** Whether the path matches an endpoint of one of the given kinds of the tenant. */
  private static boolean matchesKind(TenantConfiguration tenant, String path) {
    PathContainer container = PathContainer.parsePath(path);
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      if (endpoint.kind() == EndpointConfiguration.Kind.DOCUMENT
          || endpoint.kind() == EndpointConfiguration.Kind.REDIRECT
          || endpoint.kind() == EndpointConfiguration.Kind.COLLECTION) {
        if (PATTERNS
            .computeIfAbsent(
                endpoint.path(), template -> PathPatternParser.defaultInstance.parse(template))
            .matches(container)) {
          return true;
        }
      }
    }
    return false;
  }

  private static String takeFormatSuffix(String path) {
    int slash = path.lastIndexOf('/');
    String last = path.substring(slash + 1);
    int dot = last.lastIndexOf('.');
    if (dot > 0 && FORMAT_SUFFIXES.contains(last.substring(dot + 1))) {
      return last.substring(dot);
    }
    return null;
  }

  /** Wraps the request with the path after the tenant's prefix and format suffix were removed. */
  private static final class PathWrapper extends HttpServletRequestWrapper {
    private final String path;

    PathWrapper(HttpServletRequest request, String path) {
      super(request);
      this.path = path.isEmpty() ? "/" : path;
    }

    @Override
    public String getRequestURI() {
      return path;
    }

    @Override
    public String getServletPath() {
      return path;
    }

    @Override
    public String getPathInfo() {
      return null;
    }
  }
}
