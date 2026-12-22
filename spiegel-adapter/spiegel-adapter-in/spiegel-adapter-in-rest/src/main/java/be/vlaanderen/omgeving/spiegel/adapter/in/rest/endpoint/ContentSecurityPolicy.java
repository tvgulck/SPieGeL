package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;

/**
 * The Content-Security-Policy of the server-rendered HTML pages (NFR-UI-03).
 *
 * <p>Feature 024 (FR-HTML-14): next to {@code default-src 'self'} and {@code script-src
 * 'unsafe-inline'} (the embedded JSON-LD block of FR-HTML-04), the pages that render a description
 * carry an {@code img-src} directive: {@code 'self'} plus the host names the tenant configures as
 * its image hosts, so the images of a subject page may be served from another host.
 */
public final class ContentSecurityPolicy {

  private ContentSecurityPolicy() {}

  /**
   * The policy of a page that renders a description: {@code default-src 'self'; script-src
   * 'unsafe-inline'; img-src 'self'} followed by the tenant's configured image hosts.
   */
  public static String of(TenantConfiguration tenant) {
    StringBuilder policy =
        new StringBuilder("default-src 'self'; script-src 'unsafe-inline'; img-src 'self'");
    for (String host : tenant.imageHosts()) {
      if (host != null && !host.isBlank()) {
        policy.append(' ').append(host.trim());
      }
    }
    return policy.toString();
  }
}
