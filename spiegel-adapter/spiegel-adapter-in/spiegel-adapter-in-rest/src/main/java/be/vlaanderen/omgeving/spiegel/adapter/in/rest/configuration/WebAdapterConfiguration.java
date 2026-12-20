package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import java.util.List;

/**
 * The configuration of the web adapter: the tenants it serves and the addresses of the reverse
 * proxies whose {@code X-Forwarded-*} headers it trusts (ADR 0022, FR-1).
 *
 * @param tenants the tenants, matched per request by host name or path prefix
 * @param trustedProxies remote addresses (IPs) allowed to set {@code X-Forwarded-Host}; loopback is
 *     always trusted
 * @param production whether this deployment is production (FR-HTML-16): outside production {@code
 *     robots.txt} excludes everything; in production it names the sitemap and excludes {@code
 *     /sparql} and the paged lists
 */
public record WebAdapterConfiguration(
    List<TenantConfiguration> tenants, List<String> trustedProxies, boolean production) {

  /** Constructor for a non-production deployment. */
  public WebAdapterConfiguration(List<TenantConfiguration> tenants, List<String> trustedProxies) {
    this(tenants, trustedProxies, false);
  }
}
