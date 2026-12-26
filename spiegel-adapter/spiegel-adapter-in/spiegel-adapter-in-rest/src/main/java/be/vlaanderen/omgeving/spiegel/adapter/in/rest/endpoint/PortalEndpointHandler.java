package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.refresh.ParallelRefreshRunner;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceResolver;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.DCAT;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 *
 * <p>Since feature 059 (NFR-PERF-02 phase 3, ADR 0087) the discovery cache gets the same
 * refresh-ahead, stale-if-error and drop semantics as the description cache (feature 048, ADR 0075)
 * and the derived dataset statistics (feature 056, ADR 0084), reusing the tenant's {@code
 * cache-refresh} settings: when the tenant enables {@code cache-refresh}, a background round
 * re-runs the catalogue query when the cached discovery comes within {@code refreshAheadSeconds} of
 * its {@code ttlSeconds} expiry, so a request hits a fresh discovery. A failed re-run keeps serving
 * the previous discovery (stale-if-error) and is not retried within the stale window; after {@code
 * maxStaleSeconds} the discovery is dropped and the next request re-runs it synchronously, like any
 * cache miss. Failures are logged and metered on {@link MetricsRecorder#CACHE_REFRESH_FAILURES}
 * tagged by tenant; a successful refresh starts a new freshness interval and clears the failure.
 * Without {@code cache-refresh} nothing changes: the discovery is computed on the first request and
 * lives until the end of the boot.
 *
 * <p>Since feature 077 (NFR-PERF-02 phase 5, ADR 0105) the round runs its due reload through the
 * same bounded, deadline-prioritised worker pool as the other web-adapter refreshes ({@link
 * ParallelRefreshRunner}): the discovery is this cache's single cached value, so a round has at
 * most one due reload and the bound and the order apply trivially — the round still returns only
 * when the reload is done, bounded by the data-source timeout exactly as before. The tick, the
 * refresh-ahead window, the stale-if-error bound, the drop and the failure metering are unchanged.
 */
public class PortalEndpointHandler implements AutoCloseable {

  /** The default interval between two refresh rounds (feature 059): one second. */
  public static final long DEFAULT_TICK_SECONDS = 1;

  /** The worker-thread name prefix of the discovery refresh pool (feature 077, ADR 0105). */
  private static final String REFRESH_WORKER_PREFIX = "spiegel-portal-discovery-refresh-worker-";

  private static final Logger log = LoggerFactory.getLogger(PortalEndpointHandler.class);

  /** The maximum number of domains discovered from the catalogue in one boot. */
  private static final int MAX_DISCOVERED_DOMAINS = 100;

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final List<TenantConfiguration> allTenants;
  private final DataSourceBinding binding;
  private final Clock clock;
  private final MeterRegistry registry;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final SpringTemplateEngine templateEngine;
  private final ParallelRefreshRunner refreshRunner;

  /** The domains discovered from the catalogue of this boot; computed once, then cached. */
  private volatile List<Map<String, String>> discoveredDomains;

  private volatile boolean discoveryFailed;

  /**
   * When the cached discovery was stored (feature 059); only meaningful when {@code
   * discoveredDomains} is.
   */
  private volatile long storedAtMillis;

  /**
   * The first failed background refresh of the current stale episode (feature 059); {@code null}
   * while no refresh has failed.
   */
  private volatile Long failedAtMillis;

  private ScheduledExecutorService scheduler;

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
    this(tenant, endpoint, allTenants, binding, templateEngine, Clock.systemUTC(), null);
  }

  /**
   * Creates the handler with the given clock and meter registry (a manual clock and a simple
   * registry in tests, so the background refresh can be tested without waiting), and the default
   * refresh parallelism of {@link ParallelRefreshRunner#DEFAULT_PARALLELISM} due reloads.
   *
   * @param tenant the umbrella tenant, for the portal source, query and cache-refresh settings
   * @param endpoint the portal endpoint
   * @param allTenants every tenant of the deployment, for the configuration source
   * @param binding the tenant's default data source; {@code null} discovers nothing
   * @param templateEngine the template engine of the HTML answer
   * @param clock the clock that times the cached discovery and the refresh rounds
   * @param registry the meter registry for the refresh-failure counter; {@code null} meters nothing
   */
  public PortalEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      List<TenantConfiguration> allTenants,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine,
      Clock clock,
      MeterRegistry registry) {
    this(
        tenant,
        endpoint,
        allTenants,
        binding,
        templateEngine,
        clock,
        registry,
        ParallelRefreshRunner.DEFAULT_PARALLELISM);
  }

  /**
   * Creates the handler with the given clock, meter registry and refresh parallelism (feature 077,
   * ADR 0105: the maximum number of due reloads executed at the same time; {@link
   * ParallelRefreshRunner#DEFAULT_PARALLELISM} in the wiring, so no call site changes).
   *
   * @param tenant the umbrella tenant, for the portal source, query and cache-refresh settings
   * @param endpoint the portal endpoint
   * @param allTenants every tenant of the deployment, for the configuration source
   * @param binding the tenant's default data source; {@code null} discovers nothing
   * @param templateEngine the template engine of the HTML answer
   * @param clock the clock that times the cached discovery and the refresh rounds
   * @param registry the meter registry for the refresh-failure counter; {@code null} meters nothing
   * @param parallelism the maximum number of due reloads executed at the same time, at least 1
   */
  public PortalEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      List<TenantConfiguration> allTenants,
      DataSourceBinding binding,
      SpringTemplateEngine templateEngine,
      Clock clock,
      MeterRegistry registry,
      int parallelism) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.allTenants = allTenants;
    this.binding = binding;
    this.templateEngine = templateEngine;
    this.clock = clock;
    this.registry = registry;
    this.refreshRunner = new ParallelRefreshRunner(REFRESH_WORKER_PREFIX, parallelism);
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
      Map<String, Object> view =
          portalModel(portalUri, language, LicenceResolver.licenceOf(request));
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

  /**
   * The portal template model: the portal URI, its language, the caller-resolved licence (ADR 0120
   * decision 6, approved 2026-12-25), the domains and a failure note.
   *
   * <p>Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed text of the portal
   * template — the note shown when the domain catalogue could not be loaded — follows the
   * negotiated page language through {@link InterfaceTexts}, carried on the view as the {@code
   * texts} map, the same mechanism feature 074 wired into {@link HtmlView}. The base bundle holds
   * the current words, so a page in a language without a bundle renders byte-identical to before;
   * since feature 078 (ADR 0106) the default language nl renders Dutch on purpose.
   */
  private Map<String, Object> portalModel(
      String portalUri, LanguageNegotiator.Selection language, String licence) {
    Map<String, Object> view = new LinkedHashMap<>();
    InterfaceTexts texts = InterfaceTexts.of(language.language());
    view.put("portalUri", portalUri);
    view.put("pageLang", language.language());
    // FR-META-02 (ADR 0120 decision 6, approved 2026-12-25): the caller-resolved footer licence.
    view.put("licence", licence);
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
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("portalDiscoveryFailed", texts.text(InterfaceTexts.PORTAL_DISCOVERY_FAILED));
    // Feature 089 (ADR 0117, decision 4): the skip link's text is an interface text too.
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    view.put("texts", textLabels);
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
   * yields an empty list and sets the failure note. Package-private so a test can drive the serving
   * path directly with a manual clock (feature 059).
   */
  List<Map<String, String>> discoveredDomains() {
    List<Map<String, String>> discovered = discoveredDomains;
    if (discovered == null) {
      discovered = discoverDomains();
      discoveredDomains = discovered;
      // A fresh computation starts a new freshness interval and clears a previous refresh failure
      // (feature 059, ADR 0087).
      storedAtMillis = clock.millis();
      failedAtMillis = null;
    }
    return discovered;
  }

  /**
   * Whether the last discovery failed; triggers the discovery on the first call. Package-private so
   * a test can observe the serving path directly with a manual clock (feature 059).
   */
  boolean discoveryFailed() {
    discoveredDomains();
    return discoveryFailed;
  }

  private List<Map<String, String>> discoverDomains() {
    if (binding == null) {
      discoveryFailed = true;
      return List.of();
    }
    try {
      List<Map<String, String>> domains = queryCatalogue();
      discoveryFailed = false;
      return domains;
    } catch (Exception e) {
      discoveryFailed = true;
      return List.of();
    }
  }

  /**
   * Runs the portal query at the public access level, bounded, and returns the discovered domains;
   * throws when the query is rejected, the data source fails or the result is no SELECT, so the
   * background refresh can apply stale-if-error (feature 059, ADR 0087).
   */
  private List<Map<String, String>> queryCatalogue() {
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
      throw new IllegalStateException("The portal query did not return a SELECT result");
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
    return new ArrayList<>(byUri.values());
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
              Thread thread = new Thread(runnable, "spiegel-portal-discovery-refresh");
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
   * One refresh round (feature 059, ADR 0087; parallel since feature 077, ADR 0105): re-runs the
   * catalogue query when the cached discovery comes within {@code refreshAheadSeconds} of its
   * {@code ttlSeconds} expiry, so a request hits a fresh discovery. A failed re-run keeps serving
   * the previous discovery (stale-if-error) and is not retried within the stale window; after
   * {@code maxStaleSeconds} the discovery is dropped and the next request re-runs it synchronously,
   * like any cache miss. Called by the scheduler on each tick; public so a test can invoke it
   * directly with a manual clock, without waiting. Does nothing when the refresh is disabled or no
   * discovery is cached yet (the first request computes it).
   *
   * <p>The policy decisions stay on the calling thread and use the round's single clock reading:
   * the stale discovery whose bound has passed is dropped inline, immediately. The discovery is
   * this cache's single cached value, so a round has at most one due reload; it is submitted to the
   * bounded worker pool with its expiry as deadline (feature 077, ADR 0105), and the round returns
   * when the reload is done — bounded by the data-source timeout exactly as a serial round was.
   */
  public void refreshDue() {
    if (!refreshEnabled()) {
      return;
    }
    TenantConfiguration.CacheRefresh refresh = tenant.cacheRefresh();
    long now = clock.millis();
    if (discoveredDomains == null) {
      return;
    }
    Long failedAt = failedAtMillis;
    if (failedAt != null) {
      // Stale-if-error: the previous discovery may be served up to maxStaleSeconds after the
      // failed refresh, then it is dropped. No retry within the window (phase-1 retry semantics,
      // as the dataset statistics of feature 056, ADR 0084).
      if (now >= failedAt + refresh.maxStaleSeconds() * 1000) {
        discoveredDomains = null;
        failedAtMillis = null;
        log.debug(
            "Dropped the stale portal discovery of tenant {} after a failed refresh", tenant.id());
      }
      return;
    }
    long refreshFrom =
        storedAtMillis + (refresh.ttlSeconds() - refresh.refreshAheadSeconds()) * 1000;
    if (now < refreshFrom) {
      return;
    }
    // Due: prioritised by the discovery's expiry (feature 077, ADR 0105) and reloaded on the
    // bounded worker pool like every web-adapter refresh.
    refreshRunner.runAll(
        List.of(
            new ParallelRefreshRunner.DueReload(
                "discovery",
                storedAtMillis + refresh.ttlSeconds() * 1000,
                () -> reloadDiscovery(now, refresh))));
  }

  /** Re-runs the catalogue query of a due discovery and stores the fresh domains back. */
  private void reloadDiscovery(long now, TenantConfiguration.CacheRefresh refresh) {
    try {
      List<Map<String, String>> fresh = queryCatalogue();
      // A successful refresh starts a new freshness interval and clears a previous failure.
      discoveredDomains = fresh;
      discoveryFailed = false;
      storedAtMillis = now;
      failedAtMillis = null;
      log.debug(
          "Background refresh of the portal discovery of tenant {} stored fresh domains",
          tenant.id());
    } catch (RuntimeException failure) {
      // Stale-if-error: keep the previous discovery, mark the first failure (the bound does not
      // move), log and meter; the next request still sees the previous discovery.
      if (failedAtMillis == null) {
        failedAtMillis = now;
      }
      log.warn(
          "Background refresh of the portal discovery of tenant {} failed; the stale discovery may"
              + " be served for at most {} more seconds: {}",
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
      log.warn("Background portal discovery refresh round failed: {}", failure.toString());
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
