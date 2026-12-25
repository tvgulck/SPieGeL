package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.net.URI;
import java.util.HashSet;
import java.util.Set;

/**
 * The Content-Security-Policy of the server-rendered HTML pages (NFR-UI-03).
 *
 * <p>Feature 024 (FR-HTML-14): next to {@code default-src 'self'} and {@code script-src
 * 'unsafe-inline'} (the embedded JSON-LD block of FR-HTML-04), the pages that render a description
 * carry an {@code img-src} directive: {@code 'self'} plus the host names the tenant configures as
 * its image hosts, so the images of a subject page may be served from another host.
 *
 * <p>Feature 053 (FR-HTML-06, phase 1): a page that carries the interactive map island also allows
 * the pinned map library host in {@code script-src} and the tenant's tile host in {@code img-src} —
 * only on that page, so a page without geometry keeps its policy exactly as before.
 *
 * <p>Feature 053 amendment (2026-12-24, marker-stylesheet/CSP phase): the island page also loads
 * the library's stylesheet from the tenant's pinned {@code stylesheetUrl}, so the stylesheet host
 * joins the policy in {@code style-src} (the {@code <link rel="stylesheet">} itself) and in {@code
 * img-src} — Leaflet resolves its marker images relative to the CSS URL. The library host stays in
 * {@code script-src} and the tile host in {@code img-src}; on an island page no host source appears
 * twice within one directive (first-seen deduplication across the image hosts, the tile host and
 * the stylesheet host), and a page without an island keeps its policy byte-identical — the legacy
 * image-host append behaviour, duplicates and whitespace handling included.
 */
public final class ContentSecurityPolicy {

  private ContentSecurityPolicy() {}

  /**
   * The policy of a page that renders a description: {@code default-src 'self'; script-src
   * 'unsafe-inline'; img-src 'self'} followed by the tenant's configured image hosts.
   */
  public static String of(TenantConfiguration tenant) {
    return of(tenant, false);
  }

  /**
   * The policy of a page that renders a description, with the interactive map island of feature 053
   * when the page carries one: the host of the tenant's pinned map library in {@code script-src},
   * the host of the pinned stylesheet in {@code style-src} and {@code img-src} (the marker images
   * resolve relative to the CSS URL) and the tenant's tile host in {@code img-src}. Without an
   * island ({@code interactiveMap} false) the policy is exactly the one of {@link
   * #of(TenantConfiguration)}.
   */
  public static String of(TenantConfiguration tenant, boolean interactiveMap) {
    StringBuilder policy = new StringBuilder("default-src 'self'; script-src 'unsafe-inline'");
    if (interactiveMap) {
      policy.append(' ').append(hostSource(tenant.mapSettings().libraryUrl()));
      policy
          .append("; style-src 'self'")
          .append(' ')
          .append(hostSource(tenant.mapSettings().stylesheetUrl()));
    }
    policy.append("; img-src 'self'");
    if (!interactiveMap) {
      // The legacy no-island branch, verbatim: the tenant's image hosts are appended exactly as
      // before feature 053 — null and blank hosts skipped, every other host trimmed and appended
      // in configuration order, duplicates included — and no map host is ever added. A page
      // without an island keeps its policy byte-identical to HEAD.
      for (String host : tenant.imageHosts()) {
        if (host != null && !host.isBlank()) {
          policy.append(' ').append(host.trim());
        }
      }
      return policy.toString();
    }
    // The island path: first-seen deduplication across the image hosts, the tile host and the
    // stylesheet host (ADR 0081, 2026-12-24 amendment, decision 3: no host source appears twice
    // within one directive). The first occurrence of a host is appended in order — image hosts
    // first, then the tile host, then the stylesheet host — and every repeat is skipped.
    Set<String> imgSources = new HashSet<>();
    imgSources.add("'self'");
    for (String host : tenant.imageHosts()) {
      if (host != null && !host.isBlank() && imgSources.add(host.trim())) {
        policy.append(' ').append(host.trim());
      }
    }
    if (tenant.mapSettings().tileHost() != null
        && imgSources.add(tenant.mapSettings().tileHost())) {
      policy.append(' ').append(tenant.mapSettings().tileHost());
    }
    String stylesheetHost = hostSource(tenant.mapSettings().stylesheetUrl());
    if (imgSources.add(stylesheetHost)) {
      policy.append(' ').append(stylesheetHost);
    }
    return policy.toString();
  }

  /**
   * The CSP host source of a URL: its scheme and host, with the port when the URL carries one, e.g.
   * {@code https://unpkg.com} for the pinned Leaflet build.
   */
  private static String hostSource(String url) {
    URI uri = URI.create(url);
    String source = uri.getScheme() + "://" + uri.getHost();
    return uri.getPort() < 0 ? source : source + ":" + uri.getPort();
  }
}
