package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantRequestCondition;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.application.service.CrossSourceSearchService;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.time.Clock;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Registers every configured endpoint as a Spring MVC route at start-up (ADR 0031, decision 8), one
 * handler instance per endpoint. Each kind has its own handler class; features 001 to 003 register
 * the {@code redirect}, {@code document} and {@code static} kinds, feature 022 the {@code
 * collection} kind (FR-HTML-05), feature 038 the {@code events} kind (FR-ES-01 phase 2), feature
 * 035 the {@code search} kind (FR-SRCH-01), feature 052 the opt-in federated query editor at {@code
 * /editor} (FR-HTML-08, ADR 0025 phase 3), registered per tenant outside the endpoint kinds like
 * the sitemap and robots.txt. A {@code document} or {@code collection} handler gets the {@link
 * DescriptionCache} (feature 002) and an {@link EntityTags} for its tenant, which computes the
 * entity tags of its responses (ADR 0020).
 */
@Component
public class EndpointRouteRegistrar implements SmartInitializingSingleton {

  private final RequestMappingHandlerMapping handlerMapping;
  private final WebAdapterConfiguration configuration;
  private final org.thymeleaf.spring6.SpringTemplateEngine templateEngine;
  private final GetResourceUseCase useCase;
  private final DescriptionCache descriptionCache;
  private final DeploymentInfo deploymentInfo;
  private final MetricsRecorder metricsRecorder;
  private final Map<String, DataSourceBinding> dataSources;
  private final Map<String, SearchPort> searchPorts;
  private final Map<String, CrossSourceSearchService> crossSourceSearchServices;
  private final MeterRegistry meterRegistry;

  public EndpointRouteRegistrar(
      @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping,
      WebAdapterConfiguration configuration,
      org.thymeleaf.spring6.SpringTemplateEngine templateEngine,
      GetResourceUseCase useCase,
      DescriptionCache descriptionCache,
      DeploymentInfo deploymentInfo,
      MetricsRecorder metricsRecorder,
      ObjectProvider<Map<String, DataSourceBinding>> dataSources,
      ObjectProvider<Map<String, SearchPort>> searchPorts,
      ObjectProvider<Map<String, CrossSourceSearchService>> crossSourceSearchServices,
      ObjectProvider<MeterRegistry> meterRegistry) {
    this.handlerMapping = handlerMapping;
    this.configuration = configuration;
    this.templateEngine = templateEngine;
    this.useCase = useCase;
    this.descriptionCache = descriptionCache;
    this.deploymentInfo = deploymentInfo;
    this.metricsRecorder = metricsRecorder;
    this.dataSources = dataSources.getIfAvailable(Map::of);
    this.searchPorts = searchPorts.getIfAvailable(Map::of);
    this.crossSourceSearchServices = crossSourceSearchServices.getIfAvailable(Map::of);
    this.meterRegistry = meterRegistry.getIfAvailable();
  }

  @Override
  public void afterSingletonsInstantiated() {
    for (TenantConfiguration tenant : configuration.tenants()) {
      // Feature 016 (FR-HTML-15) / feature 056 (ADR 0084): one derived-statistics cache per
      // tenant, shared by the front page and the well-known description, whose background refresh
      // is started once here.
      DatasetStatistics statistics = statisticsOf(tenant);
      // AC-2.5 (spec 094, ADR 0122, decision 9, as amended): ONE immutable snapshot of the
      // tenant's cross-domain extracts per application start, shared by the document, collection
      // and dataset-description handlers below, so the extract bytes are read once per tenant per
      // boot — not once per endpoint. It is a plain value passed by construction, never a static
      // cache, and it never reloads within a boot (restart-only contract).
      CrossDomainExtractSnapshot crossDomainExtracts =
          CrossDomainExtractSnapshot.of(tenant.labelSources());
      for (EndpointConfiguration endpoint : tenant.endpoints()) {
        if (endpoint.kind() == EndpointConfiguration.Kind.REDIRECT) {
          registerRedirect(tenant, endpoint);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.DOCUMENT) {
          registerDocument(tenant, endpoint, crossDomainExtracts);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.STATIC) {
          registerStatic(tenant, endpoint);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.SPARQL) {
          registerSparql(tenant, endpoint);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.PAGE) {
          registerPage(tenant, endpoint, statistics);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.PORTAL) {
          registerPortal(tenant, endpoint);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.COLLECTION) {
          registerCollection(tenant, endpoint, crossDomainExtracts);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.EVENTS) {
          registerEvents(tenant, endpoint);
        } else if (endpoint.kind() == EndpointConfiguration.Kind.SEARCH) {
          registerSearch(tenant, endpoint);
        }
      }
      // Feature 006 (FR-META-01): every tenant also serves its dataset description at the fixed
      // well-known path, with the derived statistics of feature 016 shared with the front page.
      registerDatasetDescription(tenant, statistics, crossDomainExtracts);
      // Feature 018 (FR-HTML-16, ADR 0019): every tenant also serves its sitemap and robots.txt.
      registerSitemap(tenant);
      registerRobots(tenant);
      // Feature 052 (FR-HTML-08, ADR 0025, phase 3): the tenants that enable query-editor also
      // serve the federated query editor at /editor.
      registerQueryEditor(tenant);
      // Feature 096, phase 1 (ADR 0124, decision 6): every tenant also serves the pinned editor
      // island script from its own host, with no new configuration.
      registerEditorIsland(tenant);
    }
    registerFallback();
  }

