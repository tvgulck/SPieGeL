package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.DCAT;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code portal} endpoint (FR-HTML-08): the portal page on the umbrella domain's host name,
 * listing every published domain — from the tenant configuration — with its name, a short
 * description and a link to its own front page. As HTML it renders the {@code portal} template; in
 * an RDF format it serves the same list as a {@code dcat:Catalog} whose datasets are the domains.
 * The page language is negotiated like any HTML page (feature 012).
 */
public class PortalEndpointHandler {

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final List<TenantConfiguration> allTenants;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;

  public PortalEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      List<TenantConfiguration> allTenants,
      SpringTemplateEngine templateEngine) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.allTenants = allTenants;
    this.templateEngine = templateEngine;
  }

  /** Handles a request for this portal page. */
  public ResponseEntity<?> serve(HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON, HTML) is"
              + " acceptable to the client",
          true);
    }
    String portalUri = tenant.base() + endpoint.path();
    if (negotiation.html()) {
      LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
      Map<String, Object> view = portalModel(portalUri, language);
      // FR-HTML-17 (feature 021): Open Graph tags and the schema.org DataCatalog block translated
      // from the portal's DCAT facts.
      HtmlEmbed.enrichFindability(
          view, portalModel(portalUri), request, portalUri, tenant, "website");
      String html = templateEngine.process("portal", new Context(Locale.ENGLISH, view));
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
              .header("Content-Security-Policy", "default-src 'self'; script-src 'unsafe-inline'");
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
    Model model = portalModel(portalUri);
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

  /** The portal template model: the portal URI, its language and the list of domains. */
  private Map<String, Object> portalModel(String portalUri, LanguageNegotiator.Selection language) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("portalUri", portalUri);
    view.put("pageLang", language.language());
    view.put(
        "title",
        tenant.dataset() != null && tenant.dataset().title() != null
            ? tenant.dataset().title()
            : tenant.id());
    view.put(
        "description",
        tenant.dataset() != null && tenant.dataset().description() != null
            ? tenant.dataset().description()
            : "");
    view.put("domains", domainsOf());
    return view;
  }

  /**
   * The domains of the portal: every configured tenant with name, description and front-page URL.
   */
  private List<Map<String, String>> domainsOf() {
    List<Map<String, String>> domains = new ArrayList<>();
    for (TenantConfiguration other : allTenants) {
      Map<String, String> domain = new LinkedHashMap<>();
      domain.put(
          "name",
          other.dataset() != null && other.dataset().title() != null
              ? other.dataset().title()
              : other.id());
      domain.put(
          "description",
          other.dataset() != null && other.dataset().description() != null
              ? other.dataset().description()
              : "");
      domain.put("url", other.base() + "/");
      domains.add(domain);
    }
    return domains;
  }

  /**
   * The portal as RDF: a dcat:Catalog whose datasets are the domains, linked by dcat:landingPage.
   */
  private Model portalModel(String portalUri) {
    Model model = ModelFactory.createDefaultModel();
    model.setNsPrefix("dcat", DCAT.getURI());
    model.setNsPrefix("dct", DCTerms.getURI());
    Resource catalog = model.createResource(portalUri);
    model.add(catalog, RDF.type, DCAT.Catalog);
    for (TenantConfiguration other : allTenants) {
      Resource domain = model.createResource(other.base() + "/");
      model.add(catalog, DCAT.dataset, domain);
      model.add(domain, RDF.type, DCAT.Dataset);
      String title =
          other.dataset() != null && other.dataset().title() != null
              ? other.dataset().title()
              : other.id();
      model.add(domain, DCTerms.title, model.createLiteral(title));
      if (other.dataset() != null && other.dataset().description() != null) {
        model.add(domain, DCTerms.description, model.createLiteral(other.dataset().description()));
      }
      model.add(domain, DCAT.landingPage, model.createResource(other.base() + "/"));
    }
    return model;
  }
}
