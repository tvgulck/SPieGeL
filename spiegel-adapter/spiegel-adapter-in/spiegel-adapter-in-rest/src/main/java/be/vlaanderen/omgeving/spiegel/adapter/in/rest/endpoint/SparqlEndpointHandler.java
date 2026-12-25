package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.RdfGraphToJenaMapper;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.EffectiveQuery;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceResolver;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResultStream;
import be.vlaanderen.omgeving.spiegel.application.port.out.StreamingQueryPort;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.jena.query.Query;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.UriUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code sparql} endpoint (FR-SPARQL-01, ADR 0031): a public, read-only SPARQL 1.1 endpoint on
 * the tenant's own data source. GET takes the {@code query} parameter, POST takes it form-encoded
 * or as a direct {@code application/sparql-query} body. A request without a query answers the
 * SPARQL 1.1 Service Description (FR-META-03): an {@code sd:Service} at the endpoint URI with the
 * supported languages and result formats and the tenant's dataset description (feature 006) as its
 * default dataset, negotiated like any description. As HTML that page is the SPARQL editor
 * (FR-SPARQL-03, feature 014): a form pre-filled with a default or example query, the tenant's
 * prefixes as insertable {@code PREFIX} lines and the tenant's example queries (FR-SPARQL-04), each
 * with a URL that opens it in the editor. A query is checked against the tenant's query policy (ADR
 * 0011) before it reaches the store, then run on the endpoint's data source with its time-out and
 * result ceiling, and answered in the negotiated result format (FR-SPARQL-02): SPARQL JSON, XML,
 * CSV and TSV for SELECT and ASK, the RDF formats for CONSTRUCT and DESCRIBE, HTML included
 * (feature 005) — an HTML request gets the results as a table with clickable IRIs. The tenant's
 * prefixes are also published in the service description as SHACL {@code sh:prefix} and {@code
 * sh:namespace} declarations (FR-SPARQL-03).
 *
 * <p>Feature 081 (NFR-PERF-03, ADR 0109): when the data source's port can stream ({@link
 * StreamingQueryPort}) and the negotiated format is written incrementally, the rows of a SELECT and
 * the triples of a CONSTRUCT/DESCRIBE are written to the response as they arrive from the store,
 * instead of being materialised first. HEAD, ASK, HTML, the service description and the formats
 * that need the whole graph keep the materialised path, byte for byte.
 *
 * <p>Feature 092 (FR-META-02, ADR 0120 decision 5, amendment of 2026-12-25): the licence output
 * follows the effective query. A request without a query is the default-facing service description
 * and carries the tenant default licence — in the composed {@code Link} header of the RDF answers
 * (next to the alternates) and in the model, footer and {@code Link} header of the HTML editor page
 * (next to the {@code describedby}) — for every caller, so the configuration-built model, footer
 * and {@code Link} header stay level-independent; this handler emits neither {@code ETag} nor
 * {@code Cache-Control}. A request with a query is a query result: the HTML editor page carries the
 * caller's resolved licence ({@link LicenceResolver#licenceOf}) in its model, footer and composed
 * {@code Link} header, while the non-HTML and streaming answers keep the licence correction of
 * {@code LicenceLinkFilter}. Every composed {@code Link} header preserves the existing alternates
 * and {@code describedby} and carries at most one {@code rel="license"}.
 */
public class SparqlEndpointHandler {

  /** The SPARQL 1.1 Protocol media types for query results (FR-SPARQL-02). */
  public static final MediaType RESULTS_JSON =
      MediaType.parseMediaType("application/sparql-results+json");

  public static final MediaType RESULTS_XML =
      MediaType.parseMediaType("application/sparql-results+xml");
  public static final MediaType RESULTS_CSV = MediaType.parseMediaType("text/csv");
  public static final MediaType RESULTS_TSV = MediaType.parseMediaType("text/tab-separated-values");

  /** The media type of a direct SPARQL query POST body (SPARQL 1.1 Protocol). */
  public static final MediaType SPARQL_QUERY = MediaType.parseMediaType("application/sparql-query");

  /** The SPARQL 1.1 Service Description vocabulary (FR-META-03). */
  private static final String SD_NS = "http://www.w3.org/ns/sparql-service-description#";

  /** The SHACL vocabulary, for the prefix declarations of FR-SPARQL-03. */
  private static final String SH_NS = "http://www.w3.org/ns/shacl#";

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final DataSourceBinding binding;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final RdfGraphToJenaMapper graphMapper = new RdfGraphToJenaMapper();
  private final SpringTemplateEngine templateEngine;
  private final VocabularyLabels vocabularyLabels;

