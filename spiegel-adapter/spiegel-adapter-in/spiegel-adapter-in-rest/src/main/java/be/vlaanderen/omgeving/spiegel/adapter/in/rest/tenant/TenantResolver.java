package be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Finds the tenant of an incoming request (ADR 0031, decision 6): first by path prefix, then by
 * host name. A single tenant without a {@code match} rule answers every request. The host name is
 * taken from {@code X-Forwarded-Host} only when the request comes from a trusted proxy (FR-1,
 * AC-1.10).
 */
@Component
public class TenantResolver {

  /** Request attribute holding the resolved {@link TenantConfiguration}. */
  public static final String TENANT_ATTRIBUTE = TenantResolver.class.getName() + ".tenant";

  private final WebAdapterConfiguration configuration;

  public TenantResolver(WebAdapterConfiguration configuration) {
    this.configuration = configuration;
  }

  /**
   * Resolves the tenant of the request.
   *
   * @param request the incoming request
   * @return the matching tenant, or empty when no tenant matches
   */
  public Optional<TenantConfiguration> resolve(HttpServletRequest request) {
    String host = forwardedHostIfTrusted(request).orElse(request.getServerName());
    String path = request.getRequestURI();
    List<TenantConfiguration> matches =
        configuration.tenants().stream().filter(t -> matches(t, host, path)).toList();
    // A path prefix wins from a host name alone (ADR 0031, decision 6).
    return matches.stream()
        .filter(t -> t.matchPathPrefix() != null)
        .findFirst()
        .or(() -> matches.stream().findFirst());
  }

  private boolean matches(TenantConfiguration tenant, String host, String path) {
    if (tenant.matchHost() == null && tenant.matchPathPrefix() == null) {
      return configuration.tenants().size() == 1;
    }
    boolean hostOk = tenant.matchHost() == null || tenant.matchHost().equalsIgnoreCase(host);
    boolean prefixOk =
        tenant.matchPathPrefix() == null
            || path.equals(tenant.matchPathPrefix())
            || path.startsWith(tenant.matchPathPrefix() + "/");
    return hostOk && prefixOk;
  }

  private Optional<String> forwardedHostIfTrusted(HttpServletRequest request) {
    String forwarded = request.getHeader("X-Forwarded-Host");
    if (forwarded == null || forwarded.isBlank()) {
      return Optional.empty();
    }
    String remote = request.getRemoteAddr();
    boolean trusted =
        configuration.trustedProxies().contains(remote)
            || "127.0.0.1".equals(remote)
            || "0:0:0:0:0:0:0:1".equals(remote);
    return trusted ? Optional.of(forwarded.split(",")[0].trim()) : Optional.empty();
  }
}
