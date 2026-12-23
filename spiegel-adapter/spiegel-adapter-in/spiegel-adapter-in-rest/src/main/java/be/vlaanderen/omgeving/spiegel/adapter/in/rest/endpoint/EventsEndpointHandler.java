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
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code events} endpoint (FR-ES-01 phase 2, feature 038, ADR 0023): the domain's event stream
 * as data — the moves, removals and new versions recorded in the store (FR-URI-11). As HTML it
 * lists the events, each with its date, its type and a link to the affected resource; in an RDF
 * format it serves the same events as a graph — a {@code hydra:Collection} at the endpoint's URI
 * whose members are the events. The tenant's configured event query (its {@code eventStream}) runs
 * once per boot at the public access level on the endpoint's data source, policy-checked like any
 * query, bounded by {@code max-events} and cached for the boot (NFR-OPS-03); a restart refreshes
 * the stream. Without a data source, or when the query fails, the stream reads as empty and the
 * HTML page says so. The page language is negotiated like any HTML page (feature 012).
 */
public class EventsEndpointHandler {

  /** The RDF namespace of the event terms SPieGeL publishes, next to {@code spiegel:removed}. */
  public static final String SPIEGEL_NS = "https://w3id.org/spiegel/ns/";

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final DataSourceBinding binding;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;

  /** The events of this boot; read once, then cached (NFR-OPS-03). */
  private volatile List<Map<String, String>> events;

  private volatile boolean failed;

  public EventsEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.binding = binding;
    this.templateEngine = templateEngine;
  }

  /** Handles a request for this event stream. */
  public ResponseEntity<?> serve(HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON, HTML) is"
              + " acceptable to the client",
          true);
    }
    String eventsUri = tenant.base() + endpoint.path();
    if (negotiation.html()) {
      LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
      Map<String, Object> view = eventsView(eventsUri, language);
      String html = templateEngine.process("events", new Context(Locale.ENGLISH, view));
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
      // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
      // among them the Content-Length of the GET body — and an empty body.
      return HeadContentLength.respond(response, request, html);
    }
    Model model = eventsGraph(eventsUri);
    RdfFormat.Variant variant = negotiation.candidates().get(0);
    ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(variant.mediaType());
    if (negotiation.byAccept()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /** The events template model: the stream URI, its language, the events and a failure note. */
  private Map<String, Object> eventsView(String eventsUri, LanguageNegotiator.Selection language) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("eventsUri", eventsUri);
    view.put("pageLang", language.language());
    view.put(
        "title",
        tenant.dataset() != null && tenant.dataset().title() != null
            ? tenant.dataset().title()
            : tenant.id());
    view.put("events", eventsOf());
    view.put("failed", failed());
    return view;
  }

  /**
   * The events of the stream: the tenant's configured query run once per boot at the public access
   * level, bounded by {@code max-events} and cached (NFR-OPS-03). Each event holds the affected
   * resource's URI, its optional date and its type ({@code "event"} when the query binds no {@code
   * ?type}).
   */
  private List<Map<String, String>> eventsOf() {
    List<Map<String, String>> cached = events;
    if (cached == null) {
      cached = readEvents();
      events = cached;
    }
    return cached;
  }

  private boolean failed() {
    eventsOf();
    return failed;
  }

  private List<Map<String, String>> readEvents() {
    if (binding == null) {
      failed = true;
      return List.of();
    }
    try {
      TenantConfiguration.EventStream stream = tenant.eventStream();
      QueryPolicy.check(tenant, stream.query());
      QueryResult result =
          binding
              .queryPort()
              .execute(
                  UserContext.of("anonymous", Set.of()),
                  stream.query(),
                  binding.timeout(),
                  Math.min(stream.maxEvents(), binding.maxResults()));
      if (result.form() != QueryResult.Form.SELECT) {
        failed = true;
        return List.of();
      }
      List<Map<String, RDFTerm>> rows = result.rows();
      if (rows.isEmpty()) {
        failed = false;
        return List.of();
      }
      // The first variable is the affected resource; ?date and ?type are optional.
      String subjectVar =
          rows.get(0).containsKey("s") ? "s" : rows.get(0).keySet().iterator().next();
      List<Map<String, String>> read = new ArrayList<>();
      for (Map<String, RDFTerm> row : rows) {
        if (!(row.get(subjectVar) instanceof IRI iri)) {
          continue;
        }
        Map<String, String> event = new LinkedHashMap<>();
        event.put("uri", iri.getIRIString());
        event.put("date", lexicalFormOf(row.get("date")));
        String type = lexicalFormOf(row.get("type"));
        event.put("type", type == null || type.isBlank() ? "event" : type);
        read.add(event);
      }
      failed = false;
      return read;
    } catch (Exception e) {
      failed = true;
      return List.of();
    }
  }

  /** The lexical form of a literal term, the IRI string of an IRI, or {@code null}. */
  private static String lexicalFormOf(RDFTerm term) {
    if (term instanceof Literal literal) {
      return literal.getLexicalForm();
    }
    if (term instanceof IRI iri) {
      return iri.getIRIString();
    }
    return null;
  }

  /**
   * The stream as RDF: a {@code hydra:Collection} at the endpoint's URI whose members are the
   * events, each a {@code spiegel:Event} with its type ({@code spiegel:eventType}), its optional
   * date ({@code dct:date}) and a link to the affected resource ({@code spiegel:about}). The event
   * nodes are blank nodes: SPieGeL adds no triples about the affected resources themselves (ADR
   * 0023, decision 3).
   */
  private Model eventsGraph(String eventsUri) {
    Model model = ModelFactory.createDefaultModel();
    model.setNsPrefix("hydra", HydraListPage.NS);
    model.setNsPrefix("spiegel", SPIEGEL_NS);
    model.setNsPrefix("dct", DCTerms.getURI());
    Resource collection = model.createResource(eventsUri);
    model.add(collection, RDF.type, model.createResource(HydraListPage.NS + "Collection"));
    Property member = model.createProperty(HydraListPage.NS + "member");
    Property eventType = model.createProperty(SPIEGEL_NS + "eventType");
    Property about = model.createProperty(SPIEGEL_NS + "about");
    for (Map<String, String> event : eventsOf()) {
      Resource node = model.createResource();
      model.add(collection, member, node);
      model.add(node, RDF.type, model.createResource(SPIEGEL_NS + "Event"));
      model.add(node, eventType, model.createLiteral(event.get("type")));
      model.add(node, about, model.createResource(event.get("uri")));
      if (event.get("date") != null && !event.get("date").isBlank()) {
        model.add(node, DCTerms.date, model.createLiteral(event.get("date")));
      }
    }
    return model;
  }
}
