package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;

/**
 * The machine-readable form of an HTML page (FR-HTML-04): the subject IRI in the markup ({@code
 * about}), a {@code <link rel="alternate">} per RDF representation, and the description embedded as
 * JSON-LD in a {@code <script type="application/ld+json">} block, so scripts, browser extensions
 * and search engines can use the data without reading the visible text.
 */
public final class HtmlEmbed {

  private HtmlEmbed() {}

  /**
   * Adds {@code subjectUri}, {@code alternates} (one {@code {type, href}} per offered format,
   * including the HTML page itself) and {@code jsonld} (the model serialised as JSON-LD, safe to
   * embed in a script element) to the template view.
   */
  public static void enrich(
      Map<String, Object> view,
      Model model,
      HttpServletRequest request,
      String subjectUri,
      TenantConfiguration tenant) {
    view.put("subjectUri", subjectUri);
    // FR-HTML-16: every page names its canonical URL.
    view.put("canonicalUri", tenant.base() + request.getRequestURI());
    List<Map<String, String>> alternates = new ArrayList<>();
    String base = tenant.base() + request.getRequestURI();
    for (RdfFormat format : RdfFormat.values()) {
      Map<String, String> alternate = new LinkedHashMap<>();
      alternate.put("type", format.mediaType().toString());
      alternate.put("href", base + format.suffix());
      alternates.add(alternate);
    }
    Map<String, String> html = new LinkedHashMap<>();
    html.put("type", ContentNegotiator.HTML_MEDIA_TYPE.toString());
    html.put("href", base + "." + ContentNegotiator.HTML_TOKEN);
    alternates.add(html);
    view.put("alternates", alternates);
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    RDFDataMgr.write(buffer, model, Lang.JSONLD);
    // Escape "</" so a literal can never close the script element early.
    String jsonLd = new String(buffer.toByteArray(), StandardCharsets.UTF_8).replace("</", "<\\/");
    view.put("jsonld", jsonLd);
  }
}
