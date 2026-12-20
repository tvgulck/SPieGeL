package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code page} endpoint (FR-HTML-02, ADR 0031 decision 13: a tenant that configures no
 * endpoints gets a page at {@code /}): the domain's front page. As HTML it shows the tenant's
 * title, description and licence (from the dataset metadata, feature 006) and links to the dataset
 * description, the SPARQL endpoints and the document scheme; in an RDF format it serves the same
 * dataset description as {@code /.well-known/void}. The page language is negotiated like any HTML
 * page (feature 012).
 */
public class PageEndpointHandler {

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;

  public PageEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      SpringTemplateEngine templateEngine) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.templateEngine = templateEngine;
  }

  /** Handles a request for this page. */
  public ResponseEntity<?> serve(HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON, HTML) is"
              + " acceptable to the client",
          true);
    }
    String pageUri = tenant.base() + endpoint.path();
    if (negotiation.html()) {
      LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
      String html =
          templateEngine.process(
              "frontpage", new Context(Locale.ENGLISH, frontPageModel(pageUri, language)));
      ResponseEntity.BodyBuilder response =
          ResponseEntity.ok()
              .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
              .header(HttpHeaders.CONTENT_LANGUAGE, language.language())
              .header(
                  HttpHeaders.LINK,
                  "<"
                      + tenant.base()
                      + DatasetDescriptionHandler.PATH
                      + ">; rel=\"describedby\"; type=\"text/turtle\"")
              .header("Content-Security-Policy", "default-src 'self'");
      if (language.byHeader()) {
        response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
      }
      if (negotiation.byAccept()) {
        response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
      }
      if (HttpMethod.HEAD.matches(request.getMethod())) {
        return response.body(null);
      }
      return response.body(html);
    }
    // An RDF request for the front page gets the dataset description.
    Model model =
        DatasetDescriptionHandler.datasetModel(
            tenant, tenant.base() + DatasetDescriptionHandler.PATH);
    RdfFormat.Variant variant = negotiation.candidates().get(0);
    ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(variant.mediaType());
    if (negotiation.byAccept()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    if (HttpMethod.HEAD.matches(request.getMethod())) {
      return response.body(null);
    }
    return response.body(model);
  }

  /** The front-page template model: title, description, licence, page language and the links. */
  private Map<String, Object> frontPageModel(
      String pageUri, LanguageNegotiator.Selection language) {
    Map<String, Object> view = new LinkedHashMap<>();
    TenantConfiguration.DatasetMetadata dataset = tenant.dataset();
    view.put("pageUri", pageUri);
    view.put("pageLang", language.language());
    view.put("title", dataset != null && dataset.title() != null ? dataset.title() : tenant.id());
    view.put(
        "description",
        dataset != null && dataset.description() != null ? dataset.description() : "");
    view.put(
        "licence",
        dataset != null && dataset.licence() != null ? dataset.licence().toString() : null);
    view.put("links", linksOf());
    return view;
  }

  /**
   * The links of the front page: the dataset description, the SPARQL endpoints, the doc scheme and
   * the tenant's example queries (FR-SPARQL-04), each opening in the editor through its URL.
   */
  private List<Map<String, String>> linksOf() {
    List<Map<String, String>> links = new ArrayList<>();
    links.add(link("Dataset description", tenant.base() + DatasetDescriptionHandler.PATH));
    String sparqlPath = null;
    for (EndpointConfiguration e : tenant.endpoints()) {
      if (e.kind() == EndpointConfiguration.Kind.SPARQL) {
        sparqlPath = e.path();
        links.add(link("SPARQL endpoint", tenant.base() + e.path()));
      }
      if (e.kind() == EndpointConfiguration.Kind.DOCUMENT) {
        links.add(link("Documents", tenant.base() + e.path()));
      }
      if (e.kind() == EndpointConfiguration.Kind.REDIRECT) {
        links.add(link("Identifier redirects", tenant.base() + e.path()));
      }
    }
    if (sparqlPath != null) {
      for (TenantConfiguration.ExampleQuery example : tenant.examples()) {
        links.add(
            link(
                "Example: " + example.name(),
                tenant.base()
                    + sparqlPath
                    + "?query="
                    + UriUtils.encodeQueryParam(example.query(), StandardCharsets.UTF_8)));
      }
    }
    return links;
  }

  private static Map<String, String> link(String label, String uri) {
    Map<String, String> link = new LinkedHashMap<>();
    link.put("label", label);
    link.put("uri", uri);
    return link;
  }
}
