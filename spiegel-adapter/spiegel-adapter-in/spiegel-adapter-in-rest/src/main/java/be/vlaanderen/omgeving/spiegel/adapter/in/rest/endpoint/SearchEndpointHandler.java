package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceResolver;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchHit;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.application.service.CrossSourceSearchService;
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
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code search} endpoint (FR-SRCH-01, feature 035): keyword search over the tenant's data
 * source through its own full-text index, behind the {@link SearchPort}. {@code GET /search?q=…}
 * answers an HTML results page — the search form plus the matching resources, each linking to its
 * subject URI and labelled — and, for an RDF {@code Accept} header, a minimal {@code
 * hydra:Collection} of the same results. An empty {@code q} shows just the form. The search runs at
 * the public access level on the endpoint's data source, bounded by the tenant's {@code
 * max-results} (50 by default) and the data source's own ceiling, and cached per boot per keyword
 * (NFR-OPS-03). The configured query template is policy-checked once per boot like any configured
 * query (ADR 0011); the adapter escapes the keyword into the template's {@code {query}}
 * placeholder, so a keyword cannot alter the query's structure. Without a data source — or with a
 * template the policy rejects — the HTML page says clearly that search is unavailable and an RDF
 * request gets the {@code 404} problem (feature 035, ADR 0062). The page language is negotiated
 * like any HTML page (feature 012).
 *
 * <p>When the tenant names several data sources in its search settings (FR-SRCH-02, feature 054,
 * ADR 0082), the bootstrap wires a {@link CrossSourceSearchService} for this endpoint and the
 * handler asks it instead of the single port: one request queries all the named sources and merges
 * their hits — deduplicated by resource IRI, in source order, bounded by the tenant's merged
 * maximum. The fan-out itself lives in the application service, not in this handler; a source that
 * fails or times out is skipped there, metered and logged, so one failing source never breaks the
 * response — the search fails only when every source failed. With no sources named, no service is
 * wired and the behaviour is exactly feature 035's.
 */
public class SearchEndpointHandler {

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final DataSourceBinding binding;
  private final SearchPort searchPort;
  private final CrossSourceSearchService crossSourceSearch;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;

  /** The outcome of one keyword of this boot: its hits, or that the search failed. */
  private record SearchOutcome(List<SearchHit> hits, boolean failed) {
    static SearchOutcome failure() {
      return new SearchOutcome(List.of(), true);
    }
  }

  /** The outcomes of this boot, keyed by keyword (NFR-OPS-03: served from the cache). */
  private final Map<String, SearchOutcome> outcomeCache = new ConcurrentHashMap<>();

  /** Whether the configured query template passed the policy check; {@code null} when unchecked. */
  private volatile Boolean templateAllowed;