  /**
   * Registers a {@code sparql} endpoint (FR-SPARQL-01): caller's queries on the endpoint's data
   * source, policy-checked (ADR 0011), and the service description (FR-META-03) when no query is
   * given.
   */
  private void registerSparql(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    String dataSourceName =
        endpoint.dataSource() != null ? endpoint.dataSource() : tenant.defaultDataSource();
    DataSourceBinding binding = dataSources.get(dataSourceName);
    if (binding == null) {
      throw new IllegalStateException(
          "SPARQL endpoint "
              + endpoint.path()
              + " of tenant '"
              + tenant.id()
              + "' names data source '"
              + dataSourceName
              + "', which is not configured");
    }
    SparqlEndpointHandler handler =
        new SparqlEndpointHandler(tenant, endpoint, binding, templateEngine);
    Method method =
        ReflectionUtils.findMethod(SparqlEndpointHandler.class, "handle", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD, RequestMethod.POST)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers a {@code page} endpoint (FR-HTML-02): the domain's front page, HTML by default, the
   * dataset description in RDF (feature 013). The front page's content blocks (FR-HTML-09, feature
   * 015) run on the endpoint's data source, so the handler gets its binding; without a configured
   * data source the blocks are reported as failed. The background refresh of the blocks (feature
   * 059, NFR-PERF-02 phase 3, ADR 0087) starts here and runs only when the tenant enables {@code
   * cache-refresh}.
   */
  private void registerPage(
      TenantConfiguration tenant, EndpointConfiguration endpoint, DatasetStatistics statistics) {
    String dataSourceName =
        endpoint.dataSource() != null ? endpoint.dataSource() : tenant.defaultDataSource();
    DataSourceBinding binding = dataSourceName != null ? dataSources.get(dataSourceName) : null;
    PageEndpointHandler handler =
        new PageEndpointHandler(
            tenant,
            endpoint,
            binding,
            templateEngine,
            statistics,
            Clock.systemUTC(),
            meterRegistry);
    handler.start();
    Method method =
        ReflectionUtils.findMethod(PageEndpointHandler.class, "serve", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers the dataset description at {@code /.well-known/void} (FR-META-01), negotiated like a
   * document (feature 005, ADR 0027).
   */
  private void registerDatasetDescription(
      TenantConfiguration tenant,
      DatasetStatistics statistics,
      CrossDomainExtractSnapshot crossDomainExtracts) {
    DatasetDescriptionHandler handler =
        new DatasetDescriptionHandler(tenant, templateEngine, statistics, crossDomainExtracts);
    Method method =
        ReflectionUtils.findMethod(
            DatasetDescriptionHandler.class, "describe", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(DatasetDescriptionHandler.PATH)
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * The derived dataset statistics of a tenant (FR-HTML-15, feature 016; background refresh since
   * feature 056, ADR 0084): queried from the tenant's default data source at the public access
   * level, cached per tenant and shared by the front page and the well-known description. The
   * background refresh starts here and runs only when the tenant enables {@code cache-refresh}.
   */
  private DatasetStatistics statisticsOf(TenantConfiguration tenant) {
    DataSourceBinding binding =
        tenant.defaultDataSource() != null ? dataSources.get(tenant.defaultDataSource()) : null;
    DatasetStatistics statistics = new DatasetStatistics(tenant, binding);
    statistics.start();
    return statistics;
  }

  /**
   * Registers the sitemap at {@code /sitemap.xml} (FR-HTML-16): the entry-point document URIs,
   * discovered once per boot at the public access level.
   */
  private void registerSitemap(TenantConfiguration tenant) {
    DataSourceBinding binding =
        tenant.defaultDataSource() != null ? dataSources.get(tenant.defaultDataSource()) : null;
    java.util.function.Function<String, String> mapper =
        ResourceToDocumentMapper.of(tenant).orElse(uri -> null);
    SitemapHandler handler = new SitemapHandler(tenant, binding, mapper);
    Method method =
        ReflectionUtils.findMethod(SitemapHandler.class, "serve", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(SitemapHandler.PATH)
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers {@code /robots.txt} (FR-HTML-16): the sitemap in production, disallow-all outside.
   */
  private void registerRobots(TenantConfiguration tenant) {
    RobotsTxtHandler handler = new RobotsTxtHandler(tenant, configuration.production());
    Method method =
        ReflectionUtils.findMethod(RobotsTxtHandler.class, "serve", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(RobotsTxtHandler.PATH)
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers a {@code portal} endpoint (FR-HTML-08): the portal page listing every published
   * domain of this deployment, from the tenant configuration. The background refresh of the
   * catalogue discovery (feature 059, NFR-PERF-02 phase 3, ADR 0087) starts here and runs only when
   * the tenant enables {@code cache-refresh}.
   */
  private void registerPortal(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    // Feature 026 (FR-HTML-08): the portal discovers domains from the umbrella tenant's catalogue
    // on its default data source when portal-source is catalogue or both.
    DataSourceBinding binding =
        tenant.defaultDataSource() != null ? dataSources.get(tenant.defaultDataSource()) : null;
    PortalEndpointHandler handler =
        new PortalEndpointHandler(
            tenant,
            endpoint,
            configuration.tenants(),
            binding,
            templateEngine,
            Clock.systemUTC(),
            meterRegistry);
    handler.start();
    Method method =
        ReflectionUtils.findMethod(PortalEndpointHandler.class, "serve", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers a {@code collection} endpoint (FR-HTML-05, feature 022): a SKOS collection with its
   * members, configured like a {@code document} endpoint — the handler resolves the collection's
   * resource URI from the path variables and fetches its description graph through the use case,
   * with the same {@link DescriptionCache} and {@link EntityTags} as a document handler.
   */
  private void registerCollection(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      CrossDomainExtractSnapshot crossDomainExtracts) {
    CollectionEndpointHandler handler =
        new CollectionEndpointHandler(
            tenant,
            endpoint,
            useCase,
            descriptionCache,
            new EntityTags(deploymentInfo, tenant, crossDomainExtracts),
            templateEngine,
            metricsRecorder);
    Method method =
        ReflectionUtils.findMethod(
            CollectionEndpointHandler.class, "serve", Map.class, HttpServletRequest.class);
    // No produces condition: the handler negotiates the format itself, like the document handler,
    // so a request with an Accept header that matches no offered format is answered with 406, not
    // with the 404 of the fallback.
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers an {@code events} endpoint (FR-ES-01 phase 2, feature 038): the domain's event stream
   * as a stream page — HTML by default, the events as an RDF graph for RDF Accept headers. The
   * tenant's configured event query runs on the endpoint's data source at the public access level,
   * bounded and cached per boot, like the front-page blocks; without a configured data source the
   * stream reads as empty.
   */
  private void registerEvents(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    String dataSourceName =
        endpoint.dataSource() != null ? endpoint.dataSource() : tenant.defaultDataSource();
    DataSourceBinding binding = dataSourceName != null ? dataSources.get(dataSourceName) : null;
    EventsEndpointHandler handler =
        new EventsEndpointHandler(tenant, endpoint, binding, templateEngine);
    Method method =
        ReflectionUtils.findMethod(EventsEndpointHandler.class, "serve", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers a {@code search} endpoint (FR-SRCH-01, feature 035): keyword search over the
   * endpoint's data source through its own full-text index, behind the {@link SearchPort} the
   * bootstrap wired for this tenant and endpoint (keyed {@code tenantId:endpointPath}, like the
   * query catalog). The handler gets the endpoint's data-source binding for its time-out and result
   * ceiling; without a data source or port the page answers that search is unavailable. When the
   * tenant names several data sources (FR-SRCH-02, feature 054, ADR 0082), the bootstrap also wired
   * a {@link CrossSourceSearchService} under the same key and the handler merges the sources' hits
   * through it instead; the fan-out stays in the application service.
   */
  private void registerSearch(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    String dataSourceName =
        endpoint.dataSource() != null ? endpoint.dataSource() : tenant.defaultDataSource();
    DataSourceBinding binding = dataSourceName != null ? dataSources.get(dataSourceName) : null;
    SearchPort searchPort = searchPorts.get(tenant.id() + ":" + endpoint.path());
    CrossSourceSearchService crossSourceSearch =
        crossSourceSearchServices.get(tenant.id() + ":" + endpoint.path());
    SearchEndpointHandler handler =
        new SearchEndpointHandler(
            tenant, endpoint, binding, searchPort, templateEngine, crossSourceSearch);
    Method method =
        ReflectionUtils.findMethod(SearchEndpointHandler.class, "serve", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers the federated query editor at {@code /editor} (FR-HTML-08, feature 052, phase 3, ADR
   * 0025) for the tenants that enable {@code query-editor}: an HTML page with a SPARQL query
   * textarea and a results area, wired to Comunica in the visitor's browser over the tenant's
   * published sources. A tenant that does not enable it gets no route, so the fallback answers 404,
   * exactly as before feature 052.
   */
  private void registerQueryEditor(TenantConfiguration tenant) {
    if (!tenant.queryEditor().enabled()) {
      return;
    }
    QueryEditorHandler handler = new QueryEditorHandler(tenant, templateEngine);
    Method method =
        ReflectionUtils.findMethod(QueryEditorHandler.class, "serve", HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(QueryEditorHandler.PATH)
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers the editor island's static route (feature 096, phase 1, ADR 0124 decision 6; spec 096
   * AC-2.1): the vendored, version-pinned island script and its licence notice, served from
   * SPieGeL's own host through the existing {@link StaticEndpointHandler} — classpath-first
   * resolution, immutable caching, 404 for a missing file — at the fixed path of {@link
   * EditorIsland#PATH_TEMPLATE}. Like the sitemap, robots.txt and {@code /editor} routes, it is
   * registered per tenant outside the endpoint kinds, so no tenant configuration is needed and a
   * tenant that never renders an editor page simply never references the file.
   */
  private void registerEditorIsland(TenantConfiguration tenant) {
    StaticEndpointHandler handler =
        new StaticEndpointHandler(tenant, EditorIsland.endpointConfiguration());
    Method method =
        ReflectionUtils.findMethod(
            StaticEndpointHandler.class, "serve", Map.class, HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(EditorIsland.PATH_TEMPLATE)
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  private void registerFallback() {
    NotFoundFallbackHandler handler = new NotFoundFallbackHandler(templateEngine);
    Method method =
        ReflectionUtils.findMethod(
            NotFoundFallbackHandler.class, "handle", HttpServletRequest.class);
    // No methods condition, so the fallback matches every method: GET and HEAD are answered with
    // 404, every other method with 405 and Allow: GET, HEAD (AC-4.6).
    RequestMappingInfo info = RequestMappingInfo.paths("/{*path}").build();
    handlerMapping.registerMapping(info, handler, method);
  }

  private void registerRedirect(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    RedirectEndpointHandler handler = new RedirectEndpointHandler(tenant, endpoint);
    Method method =
        ReflectionUtils.findMethod(
            RedirectEndpointHandler.class, "redirect", Map.class, HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  private void registerDocument(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      CrossDomainExtractSnapshot crossDomainExtracts) {
    // Feature 030 (FR-HTML-05): the thesaurus hierarchy of concept scheme pages uses only the
    // tenant's default data source; page blocks and events instead honour an endpoint override.
    // Without a default source no section is shown.
    DataSourceBinding binding =
        tenant.defaultDataSource() != null ? dataSources.get(tenant.defaultDataSource()) : null;
    DocumentEndpointHandler handler =
        new DocumentEndpointHandler(
            tenant,
            endpoint,
            useCase,
            descriptionCache,
            new EntityTags(deploymentInfo, tenant, crossDomainExtracts),
            templateEngine,
            metricsRecorder,
            binding);
    Method method =
        ReflectionUtils.findMethod(
            DocumentEndpointHandler.class, "describe", Map.class, HttpServletRequest.class);
    // No produces condition: the handler negotiates the format itself (story 3, FR-3), so a
    // request with an Accept header that matches no offered format reaches the handler and is
    // answered with 406, not with the 404 of the fallback.
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }

  /**
   * Registers a {@code static} endpoint: files from the endpoint's location directory, matched on
   * the path as sent, so a file such as {@code /context/v1.jsonld} keeps its format suffix (ADR
   * 0031, decision 9).
   */
  private void registerStatic(TenantConfiguration tenant, EndpointConfiguration endpoint) {
    StaticEndpointHandler handler = new StaticEndpointHandler(tenant, endpoint);
    Method method =
        ReflectionUtils.findMethod(
            StaticEndpointHandler.class, "serve", Map.class, HttpServletRequest.class);
    RequestMappingInfo info =
        RequestMappingInfo.paths(endpoint.path())
            .methods(RequestMethod.GET, RequestMethod.HEAD)
            .customCondition(new TenantRequestCondition(tenant))
            .build();
    handlerMapping.registerMapping(info, handler, method);
  }
}
