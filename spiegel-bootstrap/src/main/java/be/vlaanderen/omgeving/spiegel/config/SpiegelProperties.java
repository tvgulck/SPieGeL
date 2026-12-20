package be.vlaanderen.omgeving.spiegel.config;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Root of the YAML configuration under the {@code spiegel} prefix.
 *
 * <p>Data sources are declared once and shared between tenants; every tenant has a public {@code
 * base}, an optional {@code match} rule and its endpoints. See ADR 0028 and ADR 0031.
 *
 * @param dataSources the data sources by name, shared between tenants
 * @param tenants the tenants by name
 * @param trustedProxies remote addresses allowed to set {@code X-Forwarded-*} headers (AC-1.10)
 * @param production whether this deployment is production (FR-HTML-16): outside production {@code
 *     robots.txt} excludes everything by default; in production it names the sitemap. False when
 *     not configured
 */
@ConfigurationProperties(prefix = "spiegel")
public record SpiegelProperties(
    Map<String, DataSourceProperties> dataSources,
    Map<String, TenantProperties> tenants,
    List<String> trustedProxies,
    Boolean production) {

  public SpiegelProperties {
    if (trustedProxies == null) {
      trustedProxies = List.of();
    }
  }

  /** Whether this deployment is production; {@code false} when not configured. */
  public boolean isProduction() {
    return Boolean.TRUE.equals(production);
  }
}
