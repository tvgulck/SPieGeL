package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.refresh.ParallelRefreshRunner;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * runs at the public access level on the endpoint's data source (endpoint override, otherwise the
 * tenant default), bounded by its limit, cached for the boot; empty blocks are not shown and a
 * failed block shows a note while the other blocks still render. In an RDF format the page serves
 * the same dataset description as {@code /.well-known/void}. The page language is negotiated like
 * any HTML page (feature 012).
 *
 * <p>FR-META-02 (feature 092, ADR 0120 decision 5; product-owner approval of 2026-12-25): the page
 * is default-facing, so the HTML answer composes the tenant default licence as exactly one {@code
 * rel="license"} Link next to the existing {@code describedby} — never the caller's per-level
 * override — matching the default the model and the footer already carry for every caller.
 *
 * <p>Since feature 059 (NFR-PERF-02 phase 3, ADR 0087) the block cache gets the same refresh-ahead,
 * stale-if-error and drop semantics as the description cache (feature 048, ADR 0075) and the
 * derived dataset statistics (feature 056, ADR 0084), reusing the tenant's {@code cache-refresh}
 * settings: when the tenant enables {@code cache-refresh}, a background round re-runs a cached
 * block's query when it comes within {@code refreshAheadSeconds} of its {@code ttlSeconds} expiry,
 * so a request hits a fresh block. A failed re-run keeps serving the previous outcome
 * (stale-if-error) and is not retried within the stale window; after {@code maxStaleSeconds} the
 * block is dropped and the next request re-runs it synchronously, like any cache miss. Failures are
 * logged and metered on {@link MetricsRecorder#CACHE_REFRESH_FAILURES} tagged by tenant; a
 * successful refresh starts a new freshness interval and clears the failure. Without {@code
 * cache-refresh} nothing changes: every block is computed on the first request and lives until the
 * end of the boot.
 *
 * <p>Since feature 077 (NFR-PERF-02 phase 5, ADR 0105) a round no longer re-runs its due blocks
 * serially on the scheduler thread: it collects them, prioritises them by their expiry (ties broken
 * by the block name) and reloads them on a bounded pool of daemon workers — {@link
 * ParallelRefreshRunner#DEFAULT_PARALLELISM} by default, a module-local constant rather than a
 * tenant setting — so one slow block query no longer delays the other due blocks. The round still
 * returns only when all of its reloads are done, so it waits for its slowest reload, bounded by the
 * data-source timeout exactly as a serial round was. The tick, the refresh-ahead window, the
 * stale-if-error bound, the drop and the failure metering are unchanged.
 */
public class PageEndpointHandler implements AutoCloseable {

  /** The default interval between two refresh rounds (feature 059): one second. */
  public static final long DEFAULT_TICK_SECONDS = 1;

  /** The worker-thread name prefix of the block refresh pool (feature 077, ADR 0105). */
  private static final String REFRESH_WORKER_PREFIX = "spiegel-front-page-blocks-refresh-worker-";

  private static final Logger log = LoggerFactory.getLogger(PageEndpointHandler.class);

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final DataSourceBinding binding;
  private final DatasetStatistics statistics;
  private final Clock clock;
  private final MeterRegistry registry;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;
  private final ParallelRefreshRunner refreshRunner;

  /** The block results of this boot, keyed by block name (NFR-OPS-03: served from the cache). */
  private final Map<String, BlockEntry> blockCache = new ConcurrentHashMap<>();

  private ScheduledExecutorService scheduler;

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
    this(tenant, endpoint, binding, templateEngine, statistics, Clock.systemUTC(), null);
  }

  /**
   * Creates the handler with the given clock and meter registry (a manual clock and a simple
   * registry in tests, so the background refresh can be tested without waiting), and the default
   * refresh parallelism of {@link ParallelRefreshRunner#DEFAULT_PARALLELISM} due blocks.
   *
   * @param tenant the tenant, for the blocks and the cache-refresh settings
   * @param endpoint the page endpoint
   * @param binding the endpoint's data source; {@code null} reports every block as failed
   * @param templateEngine the template engine of the HTML answer
   * @param statistics the derived dataset statistics shared with the well-known description
   * @param clock the clock that times the cached blocks and the refresh rounds
   * @param registry the meter registry for the refresh-failure counter; {@code null} meters nothing
   */
  public PageEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine,
      DatasetStatistics statistics,
      Clock clock,
      MeterRegistry registry) {
    this(
        tenant,
        endpoint,
        binding,
        templateEngine,
        statistics,
        clock,
        registry,
        ParallelRefreshRunner.DEFAULT_PARALLELISM);
  }

  /**
   * Creates the handler with the given clock, meter registry and refresh parallelism (feature 077,
   * ADR 0105: the maximum number of due blocks reloaded at the same time; {@link
   * ParallelRefreshRunner#DEFAULT_PARALLELISM} in the wiring, so no call site changes).
   *
   * @param tenant the tenant, for the blocks and the cache-refresh settings
   * @param endpoint the page endpoint
   * @param binding the endpoint's data source; {@code null} reports every block as failed
   * @param templateEngine the template engine of the HTML answer
   * @param statistics the derived dataset statistics shared with the well-known description
   * @param clock the clock that times the cached blocks and the refresh rounds
   * @param registry the meter registry for the refresh-failure counter; {@code null} meters nothing
   * @param parallelism the maximum number of due blocks reloaded at the same time, at least 1
   */
  public PageEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine,
      DatasetStatistics statistics,
      Clock clock,
      MeterRegistry registry,
      int parallelism) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.binding = binding;
    this.templateEngine = templateEngine;
    this.statistics = statistics;
    this.clock = clock;
    this.registry = registry;
    this.refreshRunner = new ParallelRefreshRunner(REFRESH_WORKER_PREFIX, parallelism);
  }

  /** The outcome of one front-page block: its entries, or that it failed. */
  private record BlockOutcome(List<Map<String, String>> entries, boolean failed) {
    public static BlockOutcome failure() {
      return new BlockOutcome(List.of(), true);
    }
  }

  /**
   * One cached block outcome with its refresh state (feature 059, ADR 0087): the outcome, the time
   * it was stored and the time of the first failed refresh of the current stale episode ({@code
   * null} while no refresh has failed).
   */
  private record BlockEntry(BlockOutcome outcome, long storedAtMillis, Long failedAtMillis) {

    /**
     * The entry after a failed refresh: the first failure of the episode sets the stale bound,
     * later failures do not move it.
     */
    BlockEntry withRefreshFailed(long atMillis) {
      return failedAtMillis == null ? new BlockEntry(outcome, storedAtMillis, atMillis) : this;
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
      // FR-META-02 (feature 092, ADR 0120 decision 5; product-owner approval of 2026-12-25): the
      // front page is default-facing, so its composed Link carries the tenant default licence next
      // to the describedby — never the caller's per-level override — exactly once. The composed
      // header replaces the filter's early licence header, so the default is repeated here; the
      // model and footer already carry the same default, so the page never contradicts itself.
      List<String> links = new ArrayList<>();
      links.add(
          "<"
              + tenant.base()
              + DatasetDescriptionHandler.PATH
              + ">; rel=\"describedby\"; type=\"text/turtle\"");
      String licence = defaultLicence();
      if (licence != null) {
        links.add("<" + licence + ">; rel=\"license\"");
      }
      ResponseEntity.BodyBuilder response =
          ResponseEntity.ok()
              .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
              .header(HttpHeaders.CONTENT_LANGUAGE, language.language())
              .header(HttpHeaders.LINK, links.toArray(new String[0]))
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

  /**
   * The tenant's default licence IRI as a string (FR-META-02), or {@code null} when the tenant
   * configures none. The default-facing front page carries this default in its composed {@code
   * Link} header for every caller — never a per-level override — so its model, footer and header
   * stay level-independent (ADR 0120, decision 5).
   */
  private String defaultLicence() {
    return tenant.dataset() != null && tenant.dataset().licence() != null
        ? tenant.dataset().licence().toString()
        : null;
  }

  /**
   * The front-page template model: title, description, licence, page language and the links.
   *
   * <p>Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed texts of the front
   * page — the failed-block note, the licence label and the link labels — follow the negotiated
   * page language through {@link InterfaceTexts}, carried on the view as the {@code texts} map and
   * resolved into the link labels, the same mechanism feature 074 wired into {@link HtmlView}. The
   * base bundle holds the current words, so a page in a language without a bundle renders
   * byte-identical to before; since feature 078 (ADR 0106) the default language nl renders Dutch on
   * purpose. Every key is always present: SpEL map access fails on absent keys.
   */
  private Map<String, Object> frontPageModel(
      String pageUri, LanguageNegotiator.Selection language) {
    Map<String, Object> view = new LinkedHashMap<>();
    TenantConfiguration.DatasetMetadata dataset = tenant.dataset();
    InterfaceTexts texts = InterfaceTexts.of(language.language());
    view.put("pageUri", pageUri);
    view.put("pageLang", language.language());
    view.put("title", dataset != null && dataset.title() != null ? dataset.title() : tenant.id());
    view.put(
        "description",
        dataset != null && dataset.description() != null ? dataset.description() : "");
    view.put(
        "licence",
        dataset != null && dataset.licence() != null ? dataset.licence().toString() : null);
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("blockFailed", texts.text(InterfaceTexts.BLOCK_FAILED));
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    // Feature 089 (ADR 0117, decision 4): the skip link's text and the accessible name of the front
    // page's navigation landmark are interface texts too.
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    textLabels.put("navFrontPageLabel", texts.text(InterfaceTexts.NAV_FRONT_PAGE_LABEL));
    view.put("texts", textLabels);
    view.put("links", linksOf(texts));
    view.put("blocks", blocksOf());
    return view;
  }

  /**
   * Runs the tenant's front-page blocks (FR-HTML-09) at the public access level on the endpoint's
   * data source (endpoint override, otherwise the tenant default), bounded by each block's limit
   * and cached for the boot. A block that fails is reported as failed; the others still render.
   * Without an endpoint or default data source every block is reported as failed. Package-private
   * so a test can drive the serving path directly with a manual clock (feature 059).
   */
  List<Map<String, Object>> blocksOf() {
    List<Map<String, Object>> blocks = new ArrayList<>();
    for (TenantConfiguration.Block block : tenant.blocks()) {
      BlockEntry entry =
          blockCache.computeIfAbsent(
              block.name(),
              name ->
                  new BlockEntry(
                      binding == null ? BlockOutcome.failure() : runBlock(block),
                      clock.millis(),
                      null));
      BlockOutcome outcome = entry.outcome();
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
      return queryBlock(block);
    } catch (Exception e) {
      return BlockOutcome.failure();
    }
  }

  /**
   * Runs one block's query and returns its outcome; throws when the query is rejected or the data
   * source fails, so the background refresh can apply stale-if-error (feature 059, ADR 0087).
   */
  private BlockOutcome queryBlock(TenantConfiguration.Block block) {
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
      throw new IllegalStateException(
          "The query of block '" + block.name() + "' did not return a SELECT result");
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
   * Whether the background refresh runs: a tenant that enables {@code cache-refresh}, with a data
   * source.
   */
  private boolean refreshEnabled() {
    return binding != null && tenant.cacheRefresh() != null && tenant.cacheRefresh().enabled();
  }

  /**
   * Starts the background refresh on a new daemon thread (feature 059, ADR 0087); no-op when the
   * tenant does not enable {@code cache-refresh} or has no data source, so nothing changes for a
   * deployment that configures none.
   */
  public void start() {
    if (!refreshEnabled()) {
      return;
    }
    start(
        Executors.newSingleThreadScheduledExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "spiegel-front-page-blocks-refresh");
              thread.setDaemon(true);
              return thread;
            }));
  }

  /**
   * Starts the background refresh on the given scheduler (a fake or manual one in tests, so no real
   * waiting is needed); no-op when the refresh is not enabled.
   */
  public void start(ScheduledExecutorService scheduler) {
    if (!refreshEnabled()) {
      return;
    }
    this.scheduler = scheduler;
    scheduler.scheduleWithFixedDelay(
        this::refreshDueSafely, DEFAULT_TICK_SECONDS, DEFAULT_TICK_SECONDS, TimeUnit.SECONDS);
  }

  /**
   * One refresh round (feature 059, ADR 0087; parallel since feature 077, ADR 0105): re-runs every
   * cached block of the tenant that comes within {@code refreshAheadSeconds} of its {@code
   * ttlSeconds} expiry, so a request hits a fresh block. A failed re-run keeps serving the previous
   * outcome (stale-if-error) and is not retried within the stale window; after {@code
   * maxStaleSeconds} the block is dropped and the next request re-runs it synchronously, like any
   * cache miss. Called by the scheduler on each tick; public so a test can invoke it directly with
   * a manual clock, without waiting. Does nothing when the refresh is disabled or no block is
   * cached yet (the first request computes them).
   *
   * <p>The policy decisions stay on the calling thread and use the round's single clock reading:
   * the stale blocks whose bound has passed are dropped inline, immediately, and never wait for a
   * worker. The due blocks are then collected with their expiry as deadline and reloaded on the
   * bounded worker pool, most urgent first (feature 077, ADR 0105); the round returns when all of
   * them are done, so it waits for its slowest reload — bounded by the data-source timeout — not
   * for the sum of them.
   */
  public void refreshDue() {
    if (!refreshEnabled()) {
      return;
    }
    TenantConfiguration.CacheRefresh refresh = tenant.cacheRefresh();
    long now = clock.millis();
    List<ParallelRefreshRunner.DueReload> due = new ArrayList<>();
    for (TenantConfiguration.Block block : tenant.blocks()) {
      BlockEntry entry = blockCache.get(block.name());
      if (entry == null) {
        continue;
      }
      Long failedAt = entry.failedAtMillis();
      if (failedAt != null) {
        // Stale-if-error: the previous outcome may be served up to maxStaleSeconds after the
        // failed refresh, then the block is dropped. No retry within the window (phase-1 retry
        // semantics, as the dataset statistics of feature 056, ADR 0084).
        if (now >= failedAt + refresh.maxStaleSeconds() * 1000) {
          blockCache.remove(block.name());
          log.debug(
              "Dropped the stale front-page block {} of tenant {} after a failed refresh",
              block.name(),
              tenant.id());
        }
        continue;
      }
      long refreshFrom =
          entry.storedAtMillis() + (refresh.ttlSeconds() - refresh.refreshAheadSeconds()) * 1000;
      if (now < refreshFrom) {
        continue;
      }
      // Due: prioritised by the block's expiry (feature 077, ADR 0105), ties broken by the block
      // name so the order is deterministic.
      due.add(
          new ParallelRefreshRunner.DueReload(
              block.name(),
              entry.storedAtMillis() + refresh.ttlSeconds() * 1000,
              () -> reloadBlock(block, now, refresh)));
    }
    refreshRunner.runAll(due);
  }

  /** Re-runs one due block and stores the fresh outcome back into the cache. */
  private void reloadBlock(
      TenantConfiguration.Block block, long now, TenantConfiguration.CacheRefresh refresh) {
    try {
      BlockOutcome fresh = queryBlock(block);
      // A successful refresh starts a new freshness interval and clears a previous failure.
      blockCache.put(block.name(), new BlockEntry(fresh, now, null));
      log.debug(
          "Background refresh of front-page block {} of tenant {} stored a fresh outcome",
          block.name(),
          tenant.id());
    } catch (RuntimeException failure) {
      // Stale-if-error: keep the previous outcome, mark the first failure (the bound does not
      // move), log and meter; the next request still sees the previous outcome.
      blockCache.computeIfPresent(block.name(), (name, entry) -> entry.withRefreshFailed(now));
      log.warn(
          "Background refresh of front-page block {} of tenant {} failed; the stale block may be"
              + " served for at most {} more seconds: {}",
          block.name(),
          tenant.id(),
          refresh.maxStaleSeconds(),
          failure.toString());
      if (registry != null) {
        registry.counter(MetricsRecorder.CACHE_REFRESH_FAILURES, "tenant", tenant.id()).increment();
      }
    }
  }

  /** One refresh round that never throws: a failing round must not suppress the next ticks. */
  private void refreshDueSafely() {
    try {
      refreshDue();
    } catch (RuntimeException failure) {
      log.warn("Background front-page blocks refresh round failed: {}", failure.toString());
    }
  }

  /**
   * Stops the background refresh: the scheduler of the rounds and the worker pool of the reloads.
   */
  @Override
  public void close() {
    if (scheduler != null) {
      scheduler.shutdown();
    }
    refreshRunner.close();
  }

  /**
   * The links of the front page: the dataset description, the SPARQL endpoints, the doc scheme and
   * the tenant's example queries (FR-SPARQL-04), each opening in the editor through its URL. Since
   * feature 084 (ADR 0112) the link labels are the interface texts of the negotiated page language;
   * the example link's prefix and the example's name are joined with a single space, as before.
   */
  private List<Map<String, String>> linksOf(InterfaceTexts texts) {
    List<Map<String, String>> links = new ArrayList<>();
    links.add(
        link(
            texts.text(InterfaceTexts.DATASET_DESCRIPTION_LABEL),
            tenant.base() + DatasetDescriptionHandler.PATH));
    String sparqlPath = null;
    for (EndpointConfiguration e : tenant.endpoints()) {
      if (e.kind() == EndpointConfiguration.Kind.SPARQL) {
        sparqlPath = e.path();
        links.add(link(texts.text(InterfaceTexts.SPARQL_ENDPOINT_LABEL), tenant.base() + e.path()));
      }
      if (e.kind() == EndpointConfiguration.Kind.DOCUMENT) {
        links.add(link(texts.text(InterfaceTexts.DOCUMENTS_LABEL), tenant.base() + e.path()));
      }
      if (e.kind() == EndpointConfiguration.Kind.REDIRECT) {
        links.add(
            link(texts.text(InterfaceTexts.IDENTIFIER_REDIRECTS_LABEL), tenant.base() + e.path()));
      }
    }
    if (sparqlPath != null) {
      for (TenantConfiguration.ExampleQuery example : tenant.examples()) {
        links.add(
            link(
                texts.text(InterfaceTexts.EXAMPLE_QUERY_LABEL) + " " + example.name(),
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
