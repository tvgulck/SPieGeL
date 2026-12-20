package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * The {@code /robots.txt} of one tenant (FR-HTML-16, ADR 0019): in production it names the sitemap
 * and excludes {@code /sparql} and the paged lists ({@code ?_property=…}, {@code ?_inverse=…}) but
 * never the format variants; outside production it excludes everything by default, so a staging
 * deployment is not indexed.
 */
public class RobotsTxtHandler {

  /** The path of the robots file on every tenant's host. */
  public static final String PATH = "/robots.txt";

  private final TenantConfiguration tenant;
  private final boolean production;

  public RobotsTxtHandler(TenantConfiguration tenant, boolean production) {
    this.tenant = tenant;
    this.production = production;
  }

  /** Handles a request for {@code /robots.txt} of this tenant. */
  public ResponseEntity<?> serve(HttpServletRequest request) {
    String body =
        production
            ? "User-agent: *\n"
                + "Disallow: /sparql\n"
                + "Disallow: /*?_*\n"
                + "Sitemap: "
                + tenant.base()
                + SitemapHandler.PATH
                + "\n"
            : "User-agent: *\nDisallow: /\n";
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(MediaType.TEXT_PLAIN)
            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=3600");
    if (HttpMethod.HEAD.matches(request.getMethod())) {
      return response.body(null);
    }
    return response.body(body);
  }
}
