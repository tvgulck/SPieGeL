package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.apache.commons.rdf.api.RDFTerm;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * The sitemap of one tenant at {@code /sitemap.xml} (FR-HTML-16, ADR 0019): the {@code doc} URIs of
 * its entry points — the front page plus every subject of the tenant's sitemap queries (by default
 * catalogues, datasets, concept schemes, collections and classes), mapped from their resource URI
 * to their document URI. The queries run once per boot at the public access level, bounded, and the
 * result is cached (NFR-OPS-03); every entry carries the release date as {@code lastmod} — the
 * tenant's configured release date (FR-META-01, feature 025), falling back to the compute date when
 * the tenant configures none. Without a data source the sitemap lists the front page only.
 */
public class SitemapHandler {

  /** The path of the sitemap on every tenant's host. */
  public static final String PATH = "/sitemap.xml";

  private static final MediaType SITEMAP_MEDIA_TYPE = MediaType.APPLICATION_XML;

  private final TenantConfiguration tenant;
  private final DataSourceBinding binding;
  private final Function<String, String> resourceToDocument;

  /** The entry-point document URIs of this boot, computed once (NFR-OPS-03). */
  private final Map<String, List<String>> cache = new ConcurrentHashMap<>();

  public SitemapHandler(
      TenantConfiguration tenant,
      DataSourceBinding binding,
      Function<String, String> resourceToDocument) {
    this.tenant = tenant;
    this.binding = binding;
    this.resourceToDocument = resourceToDocument;
  }

  /** Handles a request for {@code /sitemap.xml} of this tenant. */
  public ResponseEntity<?> serve(HttpServletRequest request) {
    List<String> urls = cache.computeIfAbsent(tenant.id(), id -> computeEntries());
    StringBuilder xml = new StringBuilder();
    xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    xml.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
    String lastmod = lastmod();
    for (String url : urls) {
      xml.append("<url><loc>")
          .append(escapeXml(url))
          .append("</loc><lastmod>")
          .append(lastmod)
          .append("</lastmod></url>\n");
    }
    xml.append("</urlset>\n");
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(SITEMAP_MEDIA_TYPE)
            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=3600")
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*");
    // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, xml.toString());
  }

  /**
   * The {@code lastmod} of every entry (FR-HTML-16): the tenant's configured release date
   * (FR-META-01, feature 025), so the sitemap is cached per data version, falling back to the
   * compute date when the tenant configures none.
   */
  private String lastmod() {
    TenantConfiguration.DatasetMetadata dataset = tenant.dataset();
    if (dataset != null && dataset.releaseDate() != null) {
      return dataset.releaseDate().toString();
    }
    return LocalDate.now().toString();
  }

  /** The entry points: the front page, then every sitemap-query subject as a document URI. */
  private List<String> computeEntries() {
    LinkedHashSet<String> urls = new LinkedHashSet<>();
    for (EndpointConfiguration e : tenant.endpoints()) {
      if (e.kind() == EndpointConfiguration.Kind.PAGE) {
        urls.add(tenant.base() + e.path());
      }
    }
    if (urls.isEmpty()) {
      urls.add(tenant.base() + "/");
    }
    if (binding != null) {
      for (TenantConfiguration.Block query : tenant.sitemapQueries()) {
        try {
          QueryPolicy.check(tenant, query.query());
          QueryResult result =
              binding
                  .queryPort()
                  .execute(
                      UserContext.of("anonymous", Set.of()),
                      query.query(),
                      binding.timeout(),
                      Math.min(query.limit(), binding.maxResults()));
          if (result.form() != QueryResult.Form.SELECT) {
            continue;
          }
          for (Map<String, RDFTerm> row : result.rows()) {
            RDFTerm subject = row.values().iterator().next();
            if (subject instanceof org.apache.commons.rdf.api.IRI iri) {
              String docUri = resourceToDocument.apply(iri.getIRIString());
              if (docUri != null) {
                urls.add(docUri);
              }
            }
          }
        } catch (Exception e) {
          // A failed entry-point query is skipped; the rest of the sitemap still serves.
        }
      }
    }
    return new ArrayList<>(urls);
  }

  private static String escapeXml(String value) {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;");
  }
}
