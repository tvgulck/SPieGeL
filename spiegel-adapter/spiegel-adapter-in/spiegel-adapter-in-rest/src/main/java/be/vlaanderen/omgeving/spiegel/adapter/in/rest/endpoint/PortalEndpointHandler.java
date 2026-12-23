package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.DCAT;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code portal} endpoint (FR-HTML-08): the portal page on the umbrella domain's host name,
 * listing every published domain with its name, a short description and a link to its own front
 * page. The list is discovered, not maintained by hand: its source is the tenant's {@code
 * portalSource} — the tenant configuration (feature 019), the umbrella tenant's own catalogue
 * (feature 026, queried once per boot at the public access level, bounded and cached), or both,
 * merged by URI. Domains published by other services — not tenants of this deployment — are added
 * as configured entries (the tenant's {@code portalEntries}, FR-HTML-08 feature 033) and listed in
 * every source mode, merged by URI like the other domains. As HTML it renders the {@code portal}
 * template; in an RDF format it serves the same list as a {@code dcat:Catalog} whose datasets are
 * the domains. A failing catalogue query falls back to the configured tenants with a note on the
 * page. The page language is negotiated like any HTML page (feature 012).
 */
public class PortalEndpointHandler {

  /** The maximum number of domains discovered from the catalogue in one boot. */
  private static final int MAX_DISCOVERED_DOMAINS = 100;

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final List<TenantConfiguration> allTenants;
  private final DataSourceBinding binding;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;

  /** The domains discovered from the catalogue of this boot; computed once, then cached. */
  private volatile List<Map<String, String>> discoveredDomains;

  private volatile boolean discoveryFailed;

  public PortalEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      List<TenantConfiguration> allTenants,
      SpringTemplateEngine templateEngine) {
    this(tenant, endpoint, allTenants, null, templateEngine);
  }

  public PortalEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      List<TenantConfiguration> allTenants,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.allTenants = allTenants;
    this.binding = binding;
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
      // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
      // among them the Content-Length of the GET body — and an empty body.
      return HeadContentLength.respond(response, request, html);
    }
    Model model = portalModel(portalUri);
    RdfFormat.Variant variant = negotiation.candidates().get(0);
    ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(variant.mediaType());
    if (negotiation.byAccept()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /** The portal template model: the portal URI, its language, the domains and a failure note. */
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
    view.put("discoveryFailed", discoveryFailed());
    return view;
  }

  /**
   * The domains of the portal, merged by URI: the configured tenants and/or the domains discovered
   * from the umbrella's catalogue, depending on the tenant's {@code portalSource}, plus the
   * externally published domains the tenant configures as portal entries (FR-HTML-08, feature 033)
   * in every source mode. An entry whose URI is already listed — a configured tenant or a
   * discovered catalogue domain — does not double that domain: the existing entry wins.
   */
  private List<Map<String, String>> domainsOf() {
    Map<String, Map<String, String>> byUri = new LinkedHashMap<>();
    String source = tenant.portalSource();
    if (TenantConfiguration.PORTAL_SOURCE_CONFIGURATION.equals(source)
        || TenantConfiguration.PORTAL_SOURCE_BOTH.equals(source)) {
      for (TenantConfiguration other : allTenants) {
        String url = other.base() + "/";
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
        domain.put("url", url);
        byUri.put(url, domain);
      }
    }
    if (TenantConfiguration.PORTAL_SOURCE_CATALOGUE.equals(source)
        || TenantConfiguration.PORTAL_SOURCE_BOTH.equals(source)) {
      for (Map<String, String> domain : discoveredDomains()) {
        byUri.putIfAbsent(domain.get("url"), domain);
      }
    }
    for (TenantConfiguration.PortalEntry entry : tenant.portalEntries().entries()) {
      Map<String, String> domain = new LinkedHashMap<>();
      domain.put("name", entry.name());
      domain.put("description", entry.description() != null ? entry.description() : "");
      domain.put("url", entry.url().toString());
      byUri.putIfAbsent(domain.get("url"), domain);
    }
    return new ArrayList<>(byUri.values());
  }

  /**
   * The domains discovered from the umbrella tenant's catalogue: the {@code portalQuery} run once
   * per boot at the public access level, bounded and cached (NFR-OPS-03). Each row's subject is a
   * domain, labelled by its optional {@code ?title} and {@code ?description}. A failing query
   * yields an empty list and sets the failure note.
   */
  private List<Map<String, String>> discoveredDomains() {
    List<Map<String, String>> discovered = discoveredDomains;
    if (discovered == null) {
      discovered = discoverDomains();
      discoveredDomains = discovered;
    }
    return discovered;
  }

  private boolean discoveryFailed() {
    discoveredDomains();
    return discoveryFailed;
  }

  private List<Map<String, String>> discoverDomains() {
    if (binding == null) {
      discoveryFailed = true;
      return List.of();
    }
    try {
      QueryPolicy.check(tenant, tenant.portalQuery());
      QueryResult result =
          binding
              .queryPort()
              .execute(
                  UserContext.of("anonymous", Set.of()),
                  tenant.portalQuery(),
                  binding.timeout(),
                  Math.min(MAX_DISCOVERED_DOMAINS, binding.maxResults()));
      if (result.form() != QueryResult.Form.SELECT) {
        discoveryFailed = true;
        return List.of();
      }
      Map<String, Map<String, String>> byUri = new LinkedHashMap<>();
      for (Map<String, RDFTerm> row : result.rows()) {
        RDFTerm subject = row.get("s");
        if (!(subject instanceof org.apache.commons.rdf.api.IRI iri)) {
          continue;
        }
        Map<String, String> domain =
            byUri.computeIfAbsent(
                iri.getIRIString(),
                url -> {
                  Map<String, String> d = new LinkedHashMap<>();
                  d.put("url", url);
                  d.put("name", url);
                  d.put("description", "");
                  return d;
                });
        RDFTerm title = row.get("title");
        if (title instanceof Literal literal && !literal.getLexicalForm().isBlank()) {
          domain.put("name", literal.getLexicalForm());
        }
        RDFTerm description = row.get("description");
        if (description instanceof Literal literal && !literal.getLexicalForm().isBlank()) {
          domain.put("description", literal.getLexicalForm());
        }
      }
      discoveryFailed = false;
      return new ArrayList<>(byUri.values());
    } catch (Exception e) {
      discoveryFailed = true;
      return List.of();
    }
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
    for (Map<String, String> domain : domainsOf()) {
      Resource resource = model.createResource(domain.get("url"));
      model.add(catalog, DCAT.dataset, resource);
      model.add(resource, RDF.type, DCAT.Dataset);
      model.add(resource, DCTerms.title, model.createLiteral(domain.get("name")));
      if (domain.get("description") != null && !domain.get("description").isBlank()) {
        model.add(resource, DCTerms.description, model.createLiteral(domain.get("description")));
      }
      model.add(resource, DCAT.landingPage, model.createResource(domain.get("url")));
    }
    return model;
  }
}
