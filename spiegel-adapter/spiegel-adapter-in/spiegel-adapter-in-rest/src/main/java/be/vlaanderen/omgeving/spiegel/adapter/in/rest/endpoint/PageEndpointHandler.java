package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code page} endpoint (FR-HTML-02, ADR 0031 decision 13: a tenant that configures no
 * endpoints gets a page at {@code /}): the domain's front page. As HTML it shows the tenant's
 * title, description and licence (from the dataset metadata, feature 006), links to the dataset
 * description, the SPARQL endpoints and the document scheme, the tenant's example queries (feature
 * 014) and the discovered content blocks (FR-HTML-09, feature 015): each block's configured query
 * runs at the public access level on the tenant's data source, bounded by its limit, cached for the
 * boot; empty blocks are not shown and a failed block shows a note while the other blocks still
 * render. In an RDF format the page serves the same dataset description as {@code
 * /.well-known/void}. The page language is negotiated like any HTML page (feature 012).
 */
public class PageEndpointHandler {

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final DataSourceBinding binding;
  private final DatasetStatistics statistics;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;

  /** The block results of this boot, keyed by block name (NFR-OPS-03: served from the cache). */
  private final Map<String, BlockOutcome> blockCache = new ConcurrentHashMap<>();

  public PageEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine) {
    this(tenant, endpoint, binding, templateEngine, DatasetStatistics.none());
  }

  public PageEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine,
      DatasetStatistics statistics) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.binding = binding;
    this.templateEngine = templateEngine;
    this.statistics = statistics;
  }

  /** The outcome of one front-page block: its entries, or that it failed. */
  private record BlockOutcome(List<Map<String, String>> entries, boolean failed) {
    public static BlockOutcome failure() {
      return new BlockOutcome(List.of(), true);
    }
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
      Map<String, Object> view = frontPageModel(pageUri, language);
      // FR-HTML-04 (feature 017): the front page carries the dataset description as JSON-LD.
      String datasetUri = tenant.base() + DatasetDescriptionHandler.PATH;
      Model embed = DatasetDescriptionHandler.datasetModel(tenant, datasetUri);
      statistics.addTo(embed, datasetUri);
      HtmlEmbed.enrich(view, embed, request, pageUri, tenant);
      // FR-HTML-17 (feature 021): Open Graph tags and the schema.org Dataset block translated
      // from the dataset description's DCAT facts.
      HtmlEmbed.enrichFindability(view, embed, request, datasetUri, tenant, "website");
      String html = templateEngine.process("frontpage", new Context(Locale.ENGLISH, view));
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
              // script-src 'unsafe-inline' allows the embedded JSON-LD block (FR-HTML-04).
              .header("Content-Security-Policy", "default-src 'self'; script-src 'unsafe-inline'");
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
    // An RDF request for the front page gets the dataset description, derived statistics included.
    String datasetUri = tenant.base() + DatasetDescriptionHandler.PATH;
    Model model = DatasetDescriptionHandler.datasetModel(tenant, datasetUri);
    statistics.addTo(model, datasetUri);
    RdfFormat.Variant variant = negotiation.candidates().get(0);
    ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(variant.mediaType());
    if (negotiation.byAccept()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, model, variant.mediaType());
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
    view.put("blocks", blocksOf());
    return view;
  }

  /**
   * Runs the tenant's front-page blocks (FR-HTML-09) at the public access level on the tenant's
   * data source, bounded by each block's limit and cached for the boot. A block that fails is
   * reported as failed; the others still render. Without a data source every block is empty.
   */
  private List<Map<String, Object>> blocksOf() {
    List<Map<String, Object>> blocks = new ArrayList<>();
    for (TenantConfiguration.Block block : tenant.blocks()) {
      BlockOutcome outcome =
          blockCache.computeIfAbsent(
              block.name(), name -> binding == null ? BlockOutcome.failure() : runBlock(block));
      Map<String, Object> blockView = new LinkedHashMap<>();
      blockView.put("name", block.name());
      blockView.put("failed", outcome.failed());
      blockView.put("entries", outcome.entries());
      blocks.add(blockView);
    }
    return blocks;
  }

  /** Runs one block's query, policy-checked like any query, at the public access level. */
  private BlockOutcome runBlock(TenantConfiguration.Block block) {
    try {
      QueryPolicy.check(tenant, block.query());
      QueryResult result =
          binding
              .queryPort()
              .execute(
                  UserContext.of("anonymous", Set.of()),
                  block.query(),
                  binding.timeout(),
                  Math.min(block.limit(), binding.maxResults()));
      if (result.form() != QueryResult.Form.SELECT) {
        return BlockOutcome.failure();
      }
      List<Map<String, RDFTerm>> rows = result.rows();
      if (rows.isEmpty()) {
        return new BlockOutcome(List.of(), false);
      }
      String subjectVar = rows.get(0).keySet().iterator().next();
      // Group the rows by subject; the label is chosen by the tenant's language priority.
      Map<String, List<Literal>> labelsBySubject = new LinkedHashMap<>();
      Map<String, String> subjects = new LinkedHashMap<>();
      for (Map<String, RDFTerm> row : rows) {
        RDFTerm subject = row.get(subjectVar);
        if (subject == null) {
          continue;
        }
        String uri =
            subject instanceof org.apache.commons.rdf.api.IRI iri
                ? iri.getIRIString()
                : subject.ntriplesString();
        subjects.putIfAbsent(uri, uri);
        RDFTerm label = row.get("label");
        if (label instanceof Literal literal) {
          labelsBySubject.computeIfAbsent(uri, key -> new ArrayList<>()).add(literal);
        }
      }
      List<Map<String, String>> entries = new ArrayList<>();
      for (String uri : subjects.keySet()) {
        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("uri", uri);
        entry.put("label", labelOf(labelsBySubject.get(uri), uri));
        entries.add(entry);
      }
      return new BlockOutcome(entries, false);
    } catch (Exception e) {
      return BlockOutcome.failure();
    }
  }

  /** Chooses the label by the tenant's language priority (FR-HTML-10), else the URI. */
  private String labelOf(List<Literal> labels, String uri) {
    if (labels == null || labels.isEmpty()) {
      return uri;
    }
    List<String> priority = tenant.languages();
    for (String language : priority) {
      for (Literal label : labels) {
        if (label.getLanguageTag().map(language::equals).orElse(false)) {
          return label.getLexicalForm();
        }
      }
    }
    for (Literal label : labels) {
      if (!label.getLanguageTag().isPresent()) {
        return label.getLexicalForm();
      }
    }
    return labels.get(0).getLexicalForm();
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
