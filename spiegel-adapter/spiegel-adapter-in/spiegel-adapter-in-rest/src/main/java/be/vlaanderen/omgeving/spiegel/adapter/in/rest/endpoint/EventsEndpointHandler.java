package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceResolver;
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
 *
 * <p>Next to the {@code hydra:Collection} of feature 038, the RDF answer carries the LDES/TREE
 * profile of feature 051 (ADR 0078), additively: the stream is also an {@code ldes:EventStream},
 * its members are linked with {@code tree:member}, and a {@code tree:view} node reuses the Hydra
 * page links as {@code tree:next}/{@code tree:previous}. The RDF stream is paged over the boot's
 * cached events with {@code _page} (parsed like a query collection, feature 042) and the tenant's
 * page size; the HTML page is unchanged and lists the boot's events whole.
 *
 * <p>Feature 083 (ADR 0111) adds the TREE/LDES collection metadata on top, additively: the stream
 * is also typed {@code tree:Collection} and, when it has members, links with {@code tree:shape} and
 * {@code ldes:shape} to an inline SHACL shape of its members. The placeholder {@code spiegel:}
 * event vocabulary, the endpoint, its configuration and the HTML page are deliberately unchanged.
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
      Map<String, Object> view =
          eventsView(eventsUri, language, LicenceResolver.licenceOf(request));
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
    // Feature 051 (ADR 0078): the RDF stream is paged over the boot's cached events — {@code
    // _page=N} as on a query collection (feature 042), the tenant's page size — and carries the
    // LDES/TREE profile. The HTML branch above is unchanged and ignores {@code _page}.
    ListRequest list = ListRequest.ofPage(request);
    Model model = eventsGraph(eventsUri, list);
    RdfFormat.Variant variant = negotiation.candidates().get(0);
    ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(variant.mediaType());
    if (negotiation.byAccept()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /**
   * The events template model: the stream URI, its language, the caller-resolved licence (ADR 0120
   * decision 6, approved 2026-12-25), the events and a failure note.
   */
  private Map<String, Object> eventsView(
      String eventsUri, LanguageNegotiator.Selection language, String licence) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("eventsUri", eventsUri);
    view.put("pageLang", language.language());
    // FR-META-02 (ADR 0120 decision 6, approved 2026-12-25): the caller-resolved footer licence.
    view.put("licence", licence);
    view.put(
        "title",
        tenant.dataset() != null && tenant.dataset().title() != null
            ? tenant.dataset().title()
            : tenant.id());
    // Feature 089 (ADR 0117, decision 4; AC-2.2): the skip link's text comes from the interface
    // text bundles of the negotiated page language, carried on a texts map like on the other
    // templates. The remaining fixed chrome of this template stays phased per family (ADR 0102,
    // decision 5).
    InterfaceTexts texts = InterfaceTexts.of(language.language());
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    view.put("texts", textLabels);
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
   * One page of the stream as RDF: a {@code hydra:Collection} at the page's URI (the endpoint's URI
   * plus the canonical {@code _page} parameter, the bare URI on the first page) whose members are
   * the page's events, each a {@code spiegel:Event} with its type ({@code spiegel:eventType}), its
   * optional date ({@code dct:date}) and a link to the affected resource ({@code spiegel:about}).
   * The event nodes are blank nodes: SPieGeL adds no triples about the affected resources
   * themselves (ADR 0023, decision 3). Next to the Hydra shape the page carries the LDES/TREE
   * profile of feature 051 and the collection metadata of feature 083 ({@link LdesTreePage}). The
   * events are paged over the boot's cached list with the tenant's page size — the query itself
   * still runs once per boot, bounded by {@code max-events}.
   */
  private Model eventsGraph(String eventsUri, ListRequest list) {
    Model model = ModelFactory.createDefaultModel();
    model.setNsPrefix("hydra", HydraListPage.NS);
    model.setNsPrefix("spiegel", SPIEGEL_NS);
    model.setNsPrefix("dct", DCTerms.getURI());
    model.setNsPrefix("ldes", LdesTreePage.LDES_NS);
    model.setNsPrefix("tree", LdesTreePage.TREE_NS);
    model.setNsPrefix("sh", LdesTreePage.SH_NS);
    List<Map<String, String>> stream = eventsOf();
    String collectionUri = list.uri(eventsUri);
    Resource collection = model.createResource(collectionUri);
    model.add(collection, RDF.type, model.createResource(HydraListPage.NS + "Collection"));
    // The page's slice of the boot's cached events, with the tenant's page size (feature 051); a
    // page beyond the last event answers an empty page.
    int pageSize = tenant.pageSize();
    long from = (long) (list.page() - 1) * pageSize;
    int to = (int) Math.min(from + pageSize, stream.size());
    List<Map<String, String>> page =
        from >= stream.size() ? List.of() : stream.subList((int) from, to);
    boolean hasNext = to < stream.size();
    Property member = model.createProperty(HydraListPage.NS + "member");
    Property eventType = model.createProperty(SPIEGEL_NS + "eventType");
    Property about = model.createProperty(SPIEGEL_NS + "about");
    List<Resource> members = new ArrayList<>();
    for (Map<String, String> event : page) {
      Resource node = model.createResource();
      members.add(node);
      model.add(collection, member, node);
      model.add(node, RDF.type, model.createResource(SPIEGEL_NS + "Event"));
      model.add(node, eventType, model.createLiteral(event.get("type")));
      model.add(node, about, model.createResource(event.get("uri")));
      if (event.get("date") != null && !event.get("date").isBlank()) {
        model.add(node, DCTerms.date, model.createLiteral(event.get("date")));
      }
    }
    boolean timestamped =
        stream.stream()
            .anyMatch(event -> event.get("date") != null && !event.get("date").isBlank());
    LdesTreePage.render(
        model, collectionUri, members, list, eventsUri, hasNext, !stream.isEmpty(), timestamped);
    return model;
  }
}
