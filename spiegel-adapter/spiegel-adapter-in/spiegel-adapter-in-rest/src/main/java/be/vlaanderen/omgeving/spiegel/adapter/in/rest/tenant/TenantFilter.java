package be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Prepares an incoming request for endpoint matching: resolves the tenant, drops its path prefix
 * (never shown in a response, FR-EP-04 / AC-1.8) and takes a format suffix off the last path
 * segment, for document and redirect endpoints (FR-3). The tenant and the suffix are set as request
 * attributes.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class TenantFilter extends OncePerRequestFilter {

  /** Request attribute holding the format suffix that was taken off the path, e.g. {@code .ttl}. */
  public static final String FORMAT_SUFFIX_ATTRIBUTE = TenantFilter.class.getName() + ".suffix";

  /** The recognised format suffixes (FR-3). */
  public static final Set<String> FORMAT_SUFFIXES = Set.of("ttl", "nt", "rdf", "jsonld", "rj");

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
      String path = request.getRequestURI();
      String prefix = tenant.get().matchPathPrefix();
      if (prefix != null && path.startsWith(prefix)) {
        path = path.substring(prefix.length());
      }
      String suffix = takeFormatSuffix(path);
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