  public SparqlEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.binding = binding;
    this.templateEngine = templateEngine;
    // FR-HTML-11 (feature 027): the tenant's vocabulary extracts, parsed once and cached.
    this.vocabularyLabels = VocabularyLabels.load(tenant.labelSources());
  }

  /**
   * Handles a request to this SPARQL endpoint: with a query, or the service description without.
   */
  public ResponseEntity<?> handle(HttpServletRequest request) throws Exception {
    String query = queryOf(request);
    String serviceUri = tenant.base() + endpoint.path();
    if (query == null || query.isBlank()) {
      return serviceDescription(request, serviceUri);
    }
    // ADR 0011: the policy check comes before the result format is negotiated and before any query
    // runs; a violation is a 400 problem.
    Query parsed = QueryPolicy.check(tenant, query);
    // Feature 081 (NFR-PERF-03): stream the result to the client as it arrives when the port and
    // the negotiated format allow it. Everything else keeps the materialised path below.
    if (tryStreamResult(request, query, parsed)) {
      return null;
    }
    QueryResult result =
        binding
            .queryPort()
            .execute(userContextOf(request), query, binding.timeout(), binding.maxResults());
    boolean askOrSelect = parsed.isSelectType() || parsed.isAskType();
    return resultResponse(request, serviceUri, query, result, askOrSelect);
  }

  /**
   * Streams the query result to the response as it arrives from the data source (feature 081,
   * NFR-PERF-03), when three things hold: the port can stream ({@link StreamingQueryPort}), the
   * request is not a HEAD (a HEAD keeps the materialised path, so that it still answers the {@code
   * Content-Length} of its GET, FR-CN-09), and the negotiated format is written incrementally — the
   * SPARQL results formats for a SELECT, N-Triples and Turtle for a CONSTRUCT/DESCRIBE. An ASK, the
   * HTML pages, the formats that need the whole graph (JSON-LD, RDF/XML, RDF/JSON), an unacceptable
   * format (its {@code 406}) and a port that only implements {@link QueryPort} keep the
   * materialised path, byte for byte.
   *
   * <p>The stream is opened before the first byte is written, so a query that fails to start still
   * answers as a normal error response. A failure in the middle of the stream propagates: the
   * response is already committed then, the connection is aborted and the client sees a truncated
   * body — a failed stream is never ended cleanly, so a partial result cannot be mistaken for a
   * complete one.
   *
   * @return {@code true} when the response was written incrementally and the handler returns {@code
   *     null}; {@code false} when the materialised path applies
   */
  private boolean tryStreamResult(HttpServletRequest request, String query, Query parsed)
      throws Exception {
    if (!(binding.queryPort() instanceof StreamingQueryPort streamingPort)) {
      return false;
    }
    if (HttpMethod.HEAD.matches(request.getMethod())) {
      return false;
    }
    String accept = request.getHeader(HttpHeaders.ACCEPT);
    if (parsed.isSelectType()) {
      ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
      // A browser gets the editor page with the results as a table; that page stays materialised.
      if (negotiation.html() && accept != null && !accept.isBlank()) {
        return false;
      }
      MediaType format = resultFormatOf(accept);
      if (format == null) {
        // The 406 of an unacceptable result format is thrown by the materialised path.
        return false;
      }
      streamSelect(request, streamingPort, query, format, accept);
      return true;
    }
    if (parsed.isConstructType() || parsed.isDescribeType()) {
      ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
      // The HTML page and the 406 of an unacceptable format stay on the materialised path.
      if (negotiation.html() || negotiation.candidates().isEmpty()) {
        return false;
      }
      RdfFormat.Variant variant = negotiation.candidates().get(0);
      if (!streamsIncrementally(variant.format())) {
        return false;
      }
      streamTriples(request, streamingPort, query, variant, negotiation);
      return true;
    }
    // ASK is a single boolean: the materialised path answers it.
    return false;
  }

  /**
   * The RDF formats whose serialisation is written triple by triple (feature 081). N-Triples is one
   * triple per line; Turtle is written in its N-Triples subset — full IRIs, one triple per line —
   * because a pretty-printing Turtle writer needs the whole graph. JSON-LD, RDF/XML and RDF/JSON
   * need the whole graph and stay materialised.
   */
  private static boolean streamsIncrementally(RdfFormat format) {
    return format == RdfFormat.N_TRIPLES || format == RdfFormat.TURTLE;
  }

  /** Streams a SELECT result in the negotiated SPARQL results format, flushing after every row. */
  private void streamSelect(
      HttpServletRequest request,
      StreamingQueryPort port,
      String query,
      MediaType format,
      String accept)
      throws Exception {
    QueryResultStream stream =
        port.executeStreaming(
            userContextOf(request), query, binding.timeout(), binding.maxResults());
    HttpServletResponse response = currentResponse();
    response.setStatus(HttpServletResponse.SC_OK);
    response.setContentType(format.toString());
    if (accept != null && !accept.isBlank()) {
      response.setHeader(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    try (stream) {
      writeSelect(stream, format, response.getOutputStream());
    }
  }

  /** Streams a CONSTRUCT/DESCRIBE result as one line per triple, flushing after every triple. */
  private void streamTriples(
      HttpServletRequest request,
      StreamingQueryPort port,
      String query,
      RdfFormat.Variant variant,
      ContentNegotiator.Negotiation negotiation)
      throws Exception {
    QueryResultStream stream =
        port.executeStreaming(
            userContextOf(request), query, binding.timeout(), binding.maxResults());
    HttpServletResponse response = currentResponse();
    response.setStatus(HttpServletResponse.SC_OK);
    response.setContentType(variant.mediaType().toString());
    if (negotiation.byAccept()) {
      response.setHeader(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    try (stream) {
      writeTriples(stream, response.getOutputStream());
    }
  }

  /**
   * The response of the request being handled, from the request attributes the dispatcher servlet
   * binds. The streaming path writes to it directly and returns no {@link ResponseEntity}, so the
   * result reaches the client as it arrives.
   */
  private static HttpServletResponse currentResponse() {
    if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
        && attributes.getResponse() != null) {
      return attributes.getResponse();
    }
    throw new IllegalStateException("No servlet response is bound to the current request");
  }

  /**
   * Writes a SELECT stream in the SPARQL results format, flushing after every row. For the same
   * rows and variables the bytes are the same the materialised path writes.
   */
  private static void writeSelect(QueryResultStream stream, MediaType format, OutputStream out)
      throws IOException {
    List<String> vars = stream.variables();
    if (format == RESULTS_JSON) {
      StringBuilder head = new StringBuilder("{\"head\":{\"vars\":[");
      appendJsonStringArray(head, vars);
      head.append("]},\"results\":{\"bindings\":[");
      write(out, head.toString());
      boolean first = true;
      while (stream.hasNext()) {
        StringBuilder row = new StringBuilder();
        if (!first) {
          row.append(',');
        }
        first = false;
        appendRowJson(row, stream.nextRow(), vars);
        write(out, row.toString());
      }
      write(out, "]}}");
      return;
    }
    if (format == RESULTS_CSV || format == RESULTS_TSV) {
      String separator = format == RESULTS_CSV ? "," : "\t";
      write(out, String.join(separator, vars) + '\n');
      while (stream.hasNext()) {
        write(out, delimitedRow(stream.nextRow(), vars, separator, format == RESULTS_CSV) + '\n');
      }
      return;
    }
    // SPARQL results XML.
    StringBuilder head =
        new StringBuilder(
            "<?xml version=\"1.0\"?><sparql xmlns=\"http://www.w3.org/2005/sparql-results#\">");
    appendXmlHead(head, vars);
    head.append("<results>");
    write(out, head.toString());
    while (stream.hasNext()) {
      StringBuilder row = new StringBuilder();
      appendRowXml(row, stream.nextRow(), vars);
      write(out, row.toString());
    }
    write(out, "</results></sparql>");
  }

  /**
   * Writes a CONSTRUCT/DESCRIBE stream as one N-Triples line per triple, flushing after each. The
   * lines are valid Turtle too: N-Triples is a subset of Turtle.
   */
  private static void writeTriples(QueryResultStream stream, OutputStream out) throws IOException {
    while (stream.hasNext()) {
      Triple triple = stream.nextTriple();
      write(
          out,
          triple.getSubject().ntriplesString()
              + " "
              + triple.getPredicate().ntriplesString()
              + " "
              + triple.getObject().ntriplesString()
              + " .\n");
    }
  }

  /** Writes a piece of the response and flushes it, so the client receives it now. */
  private static void write(OutputStream out, String text) throws IOException {
    out.write(text.getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  /**
   * The query of the request: the {@code query} parameter on GET and form POST, the body on a
   * direct POST. Delegates to {@link EffectiveQuery}, the same effective-query resolution the
   * licence classification in {@link LicenceResolver#isDefaultFacing} uses; the direct POST body is
   * cached as a request attribute there, so the body is never consumed twice.
   */
  private static String queryOf(HttpServletRequest request) throws Exception {
    return EffectiveQuery.of(request);
  }

  /**
   * Answers a request without a query with the SPARQL 1.1 Service Description (FR-META-03), in the
   * negotiated format, HTML included. The answer is default-facing (ADR 0120, decision 5): the RDF
   * responses carry the tenant default licence in their composed {@code Link} header next to the
   * alternates, and the HTML editor page carries it in its model, footer and {@code Link} header
   * next to the {@code describedby} — for every caller, so the configuration-built model stays
   * level-independent.
   */
  private ResponseEntity<?> serviceDescription(HttpServletRequest request, String serviceUri) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON, HTML) is"
              + " acceptable to the client",
          true);
    }
    Model model = serviceModel(serviceUri);
    if (negotiation.html()) {
      return editorPage(request, serviceUri, null, negotiation, null, defaultLicence());
    }
    RdfFormat.Variant variant = negotiation.candidates().get(0);
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(variant.mediaType())
            .header(HttpHeaders.LINK, alternateLinks(request).toArray(new String[0]));
    if (negotiation.byAccept()) {
      response
          .header(HttpHeaders.VARY, HttpHeaders.ACCEPT)
          .header(HttpHeaders.CONTENT_LOCATION, suffixUrl(request, variant.format()));
    }
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /**
   * Builds the sd:Service model: endpoint, languages, result formats, and the dataset description.
   */
  private Model serviceModel(String serviceUri) {
    Model model = org.apache.jena.rdf.model.ModelFactory.createDefaultModel();
    model.setNsPrefix("sd", SD_NS);
    model.setNsPrefix("dct", DCTerms.getURI());
    model.setNsPrefix("sh", SH_NS);
    // FR-SPARQL-03: the tenant's prefixes as SHACL prefix declarations, so editors and other
    // clients can read them.
    tenant.prefixes().entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(
            entry -> {
              org.apache.jena.rdf.model.Resource declaration = model.createResource();
              model.add(declaration, RDF.type, model.createResource(SH_NS + "PrefixDeclaration"));
              model.add(
                  declaration,
                  model.createProperty(SH_NS, "prefix"),
                  model.createLiteral(entry.getKey()));
              model.add(
                  declaration,
                  model.createProperty(SH_NS, "namespace"),
                  model.createResource(entry.getValue()));
            });
    org.apache.jena.rdf.model.Resource service = model.createResource(serviceUri);
    org.apache.jena.rdf.model.Property endpoint = model.createProperty(SD_NS, "endpoint");
    org.apache.jena.rdf.model.Property supportedLanguage =
        model.createProperty(SD_NS, "supportedLanguage");
    org.apache.jena.rdf.model.Property resultFormat = model.createProperty(SD_NS, "resultFormat");
    org.apache.jena.rdf.model.Property feature = model.createProperty(SD_NS, "feature");
    org.apache.jena.rdf.model.Property defaultDataset =
        model.createProperty(SD_NS, "defaultDataset");
    model.add(service, RDF.type, model.createResource(SD_NS + "Service"));
    model.add(service, endpoint, model.createResource(serviceUri));
    model.add(service, supportedLanguage, model.createResource(SD_NS + "SPARQL11Query"));
    model.add(
        service,
        resultFormat,
        model.createResource("http://www.w3.org/ns/formats/SPARQL_Results_JSON"));
    model.add(
        service,
        resultFormat,
        model.createResource("http://www.w3.org/ns/formats/SPARQL_Results_XML"));
    model.add(service, resultFormat, model.createResource("http://www.w3.org/ns/formats/CSV"));
    model.add(service, resultFormat, model.createResource("http://www.w3.org/ns/formats/TSV"));
    for (RdfFormat format : RdfFormat.values()) {
      model.add(service, resultFormat, model.createResource(format.mediaType().toString()));
    }
    model.add(service, feature, model.createResource(SD_NS + "UnionDefaultGraph"));
    // FR-META-01: the dataset description of feature 006 is the endpoint's default dataset.
    org.apache.jena.rdf.model.Resource dataset =
        model.createResource(tenant.base() + DatasetDescriptionHandler.PATH);
    model.add(service, defaultDataset, dataset);
    model.add(dataset, RDF.type, model.createResource(SD_NS + "Dataset"));
    if (tenant.dataset() != null && tenant.dataset().licence() != null) {
      model.add(
          dataset, DCTerms.license, model.createResource(tenant.dataset().licence().toString()));
    }
    return model;
  }

  /** Answers a query in the negotiated result format (FR-SPARQL-02). */
  private ResponseEntity<?> resultResponse(
      HttpServletRequest request,
      String serviceUri,
      String query,
      QueryResult result,
      boolean askOrSelect) {
    String accept = request.getHeader(HttpHeaders.ACCEPT);
    if (askOrSelect) {
      ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
      // A browser (an Accept header that asks for text/html) gets the editor with the results as a
      // table; without an Accept header the SPARQL protocol default stays SPARQL JSON.
      if (negotiation.html() && accept != null && !accept.isBlank()) {
        // FR-META-02 (feature 092, ADR 0120 decision 5): a query result is not default-facing, so
        // the editor page carries the caller's resolved licence in its model, footer and composed
        // Link header.
        return editorPage(
            request, serviceUri, query, negotiation, result, LicenceResolver.licenceOf(request));
      }
      MediaType format = resultFormatOf(accept);
      if (format == null) {
        throw new NotAcceptableException(
            "None of the offered result formats (SPARQL JSON, XML, CSV, TSV) is acceptable to the"
                + " client",
            true);
      }
      ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(format);
      if (accept != null && !accept.isBlank()) {
        response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
      }
      // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
      // among them the Content-Length of the GET body — and an empty body.
      return HeadContentLength.respond(response, request, serializeResults(result, format));
    }
    // CONSTRUCT and DESCRIBE: the RDF formats of FR-CN-01, HTML included.
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON, HTML) is"
              + " acceptable to the client",
          true);
    }
    Model model = graphMapper.toJenaModel(result.graph());
    if (negotiation.html()) {
      // FR-HTML-14 (feature 024): a value of one of the tenant's image properties renders as an
      // <img>. Feature 089 (ADR 0117, decision 2; AC-1.3): the page language is negotiated like on
      // any other HTML page instead of being hardcoded "nl"; the label priority stays as it was.
      LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
      Map<String, Object> view =
          HtmlView.of(
              model,
              serviceUri,
              serviceUri,
              LicenceResolver.licenceOf(request),
              List.of(),
              language.language(),
              tenant.imageProperties(),
              tenant.imageUrlTemplate(),
              tenant.prefixes(),
              vocabularyLabels,
              // FR-HTML-06 (feature 031): the tenant's rendering rules style literal values.
              tenant.renderRules(),
              // FR-HTML-07 (feature 032): the tenant's map viewer link for geometry values.
              tenant.mapSettings().viewerUrlTemplate(),
              tenant.mapSettings().geometryPredicates(),
              // FR-URI-09 (feature 068, phase 3): the tenant's status predicates and successor
              // predicate feed the status banner of a withdrawn or ended resource here too; the
              // page renders byte-identical while the result graph carries no status triple.
              tenant.withdrawnStatus());
      // FR-HTML-04 (feature 017): the result page carries its data as JSON-LD and alternates.
      HtmlEmbed.enrich(view, model, request, serviceUri, tenant);
      String html = templateEngine.process("description", new Context(Locale.ENGLISH, view));
      ResponseEntity.BodyBuilder response =
          ResponseEntity.ok()
              .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
              // img-src allows the tenant's image hosts (FR-HTML-14, feature 024).
              .header("Content-Security-Policy", ContentSecurityPolicy.of(tenant))
              // ADR 0039: every HTML response carries Content-Language; a header-negotiated
              // language also carries Vary: Accept-Language.
              .header(HttpHeaders.CONTENT_LANGUAGE, language.language());
      if (language.byHeader()) {
        response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
      }
      if (negotiation.byAccept()) {
        response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
      }
      // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
      // among them the Content-Length of the GET body — and an empty body.
      return HeadContentLength.respond(response, request, html);
    }
    RdfFormat.Variant variant = negotiation.candidates().get(0);
    ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(variant.mediaType());
    if (negotiation.byAccept()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    if (variant.format() == RdfFormat.JSON_LD) {
      ByteArrayOutputStream buffer = new ByteArrayOutputStream();
      RDFDataMgr.write(buffer, model, Lang.JSONLD);
      return HeadContentLength.respond(response, request, buffer.toByteArray());
    }
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /** The negotiated result format for SELECT and ASK: SPARQL JSON by default. */
  private static MediaType resultFormatOf(String accept) {
    if (accept == null || accept.isBlank() || accept.contains("*/*")) {
      return RESULTS_JSON;
    }
    if (accept.contains(RESULTS_JSON.toString()) || accept.contains("application/json")) {
      return RESULTS_JSON;
    }
    if (accept.contains(RESULTS_XML.toString())) {
      return RESULTS_XML;
    }
    if (accept.contains(RESULTS_CSV.toString()) || accept.contains("text/csv")) {
      return RESULTS_CSV;
    }
    if (accept.contains(RESULTS_TSV.toString()) || accept.contains("text/tab-separated-values")) {
      return RESULTS_TSV;
    }
    return null;
  }

  /** Serialises a SELECT or ASK result in the SPARQL results format. */
  private static String serializeResults(QueryResult result, MediaType format) {
    StringBuilder out = new StringBuilder();
    if (result.form() == QueryResult.Form.ASK) {
      if (format == RESULTS_JSON || format == RESULTS_XML) {
        // Minimal SPARQL protocol answer; JSON is the default format.
        out.append("{\"head\":{},\"boolean\":").append(result.askResult()).append("}");
      } else {
        out.append(result.askResult());
      }
      return out.toString();
    }
    List<Map<String, RDFTerm>> rows = result.rows();
    List<String> vars = rows.isEmpty() ? List.of() : new ArrayList<>(rows.get(0).keySet());
    if (format == RESULTS_JSON) {
      out.append("{\"head\":{\"vars\":[");
      appendJsonStringArray(out, vars);
      out.append("]},\"results\":{\"bindings\":[");
      for (int i = 0; i < rows.size(); i++) {
        if (i > 0) {
          out.append(',');
        }
        appendRowJson(out, rows.get(i), vars);
      }
      out.append("]}}");
      return out.toString();
    }
    if (format == RESULTS_CSV || format == RESULTS_TSV) {
      String separator = format == RESULTS_CSV ? "," : "\t";
      out.append(String.join(separator, vars)).append('\n');
      for (Map<String, RDFTerm> row : rows) {
        out.append(delimitedRow(row, vars, separator, format == RESULTS_CSV)).append('\n');
      }
      return out.toString();
    }
    // SPARQL results XML.
    out.append("<?xml version=\"1.0\"?><sparql xmlns=\"http://www.w3.org/2005/sparql-results#\">");
    appendXmlHead(out, vars);
    out.append("<results>");
    for (Map<String, RDFTerm> row : rows) {
      appendRowXml(out, row, vars);
    }
    out.append("</results></sparql>");
    return out.toString();
  }

  /** Appends one result row as a JSON binding object, without the separating comma. */
  private static void appendRowJson(
      StringBuilder out, Map<String, RDFTerm> row, List<String> vars) {
    out.append('{');
    boolean first = true;
    for (String var : vars) {
      RDFTerm term = row.get(var);
      if (term == null) {
        continue;
      }
      if (!first) {
        out.append(',');
      }
      first = false;
      out.append('"').append(escape(var)).append("\":{").append(bindingJson(term)).append('}');
    }
    out.append('}');
  }

  /** Appends one result row as an XML {@code <result>} element. */
  private static void appendRowXml(StringBuilder out, Map<String, RDFTerm> row, List<String> vars) {
    out.append("<result>");
    for (String var : vars) {
      RDFTerm term = row.get(var);
      if (term == null) {
        continue;
      }
      out.append("<binding name=\"")
          .append(escape(var))
          .append("\">")
          .append(bindingXml(term))
          .append("</binding>");
    }
    out.append("</result>");
  }

  /** The {@code <head>} of a SPARQL results XML document, with its variable declarations. */
  private static void appendXmlHead(StringBuilder out, List<String> vars) {
    out.append("<head>");
    for (String var : vars) {
      out.append("<variable name=\"").append(escape(var)).append("\"/>");
    }
    out.append("</head>");
  }

  /** One result row as a CSV or TSV line, without the trailing newline. */
  private static String delimitedRow(
      Map<String, RDFTerm> row, List<String> vars, String separator, boolean csv) {
    List<String> cells = new ArrayList<>();
    for (String var : vars) {
      RDFTerm term = row.get(var);
      cells.add(term == null ? "" : csvCell(term, csv));
    }
    return String.join(separator, cells);
  }

  private static void appendJsonStringArray(StringBuilder out, List<String> values) {
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        out.append(',');
      }
      out.append('"').append(escape(values.get(i))).append('"');
    }
  }

  private static String bindingJson(RDFTerm term) {
    if (term instanceof org.apache.commons.rdf.api.IRI iri) {
      return "\"type\":\"uri\",\"value\":\"" + escape(iri.getIRIString()) + "\"";
    }
    if (term instanceof org.apache.commons.rdf.api.BlankNode) {
      return "\"type\":\"bnode\",\"value\":\"" + escape(term.ntriplesString()) + "\"";
    }
    return literalJson((org.apache.commons.rdf.api.Literal) term);
  }

  private static String literalJson(org.apache.commons.rdf.api.Literal literal) {
    StringBuilder out =
        new StringBuilder("\"type\":\"literal\",\"value\":\"")
            .append(escape(literal.getLexicalForm()))
            .append("\"");
    if (literal.getLanguageTag().isPresent()) {
      out.append(",\"xml:lang\":\"").append(escape(literal.getLanguageTag().get())).append("\"");
    } else if (literal.getDatatype() != null
        && !literal
            .getDatatype()
            .getIRIString()
            .equals("http://www.w3.org/2001/XMLSchema#string")) {
      out.append(",\"datatype\":\"")
          .append(escape(literal.getDatatype().getIRIString()))
          .append("\"");
    }
    return out.toString();
  }

  private static String bindingXml(RDFTerm term) {
    if (term instanceof org.apache.commons.rdf.api.IRI iri) {
      return "<uri>" + escapeXml(iri.getIRIString()) + "</uri>";
    }
    if (term instanceof org.apache.commons.rdf.api.BlankNode) {
      return "<bnode>" + escapeXml(term.ntriplesString()) + "</bnode>";
    }
    return literalXml((org.apache.commons.rdf.api.Literal) term);
  }

  private static String literalXml(org.apache.commons.rdf.api.Literal literal) {
    StringBuilder out = new StringBuilder("<literal");
    if (literal.getLanguageTag().isPresent()) {
      out.append(" xml:lang=\"").append(escapeXml(literal.getLanguageTag().get())).append("\"");
    } else if (literal.getDatatype() != null
        && !literal
            .getDatatype()
            .getIRIString()
            .equals("http://www.w3.org/2001/XMLSchema#string")) {
      out.append(" datatype=\"")
          .append(escapeXml(literal.getDatatype().getIRIString()))
          .append("\"");
    }
    out.append('>').append(escapeXml(literal.getLexicalForm())).append("</literal>");
    return out.toString();
  }

  private static String csvCell(RDFTerm term, boolean csv) {
    String value =
        term instanceof org.apache.commons.rdf.api.Literal literal
            ? literal.getLexicalForm()
            : term.ntriplesString();
    if (csv && (value.contains(",") || value.contains("\"") || value.contains("\n"))) {
      return "\"" + value.replace("\"", "\"\"") + "\"";
    }
    return value;
  }

  private static String escape(String value) {
    return value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t");
  }

  private static String escapeXml(String value) {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;");
  }

  /**
   * The HTML answer of this endpoint (FR-SPARQL-03): the editor page with the query form
   * pre-filled, the tenant's prefixes as {@code PREFIX} lines, the tenant's example queries with
   * their URLs, and, when a SELECT or ASK was run, the results as a table with clickable IRIs.
   *
   * <p>FR-META-02 (feature 092, ADR 0120 decision 5; amendment of 2026-12-25): the page carries its
   * licence in the model, the footer and the composed {@code Link} header next to the {@code
   * describedby} — the tenant default on the default-facing service description, the caller's
   * resolved licence on a query result. The handler-composed header replaces the filter's early
   * licence header, so the licence is repeated here; exactly one {@code rel="license"} is written.
   *
   * @param licence the licence of the page as a string, or {@code null} when there is none
   */
  private ResponseEntity<?> editorPage(
      HttpServletRequest request,
      String serviceUri,
      String query,
      ContentNegotiator.Negotiation negotiation,
      QueryResult result,
      String licence) {
    LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
    String html =
        templateEngine.process(
            "sparql",
            new Context(Locale.ENGLISH, editorModel(serviceUri, query, result, language, licence)));
    List<String> links = new ArrayList<>();
    links.add(
        "<"
            + tenant.base()
            + DatasetDescriptionHandler.PATH
            + ">; rel=\"describedby\"; type=\"text/turtle\"");
    if (licence != null) {
      // FR-META-02: the licence rides along in the Link header (the filter's own licence header is
      // replaced when this header is written, so it is repeated here).
      links.add("<" + licence + ">; rel=\"license\"");
    }
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
            .header(HttpHeaders.CONTENT_LANGUAGE, language.language())
            .header(HttpHeaders.LINK, links.toArray(new String[0]))
            // Feature 096, phase 1 (ADR 0124, decision 7; spec 096 AC-3.1): the page gains the
            // external island script from SPieGeL's own host, so the strict policy names
            // script-src 'self' explicitly. No 'unsafe-inline' in any directive; the island
            // mounts its editor inside a shadow root, the CSP mitigation the library spike
            // measured, so no inline style is needed either.
            .header("Content-Security-Policy", "default-src 'self'; script-src 'self'");
    if (language.byHeader()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
    }
    if (negotiation.byAccept()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, html);
  }

  /**
   * The model of the editor page: endpoint, form, prefixes, example queries, results and the
   * licence of the page.
   *
   * <p>Feature 096, phase 1 (ADR 0124, decisions 5 and 6; spec 096 AC-2.1, AC-6.1): the model
   * carries the island data — the pinned script URL on the tenant's own host, the prefixes and the
   * example queries as inert JSON data blocks (the {@link JsonDataBlocks} escaping included), and
   * the island chrome texts from the {@link InterfaceTexts} bundles of the negotiated language. The
   * island reads all of it from the page; no extra browser→endpoint fetch exists in phase 1.
   *
   * <p>FR-META-02 (feature 092, ADR 0120 decision 5; amendment of 2026-12-25): the model carries
   * the page's licence ({@code licence}) and its footer label ({@code texts.licenceLabel}) — the
   * tenant default on the default-facing service description, the caller's resolved licence on a
   * query result, passed in explicitly by {@link #editorPage}.
   */
  private Map<String, Object> editorModel(
      String serviceUri,
      String query,
      QueryResult result,
      LanguageNegotiator.Selection language,
      String licence) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("endpointUri", serviceUri);
    view.put("pageLang", language.language());
    view.put("licence", licence);
    // Feature 089 (ADR 0117, decision 4; AC-2.2): the skip link's text comes from the interface
    // text bundles of the negotiated page language, carried on a texts map like on the other
    // templates. The remaining fixed chrome of this template stays phased per family (ADR 0102,
    // decision 5).
    InterfaceTexts texts = InterfaceTexts.of(language.language());
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    // FR-META-02 (feature 092): the licence label of the page footer, from the same bundles.
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    // Feature 096, phase 1: the island chrome texts. islandQueryLabel deliberately resolves to
    // the word the page already showed ("Query" in every bundle that carries the key, with the
    // per-key fallback to the base bundle elsewhere), so the visible label stays byte-identical
    // while the editor's accessible name is sourced from the bundles (AC-5.1, RP-12).
    textLabels.put("islandQueryLabel", texts.text(InterfaceTexts.ISLAND_QUERY_LABEL));
    textLabels.put("islandEscapeHint", texts.text(InterfaceTexts.ISLAND_ESCAPE_HINT));
    textLabels.put("islandInsertPrefixes", texts.text(InterfaceTexts.ISLAND_INSERT_PREFIXES));
    view.put("texts", textLabels);
    view.put("islandScriptUrl", EditorIsland.scriptUrl(tenant));
    List<TenantConfiguration.ExampleQuery> examples = tenant.examples();
    String defaultQuery =
        query != null
            ? query
            : examples.isEmpty() ? "SELECT * WHERE { ?s ?p ?o } LIMIT 10" : examples.get(0).query();
    view.put("query", defaultQuery);
    List<Map<String, String>> prefixes = new ArrayList<>();
    tenant.prefixes().entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(
            entry -> {
              Map<String, String> prefix = new LinkedHashMap<>();
              prefix.put("prefix", entry.getKey());
              prefix.put("namespace", entry.getValue());
              prefix.put("line", "PREFIX " + entry.getKey() + ": <" + entry.getValue() + ">");
              prefixes.add(prefix);
            });
    view.put("prefixes", prefixes);
    // Feature 096, phase 1 (AC-6.1): the same prefixes as an inert JSON data block for the
    // island's prefix-insertion control.
    view.put(
        "prefixesJson",
        JsonDataBlocks.prefixesJson(prefixes.stream().map(prefix -> prefix.get("line")).toList()));
    List<Map<String, String>> exampleViews = new ArrayList<>();
    for (TenantConfiguration.ExampleQuery example : examples) {
      Map<String, String> exampleView = new LinkedHashMap<>();
      exampleView.put("name", example.name());
      exampleView.put("description", example.description() != null ? example.description() : "");
      exampleView.put("url", exampleUrl(serviceUri, example.query()));
      exampleViews.add(exampleView);
    }
    view.put("examples", exampleViews);
    // Feature 096, phase 1 (AC-6.1): the same examples as an inert JSON data block for the
    // island's example filling, the feature 055 pattern.
    view.put("examplesJson", JsonDataBlocks.examplesJson(examples));
    if (result != null) {
      if (result.form() == QueryResult.Form.ASK) {
        view.put("askResult", result.askResult());
      } else {
        List<Map<String, RDFTerm>> rows = result.rows();
        List<String> vars = rows.isEmpty() ? List.of() : new ArrayList<>(rows.get(0).keySet());
        List<List<Map<String, String>>> table = new ArrayList<>();
        for (Map<String, RDFTerm> row : rows) {
          List<Map<String, String>> cells = new ArrayList<>();
          for (String var : vars) {
            RDFTerm term = row.get(var);
            Map<String, String> cell = new LinkedHashMap<>();
            cell.put("var", var);
            if (term == null) {
              cell.put("value", "");
              cell.put("iri", "false");
            } else if (term instanceof org.apache.commons.rdf.api.IRI iri) {
              cell.put("value", iri.getIRIString());
              cell.put("iri", "true");
            } else if (term instanceof org.apache.commons.rdf.api.Literal literal) {
              cell.put("value", literal.getLexicalForm());
              cell.put("iri", "false");
            } else {
              cell.put("value", term.ntriplesString());
              cell.put("iri", "false");
            }
            cells.add(cell);
          }
          table.add(cells);
        }
        view.put("resultVars", vars);
        view.put("resultRows", table);
      }
    }
    return view;
  }

  /** The URL that opens a query in the editor: the endpoint with the query as parameter. */
  private static String exampleUrl(String serviceUri, String query) {
    return serviceUri + "?query=" + UriUtils.encodeQueryParam(query, StandardCharsets.UTF_8);
  }

  /**
   * The caller's {@link UserContext} from the {@code AuthenticationFilter} (feature 010), carrying
   * the effective access level (FR-AC-03); an anonymous public caller when the filter did not run.
   */
  private static UserContext userContextOf(HttpServletRequest request) {
    Object attribute =
        request.getAttribute(
            be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter
                .USER_CONTEXT_ATTRIBUTE);
    return attribute instanceof UserContext userContext
        ? userContext
        : UserContext.of("anonymous", Set.of());
  }

  /**
   * The {@code Link} header values of the service description: the tenant default licence
   * (FR-META-02, feature 092 — the service description is default-facing, ADR 0120 decision 5, so
   * every caller gets the default) and an {@code alternate} for each format.
   */
  private List<String> alternateLinks(HttpServletRequest request) {
    List<String> links = new ArrayList<>();
    String licence = defaultLicence();
    if (licence != null) {
      // FR-META-02: the licence rides along in the Link header (the filter's own licence header is
      // replaced when this header is written, so it is repeated here).
      links.add("<" + licence + ">; rel=\"license\"");
    }
    for (RdfFormat format : RdfFormat.values()) {
      links.add(
          "<"
              + suffixUrl(request, format)
              + ">; rel=\"alternate\"; type=\""
              + format.mediaType()
              + "\"");
    }
    return links;
  }

  /**
   * The tenant's default licence IRI as a string (FR-META-02), or {@code null} when the tenant
   * configures none. The default-facing service description uses this default for every caller,
   * never the per-level override, so its output stays level-independent (ADR 0120, decision 5).
   */
  private String defaultLicence() {
    return tenant.dataset() != null && tenant.dataset().licence() != null
        ? tenant.dataset().licence().toString()
        : null;
  }

  private String suffixUrl(HttpServletRequest request, RdfFormat format) {
    return tenant.base() + request.getRequestURI() + format.suffix();
  }
}