  public SearchEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      DataSourceBinding binding,
      SearchPort searchPort,
      SpringTemplateEngine templateEngine,
      CrossSourceSearchService crossSourceSearch) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.binding = binding;
    this.searchPort = searchPort;
    this.templateEngine = templateEngine;
    this.crossSourceSearch = crossSourceSearch;
  }

  /** Handles a request for this search endpoint. */
  public ResponseEntity<?> serve(HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON, HTML) is"
              + " acceptable to the client",
          true);
    }
    String searchUri = tenant.base() + endpoint.path();
    String keyword = request.getParameter("q");
    boolean blank = keyword == null || keyword.isBlank();
    if (negotiation.html()) {
      LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
      Map<String, Object> view =
          searchModel(searchUri, keyword, blank, language, LicenceResolver.licenceOf(request));
      String html = templateEngine.process("search", new Context(Locale.ENGLISH, view));
      ResponseEntity.BodyBuilder response =
          ResponseEntity.ok()
              .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
              .header(HttpHeaders.CONTENT_LANGUAGE, language.language())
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
    // An RDF request gets a minimal hydra:Collection of the results; without a data source there
    // is no collection to serve, so the request gets the 404 problem like an unmatched path.
    if (unavailable()) {
      return NotFoundFallbackHandler.notFoundResponse(request);
    }
    List<SearchHit> hits = blank ? List.of() : outcomeOf(keyword).hits();
    Model model = collectionModel(searchUri, keyword, blank, hits);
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
   * The search template model: the form, the keyword, the caller-resolved licence (ADR 0120
   * decision 6, approved 2026-12-25), the results and the unavailable note.
   *
   * <p>Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed texts of the search
   * template — the form's label and button, the results heading, the unavailable, failed and
   * no-results notes — follow the negotiated page language through {@link InterfaceTexts}, carried
   * on the view as the {@code texts} map, the same mechanism feature 074 wired into {@link
   * HtmlView}. The base bundle holds the current words, so a page in a language without a bundle
   * renders byte-identical to before; since feature 078 (ADR 0106) the default language nl renders
   * Dutch on purpose. Every key is always present: SpEL map access fails on absent keys.
   */
  private Map<String, Object> searchModel(
      String searchUri,
      String keyword,
      boolean blank,
      LanguageNegotiator.Selection language,
      String licence) {
    Map<String, Object> view = new LinkedHashMap<>();
    InterfaceTexts texts = InterfaceTexts.of(language.language());
    view.put("pageUri", searchUri);
    view.put("pageLang", language.language());
    // FR-META-02 (ADR 0120 decision 6, approved 2026-12-25): the caller-resolved footer licence.
    view.put("licence", licence);
    view.put(
        "title",
        tenant.dataset() != null && tenant.dataset().title() != null
            ? tenant.dataset().title()
            : tenant.id());
    view.put("searchUri", searchUri);
    view.put("query", blank ? "" : keyword);
    view.put("searched", !blank);
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("searchLabel", texts.text(InterfaceTexts.SEARCH_LABEL));
    textLabels.put("searchUnavailable", texts.text(InterfaceTexts.SEARCH_UNAVAILABLE));
    textLabels.put("searchResultsFor", texts.text(InterfaceTexts.SEARCH_RESULTS_FOR));
    textLabels.put("searchFailed", texts.text(InterfaceTexts.SEARCH_FAILED));
    textLabels.put("searchNoResults", texts.text(InterfaceTexts.SEARCH_NO_RESULTS));
    // Feature 089 (ADR 0117, decision 4): the skip link's text is an interface text too.
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    view.put("texts", textLabels);
    boolean unavailable = unavailable();
    view.put("unavailable", unavailable);
    SearchOutcome outcome = blank || unavailable ? null : outcomeOf(keyword);
    view.put("failed", outcome != null && outcome.failed());
    List<Map<String, String>> results = new ArrayList<>();
    if (outcome != null && !outcome.failed()) {
      for (SearchHit hit : outcome.hits()) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("uri", hit.uri());
        // A hit without a label is shown by its URI, like a front-page block entry.
        result.put(
            "label", hit.label() != null && !hit.label().isBlank() ? hit.label() : hit.uri());
        results.add(result);
      }
    }
    view.put("results", results);
    return view;
  }

  /**
   * Whether this endpoint cannot search: no data source or no search port is configured for it, or
   * the configured query template fails the query policy (ADR 0011). In cross-source mode (feature
   * 054) the endpoint's own binding is irrelevant: search is unavailable only when the wired
   * service has no resolvable source or the template fails the policy.
   */
  private boolean unavailable() {
    if (!templateAllowed()) {
      return true;
    }
    if (crossSourceSearch != null) {
      return crossSourceSearch.sources().isEmpty();
    }
    return binding == null || searchPort == null;
  }

  /**
   * The policy check of the configured query template, computed once per boot: the template still
   * parses as SPARQL because its {@code {query}} placeholder sits inside a string literal, so the
   * check catches a disallowed form or a {@code SERVICE} clause in a misconfigured template. The
   * caller's keyword is escaped into the placeholder by the port, so it cannot change the checked
   * structure.
   */
  private boolean templateAllowed() {
    Boolean allowed = templateAllowed;
    if (allowed == null) {
      try {
        QueryPolicy.check(tenant, tenant.searchSettings().queryTemplate());
        allowed = Boolean.TRUE;
      } catch (RuntimeException e) {
        allowed = Boolean.FALSE;
      }
      templateAllowed = allowed;
    }
    return allowed;
  }

  /** The outcome of one keyword: run at the public access level, bounded, cached per boot. */
  private SearchOutcome outcomeOf(String keyword) {
    return outcomeCache.computeIfAbsent(keyword, this::runSearch);
  }

  /**
   * Runs one keyword's search through the port, policy-checked template, at the public level. In
   * cross-source mode (feature 054) the application service fans the keyword out to the named
   * sources and merges the hits; a source that failed is skipped there, and the search counts as
   * failed only when every source failed.
   */
  private SearchOutcome runSearch(String keyword) {
    try {
      UserContext publicContext = UserContext.of("anonymous", Set.of());
      if (crossSourceSearch != null) {
        CrossSourceSearchService.Result result = crossSourceSearch.search(publicContext, keyword);
        return new SearchOutcome(result.hits(), result.allFailed());
      }
      List<SearchHit> hits =
          searchPort.search(
              publicContext,
              keyword,
              binding.timeout(),
              Math.min(tenant.searchSettings().maxResults(), binding.maxResults()));
      return new SearchOutcome(hits, false);
    } catch (Exception e) {
      return SearchOutcome.failure();
    }
  }

  /**
   * The RDF answer: a minimal {@code hydra:Collection} at the search URI (with the keyword as its
   * {@code q} parameter when searching), its members the matching resources, each labelled when the
   * hit has a label.
   */
  private Model collectionModel(
      String searchUri, String keyword, boolean blank, List<SearchHit> hits) {
    String collectionUri =
        blank
            ? searchUri
            : searchUri + "?q=" + UriUtils.encodeQueryParam(keyword, StandardCharsets.UTF_8);
    Model model = ModelFactory.createDefaultModel();
    Resource collection = model.createResource(collectionUri);
    collection.addProperty(RDF.type, model.createResource(HydraListPage.NS + "Collection"));
    collection.addLiteral(model.createProperty(HydraListPage.NS + "totalItems"), hits.size());
    for (SearchHit hit : hits) {
      Resource member = model.createResource(hit.uri());
      collection.addProperty(model.createProperty(HydraListPage.NS + "member"), member);
      if (hit.label() != null && !hit.label().isBlank()) {
        member.addProperty(RDFS.label, hit.label());
      }
    }
    return model;
  }
}
