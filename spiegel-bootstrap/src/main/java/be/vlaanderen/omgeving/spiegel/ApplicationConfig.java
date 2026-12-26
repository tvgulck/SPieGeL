package be.vlaanderen.omgeving.spiegel;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvTable;
import be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository.CsvColumnMapping;
import be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository.CsvResourceRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonReaderSettings;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.repository.JsonPointerMapping;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.repository.JsonResourceRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.PostgresqlMapping;
import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlColumnMapping;
import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlPoolOptions;
import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlResourceRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlEndpointRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlQueryPort;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlSearchPort;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ConfigDrivenQueryCatalog;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ListQueries;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.QueryCatalog;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.TrinoMapping;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoColumnMapping;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoIdColumnCast;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoPoolConfig;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoResourceRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.xml.XmlTable;
import be.vlaanderen.omgeving.spiegel.adapter.out.xml.repository.XmlResourceRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.xml.repository.XmlXPathMapping;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher;
import be.vlaanderen.omgeving.spiegel.application.port.out.NoOpEventPublisher;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.application.service.CrossSourceSearchService;
import be.vlaanderen.omgeving.spiegel.application.service.DescriptionCeiling;
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import be.vlaanderen.omgeving.spiegel.cache.CacheRefresher;
import be.vlaanderen.omgeving.spiegel.cache.InMemoryDescriptionCache;
import be.vlaanderen.omgeving.spiegel.config.ConfigurationValidator;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.EndpointProperties;
import be.vlaanderen.omgeving.spiegel.config.ExampleQueries;
import be.vlaanderen.omgeving.spiegel.config.InvalidConfigurationException;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import be.vlaanderen.omgeving.spiegel.events.AsyncEventPublisher;
import be.vlaanderen.omgeving.spiegel.events.HttpEventPublisher;
import be.vlaanderen.omgeving.spiegel.events.RoutingEventPublisher;
import be.vlaanderen.omgeving.spiegel.health.DataSourceHealthIndicator;
import be.vlaanderen.omgeving.spiegel.repository.RoutingResourceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * Configures, instantiates, and wires the (framework-free) application services, in- and outbound
 * adapters into the Spring context. Maps the YAML properties to the adapters' own configuration
 * types (ADR 0028, decision 4).
 */
@Configuration
@ComponentScan(basePackages = {"be.vlaanderen.omgeving.spiegel"})
public class ApplicationConfig {

  /**
   * The default maximum number of results of one caller's query (NFR-OPS-02, ADR 0011, decision 9).
   */
  private static final int MAX_QUERY_RESULTS = 10_000;

  /** The counter of skipped cross-source search sources, tagged by tenant and source (ADR 0082). */
  private static final String SEARCH_SOURCE_FAILURES_METER = "spiegel.search.source_failures";

  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(ApplicationConfig.class);

  private final SpiegelProperties properties;

  public ApplicationConfig(SpiegelProperties properties) {
    this.properties = properties;
  }

  /** Maps the YAML tenant configuration to the web adapter's configuration type. */
  @Bean
  WebAdapterConfiguration webAdapterConfiguration() {
    List<TenantConfiguration> tenants =
        properties.tenants().entrySet().stream().map(this::toTenantConfiguration).toList();
    return new WebAdapterConfiguration(
        tenants, properties.trustedProxies(), properties.isProduction());
  }

  private TenantConfiguration toTenantConfiguration(Map.Entry<String, TenantProperties> entry) {
    TenantProperties tenant = entry.getValue();
    TenantProperties.Match match = tenant.match();
    List<EndpointConfiguration> endpointConfigurations =
        endpointsOf(tenant).values().stream()
            .map(ApplicationConfig::toEndpointConfiguration)
            .toList();
    return new TenantConfiguration(
        entry.getKey(),
        tenant.base(),
        match != null ? match.host() : null,
        match != null ? match.pathPrefix() : null,
        endpointConfigurations,
        tenant.jsonLdContext(),
        tenant.largeProperties(),
        tenant.inverseProperties(),
        tenant.pageSize() != null ? tenant.pageSize() : TenantProperties.DEFAULT_PAGE_SIZE,
        tenant.prefixes(),
        datasetMetadataOf(tenant, properties.dataSources()),
        tenant.defaultDataSource(),
        tenant.accessLevels() != null ? tenant.accessLevels() : java.util.Map.of(),
        tenant.languages() != null ? tenant.languages() : java.util.List.of(),
        examplesOf(tenant),
        blocksOf(tenant),
        sitemapQueriesOf(tenant),
        tenant.portalSource(),
        tenant.portalQuery(),
        imagePropertiesOf(tenant),
        tenant.imageUrlTemplate(),
        tenant.imageHosts(),
        labelSourcesOf(tenant),
        layoutsOf(tenant),
        hierarchyOf(tenant),
        renderRulesOf(tenant),
        mapSettingsOf(tenant),
        portalEntriesOf(tenant),
        distributionsOf(tenant),
        eventStreamOf(tenant),
        searchSettingsOf(tenant),
        eventPublishingOf(tenant),
        cacheRefreshOf(tenant),
        queryEditorOf(tenant),
        withdrawnStatusOf(tenant),
        tenant.licencePerLevel());
  }

  /**
   * Maps the tenant's dataset metadata (FR-META-01, FR-META-02), or {@code null} when the tenant
   * configures none of it. The SPARQL endpoint of the tenant's default data source, when that is a
   * SPARQL data source, is published as the dataset's access point. The configured data version and
   * release date (feature 025) flow into the description as {@code pav:version} and {@code
   * pav:createdOn}, into the sitemap's {@code lastmod} and into the description's entity tag. The
   * configured event streams and dumps (FR-ES-01, feature 029, ADR 0023) flow into the description
   * as {@code dcat:DataService}s linked via {@code dcat:accessService}.
   */
  private static TenantConfiguration.DatasetMetadata datasetMetadataOf(
      TenantProperties tenant, Map<String, DataSourceProperties> dataSources) {
    URI sparqlEndpoint = null;
    if (tenant.defaultDataSource() != null) {
      DataSourceProperties dataSource = dataSources.get(tenant.defaultDataSource());
      if (dataSource != null && "sparql".equals(dataSource.kind())) {
        sparqlEndpoint = dataSource.url();
      }
    }
    List<TenantConfiguration.DatasetMetadata.AccessPoint> accessPoints = accessPointsOf(tenant);
    if (tenant.title() == null
        && tenant.description() == null
        && tenant.publisher() == null
        && tenant.licence() == null
        && tenant.version() == null
        && tenant.releaseDate() == null
        && sparqlEndpoint == null
        && accessPoints.isEmpty()) {
      return null;
    }
    return new TenantConfiguration.DatasetMetadata(
        tenant.title(),
        tenant.description(),
        tenant.publisher(),
        tenant.licence(),
        tenant.version(),
        tenant.releaseDate(),
        sparqlEndpoint,
        accessPoints);
  }

  /**
   * Maps the tenant's event streams and dumps (FR-ES-01, FR-META-01, feature 029, ADR 0023) to the
   * web adapter's access points: the streams first, then the dumps.
   */
  private static List<TenantConfiguration.DatasetMetadata.AccessPoint> accessPointsOf(
      TenantProperties tenant) {
    List<TenantConfiguration.DatasetMetadata.AccessPoint> accessPoints =
        new java.util.ArrayList<>();
    for (TenantProperties.AccessPointProperties stream : tenant.eventStreams()) {
      accessPoints.add(
          new TenantConfiguration.DatasetMetadata.AccessPoint(
              stream.name(), stream.endpointUrl(), stream.mediaType()));
    }
    for (TenantProperties.AccessPointProperties dump : tenant.dumps()) {
      accessPoints.add(
          new TenantConfiguration.DatasetMetadata.AccessPoint(
              dump.name(), dump.endpointUrl(), dump.mediaType()));
    }
    return accessPoints;
  }

  /**
   * Maps the tenant's example queries (FR-SPARQL-04) to the web adapter's type, loading every
   * {@code .rq} file from the classpath; a missing file fails the boot.
   */
  private static List<TenantConfiguration.ExampleQuery> examplesOf(TenantProperties tenant) {
    return tenant.examples().stream()
        .map(
            example ->
                new TenantConfiguration.ExampleQuery(
                    example.name(),
                    example.description(),
                    ExampleQueries.loadQuery(example.file())))
        .toList();
  }

  /**
   * Maps the tenant's front-page blocks (FR-HTML-09), or the shared defaults when the tenant
   * configures none; the default limit is 100 entries per block.
   */
  private static List<TenantConfiguration.Block> blocksOf(TenantProperties tenant) {
    if (tenant.blocks().isEmpty()) {
      return TenantConfiguration.DEFAULT_BLOCKS;
    }
    return tenant.blocks().stream()
        .map(
            block ->
                new TenantConfiguration.Block(
                    block.name(), block.query(), block.limit() != null ? block.limit() : 100))
        .toList();
  }

  /**
   * Maps the tenant's sitemap entry-point queries (FR-HTML-16), or the shared defaults when the
   * tenant configures none; the default limit is 1000 entries per query.
   */
  private static List<TenantConfiguration.Block> sitemapQueriesOf(TenantProperties tenant) {
    if (tenant.sitemapQueries().isEmpty()) {
      return TenantConfiguration.DEFAULT_SITEMAP_QUERIES;
    }
    return tenant.sitemapQueries().stream()
        .map(
            query ->
                new TenantConfiguration.Block(
                    query.name(), query.query(), query.limit() != null ? query.limit() : 1000))
        .toList();
  }

  /**
   * Maps the tenant's image properties (FR-HTML-14), or the shared defaults ({@code
   * foaf:depiction}, {@code schema:image}, {@code foaf:img}) when the tenant configures none.
   */
  private static List<String> imagePropertiesOf(TenantProperties tenant) {
    return tenant.imageProperties().isEmpty()
        ? TenantConfiguration.DEFAULT_IMAGE_PROPERTIES
        : tenant.imageProperties();
  }

  /**
   * Maps the tenant's label sources (FR-HTML-11, feature 027, ADR 0021; feature 094, AC-2.5): the
   * reviewed extracts of external vocabularies and the explicit cross-domain extracts as classpath
   * resources, or {@code null} when the tenant configures neither. The cross-domain component is
   * mapped separately so that only it joins the configuration version and the entity tags.
   */
  private static TenantConfiguration.LabelSources labelSourcesOf(TenantProperties tenant) {
    if (tenant.labelSources() == null) {
      return null;
    }
    java.util.List<String> files = tenant.labelSources().files();
    java.util.List<String> crossDomainFiles = tenant.labelSources().crossDomainFiles();
    if (files == null && crossDomainFiles == null) {
      return null;
    }
    return new TenantConfiguration.LabelSources(files, crossDomainFiles);
  }

  /**
   * Maps the tenant's page-layout rules (FR-HTML-03, feature 028) to the web adapter's type; empty
   * when the tenant configures none. A rule that is invalid (no template, both or neither of type
   * and pattern, an invalid regex) fails the boot here, at the mapping.
   */
  private static TenantConfiguration.Layouts layoutsOf(TenantProperties tenant) {
    TenantProperties.LayoutsProperties layouts = tenant.layouts();
    if (layouts == null || layouts.rules() == null) {
      return TenantConfiguration.Layouts.EMPTY;
    }
    return new TenantConfiguration.Layouts(
        layouts.rules().stream()
            .map(
                rule ->
                    new TenantConfiguration.LayoutRule(
                        rule.template(), rule.type(), rule.pattern()))
            .toList());
  }

  /**
   * Maps the tenant's thesaurus hierarchy settings (FR-HTML-05, feature 030) to the web adapter's
   * type; disabled with the shared defaults when the tenant configures none. An invalid depth or
   * node bound fails the boot here, at the mapping, like an invalid layout rule.
   */
  private static TenantConfiguration.Hierarchy hierarchyOf(TenantProperties tenant) {
    TenantProperties.HierarchyProperties hierarchy = tenant.hierarchy();
    if (hierarchy == null) {
      return TenantConfiguration.Hierarchy.DEFAULT;
    }
    return new TenantConfiguration.Hierarchy(
        hierarchy.enabled() != null && hierarchy.enabled(),
        hierarchy.maxDepth() != null
            ? hierarchy.maxDepth()
            : TenantConfiguration.Hierarchy.DEFAULT_MAX_DEPTH,
        hierarchy.maxNodes() != null
            ? hierarchy.maxNodes()
            : TenantConfiguration.Hierarchy.DEFAULT_MAX_NODES);
  }

  /**
   * Maps the tenant's data-dependent rendering rules (FR-HTML-06, feature 031) to the web adapter's
   * type; empty when the tenant configures none, in which case only the shipped defaults apply. A
   * rule that is invalid (no renderer or an unknown one, both or neither of datatype and predicate)
   * fails the boot here, at the mapping.
   */
  private static TenantConfiguration.RenderRules renderRulesOf(TenantProperties tenant) {
    TenantProperties.RenderRulesProperties renderRules = tenant.renderRules();
    if (renderRules == null || renderRules.rules() == null) {
      return TenantConfiguration.RenderRules.EMPTY;
    }
    return new TenantConfiguration.RenderRules(
        renderRules.rules().stream()
            .map(
                rule ->
                    new TenantConfiguration.RenderRule(
                        rule.datatype(), rule.predicate(), rule.renderer()))
            .toList());
  }

  /**
   * Maps the tenant's map settings (FR-HTML-07, feature 032, phase 1; FR-HTML-06, feature 053,
   * phase 1 and its 2026-12-24 marker-stylesheet/CSP amendment) to the web adapter's type: the URL
   * template of the map viewer, the predicates whose literal values count as geometries, and the
   * interactive map settings (tile host, pinned library URL, enabled flag, pinned stylesheet URL);
   * {@link TenantConfiguration.MapSettings#EMPTY} when the tenant configures none, in which case
   * the HTML pages render exactly as before. An invalid library or stylesheet URL fails the boot
   * here, at the mapping, like an invalid layout rule.
   */
  private static TenantConfiguration.MapSettings mapSettingsOf(TenantProperties tenant) {
    TenantProperties.MapSettingsProperties mapSettings = tenant.mapSettings();
    if (mapSettings == null) {
      return TenantConfiguration.MapSettings.EMPTY;
    }
    return new TenantConfiguration.MapSettings(
        mapSettings.viewerUrlTemplate(),
        mapSettings.geometryPredicates(),
        mapSettings.tileHost(),
        mapSettings.libraryUrl(),
        Boolean.TRUE.equals(mapSettings.interactiveEnabled()),
        mapSettings.stylesheetUrl());
  }

  /**
   * Maps the tenant's externally published domains (FR-HTML-08, feature 033) to the web adapter's
   * type; empty when the tenant configures none. An entry without a name or a url fails the boot
   * here, at the mapping.
   */
  private static TenantConfiguration.PortalEntries portalEntriesOf(TenantProperties tenant) {
    TenantProperties.PortalEntriesProperties portalEntries = tenant.portalEntries();
    if (portalEntries == null || portalEntries.entries() == null) {
      return TenantConfiguration.PortalEntries.EMPTY;
    }
    return new TenantConfiguration.PortalEntries(
        portalEntries.entries().stream()
            .map(
                entry ->
                    new TenantConfiguration.PortalEntry(
                        entry.name(), entry.description(), entry.url()))
            .toList());
  }

  /**
   * Maps the tenant's distribution rules (FR-HTML-13, feature 036) to the web adapter's type; empty
   * when the tenant configures none, in which case pages render exactly as before. A rule that is
   * invalid (no label or url-template, both or neither of type and pattern, an invalid regex) fails
   * the boot here, at the mapping.
   */
  private static TenantConfiguration.Distributions distributionsOf(TenantProperties tenant) {
    TenantProperties.DistributionsProperties distributions = tenant.distributions();
    if (distributions == null || distributions.rules() == null) {
      return TenantConfiguration.Distributions.EMPTY;
    }
    return new TenantConfiguration.Distributions(
        distributions.rules().stream()
            .map(
                rule ->
                    new TenantConfiguration.DistributionRule(
                        rule.label(),
                        rule.urlTemplate(),
                        rule.mediaType(),
                        rule.type(),
                        rule.pattern()))
            .toList());
  }

  /**
   * Maps the tenant's event stream settings (FR-ES-01, feature 038, phase 2) to the web adapter's
   * type; the shipped defaults when the tenant configures none. An invalid max-events fails the
   * boot here, at the mapping, like an invalid layout rule.
   */
  private static TenantConfiguration.EventStream eventStreamOf(TenantProperties tenant) {
    TenantProperties.EventStreamProperties eventStream = tenant.eventStream();
    if (eventStream == null) {
      return TenantConfiguration.EventStream.DEFAULT;
    }
    return new TenantConfiguration.EventStream(
        eventStream.query(),
        eventStream.maxEvents() != null
            ? eventStream.maxEvents()
            : TenantConfiguration.EventStream.DEFAULT_MAX_EVENTS);
  }

  /**
   * Maps the tenant's keyword-search settings (FR-SRCH-01, feature 035; FR-SRCH-02, feature 054) to
   * the web adapter's type: the query template that runs the data source's own full-text index, the
   * maximum number of results per search, the data sources a cross-source search merges, and the
   * bound on the merged hits; the shipped defaults when the tenant configures none. An invalid
   * bound fails the boot here, at the mapping, like an invalid hierarchy setting. When the tenant
   * names sources but no merged bound, the merged bound defaults to the tenant's own {@code
   * maxResults}, so the ceiling preserves the single-source behaviour.
   */
  private static TenantConfiguration.SearchSettings searchSettingsOf(TenantProperties tenant) {
    TenantProperties.SearchSettingsProperties searchSettings = tenant.searchSettings();
    if (searchSettings == null) {
      return TenantConfiguration.SearchSettings.DEFAULT;
    }
    int maxResults =
        searchSettings.maxResults() != null
            ? searchSettings.maxResults()
            : TenantConfiguration.SearchSettings.DEFAULT_MAX_RESULTS;
    return new TenantConfiguration.SearchSettings(
        searchSettings.queryTemplate(),
        maxResults,
        searchSettings.sources() != null ? searchSettings.sources() : List.of(),
        searchSettings.maxMergedResults() != null ? searchSettings.maxMergedResults() : maxResults);
  }

  /**
   * Maps the tenant's event publishing settings (FR-ES-01, feature 044, phase 1 write side; phase
   * 2, feature 062, ADR 0090) to the web adapter's type; disabled when the tenant configures none,
   * with the shared defaults for the settings it omits. An enabled publishing without an inbox URL
   * fails the boot here, at the mapping, like an invalid layout rule, and so do an invalid maximum
   * number of attempts or a negative backoff.
   */
  private static TenantConfiguration.EventPublishing eventPublishingOf(TenantProperties tenant) {
    TenantProperties.EventPublishingProperties eventPublishing = tenant.eventPublishing();
    if (eventPublishing == null) {
      return TenantConfiguration.EventPublishing.DEFAULT;
    }
    return new TenantConfiguration.EventPublishing(
        Boolean.TRUE.equals(eventPublishing.enabled()),
        eventPublishing.inboxUrl(),
        Boolean.TRUE.equals(eventPublishing.async()),
        eventPublishing.maxAttempts() != null
            ? eventPublishing.maxAttempts()
            : TenantConfiguration.EventPublishing.DEFAULT_MAX_ATTEMPTS,
        eventPublishing.backoffSeconds() != null
            ? eventPublishing.backoffSeconds()
            : TenantConfiguration.EventPublishing.DEFAULT_BACKOFF_SECONDS);
  }

  /**
   * Maps the tenant's background cache-refresh settings (NFR-PERF-02, feature 048, phase 1, ADR
   * 0075; phase 2, feature 056, ADR 0084) to the web adapter's type; disabled when the tenant
   * configures none, with the shared defaults for the settings it omits. An invalid setting (a
   * non-positive time-to-live, a refresh-ahead that is not smaller than the time-to-live, a
   * negative stale bound, a non-positive maximum backoff) fails the boot here, at the mapping, like
   * an invalid layout rule.
   */
  private static TenantConfiguration.CacheRefresh cacheRefreshOf(TenantProperties tenant) {
    TenantProperties.CacheRefreshProperties cacheRefresh = tenant.cacheRefresh();
    if (cacheRefresh == null) {
      return TenantConfiguration.CacheRefresh.DEFAULT;
    }
    return new TenantConfiguration.CacheRefresh(
        Boolean.TRUE.equals(cacheRefresh.enabled()),
        cacheRefresh.ttlSeconds() != null
            ? cacheRefresh.ttlSeconds()
            : TenantConfiguration.CacheRefresh.DEFAULT_TTL_SECONDS,
        cacheRefresh.refreshAheadSeconds() != null
            ? cacheRefresh.refreshAheadSeconds()
            : TenantConfiguration.CacheRefresh.DEFAULT_REFRESH_AHEAD_SECONDS,
        cacheRefresh.maxStaleSeconds() != null
            ? cacheRefresh.maxStaleSeconds()
            : TenantConfiguration.CacheRefresh.DEFAULT_MAX_STALE_SECONDS,
        cacheRefresh.maxBackoffSeconds() != null
            ? cacheRefresh.maxBackoffSeconds()
            : TenantConfiguration.CacheRefresh.DEFAULT_MAX_BACKOFF_SECONDS);
  }

  /**
   * Maps the tenant's federated query editor settings (FR-HTML-08, feature 052, phase 3, ADR 0025;
   * self-hosting option of feature 055, phase 4, ADR 0083) to the web adapter's type; disabled when
   * the tenant configures none, with the pinned default Comunica version when it omits one. An
   * invalid version (not a pinned release number) or an invalid script URL (not an absolute https
   * URL) fails the boot here, at the mapping, like an invalid layout rule.
   */
  private static TenantConfiguration.QueryEditor queryEditorOf(TenantProperties tenant) {
    TenantProperties.QueryEditorProperties queryEditor = tenant.queryEditor();
    if (queryEditor == null) {
      return TenantConfiguration.QueryEditor.DEFAULT;
    }
    return new TenantConfiguration.QueryEditor(
        Boolean.TRUE.equals(queryEditor.enabled()),
        queryEditor.comunicaVersion(),
        queryEditor.scriptUrl());
  }

  /**
   * Maps the tenant's withdrawn-status settings (FR-URI-09, feature 060, phase 2, ADR 0088) to the
   * web adapter's type; the shipped defaults ({@code owl:deprecated}, {@code adms:status}, {@code
   * prov:invalidatedAtTime} and {@code dct:isReplacedBy}) when the tenant configures none, so a
   * description that carries a status triple shows the status banner and a page without one renders
   * byte-identical to before feature 060. An empty {@code status-predicates} list disables the
   * banner; a prefixed name whose prefix is not in the tenant's prefix map matches nothing (a
   * misconfiguration the page must not fail on, as with the image properties of FR-HTML-14), so a
   * tenant without a prefix map lists full IRIs.
   */
  private static TenantConfiguration.WithdrawnStatus withdrawnStatusOf(TenantProperties tenant) {
    TenantProperties.WithdrawnStatusProperties withdrawnStatus = tenant.withdrawnStatus();
    if (withdrawnStatus == null) {
      return TenantConfiguration.WithdrawnStatus.DEFAULT;
    }
    return new TenantConfiguration.WithdrawnStatus(
        withdrawnStatus.statusPredicates(), withdrawnStatus.successorPredicate());
  }

  /**
   * The refresh settings of the tenants that enable {@code cache-refresh}, by tenant id (feature
   * 048, ADR 0075); empty when no tenant enables it, in which case the background refresher is
   * inert.
   */
  private Map<String, TenantConfiguration.CacheRefresh> enabledCacheRefreshSettings() {
    Map<String, TenantConfiguration.CacheRefresh> settings = new HashMap<>();
    properties
        .tenants()
        .forEach(
            (tenantName, tenant) -> {
              TenantConfiguration.CacheRefresh cacheRefresh = cacheRefreshOf(tenant);
              if (cacheRefresh.enabled()) {
                settings.put(tenantName, cacheRefresh);
              }
            });
    return settings;
  }

  private static Map<String, EndpointProperties> endpointsOf(TenantProperties tenant) {
    return tenant.endpoints() == null || tenant.endpoints().isEmpty()
        ? Map.of(
            "id", ConfigurationValidator.DEFAULT_REDIRECT,
            "doc", ConfigurationValidator.DEFAULT_DOCUMENT,
            "sparql", ConfigurationValidator.DEFAULT_SPARQL,
            "page", ConfigurationValidator.DEFAULT_PAGE)
        : tenant.endpoints();
  }

  /**
   * The endpoint's resource-URI resolver (ADR 0121, feature 093); absent means path-template. The
   * validator refuses unknown names at start-up, so the valueOf here cannot fail on a validated
   * configuration.
   */
  private static EndpointConfiguration.Resolver resolverOf(EndpointProperties endpoint) {
    return endpoint.resolver() == null
        ? EndpointConfiguration.Resolver.PATH_TEMPLATE
        : EndpointConfiguration.Resolver.valueOf(
            endpoint.resolver().trim().toUpperCase(java.util.Locale.ROOT).replace('-', '_'));
  }

  private static EndpointConfiguration toEndpointConfiguration(EndpointProperties endpoint) {
    // ADR 0032, decision 4: an endpoint without profiles serves "default"; with one profile that
    // one is the default; with several, default-profile is required (the validator refuses the
    // configuration otherwise).
    java.util.List<String> profiles =
        endpoint.profiles() == null
            ? java.util.List.of()
            : List.copyOf(endpoint.profiles().keySet());
    String defaultProfile;
    if (profiles.isEmpty()) {
      defaultProfile = "default";
    } else if (profiles.size() == 1) {
      defaultProfile = profiles.get(0);
    } else {
      defaultProfile = endpoint.defaultProfile();
    }
    return new EndpointConfiguration(
        EndpointConfiguration.Kind.valueOf(endpoint.kind().name()),
        endpoint.path(),
        endpoint.location(),
        endpoint.status() != null ? endpoint.status() : 303,
        endpoint.resource(),
        profiles,
        defaultProfile,
        endpoint.dataSource(),
        endpoint.query(),
        endpoint.describes() != null ? endpoint.describes() : "resource",
        filterSortOf(endpoint),
        resolverOf(endpoint),
        endpoint.accept(),
        endpoint.dataSourcesPerLevel());
  }

  /**
   * Maps the optional {@code filter-sort} group of a query collection endpoint (FR-EP-06, feature
   * 087, ADR 0115; feature 098, ADR 0126) to the web adapter's type; {@code null} when the endpoint
   * configures none. The validator has already refused the group on any endpoint that is not a
   * query collection, so the mapping here is a plain translation.
   */
  private static be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration
          .FilterSortConfiguration
      filterSortOf(EndpointProperties endpoint) {
    be.vlaanderen.omgeving.spiegel.config.FilterSortProperties filterSort = endpoint.filterSort();
    if (filterSort == null) {
      return null;
    }
    Map<String, be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterConfiguration>
        filters = new HashMap<>();
    filterSort
        .filters()
        .forEach(
            (name, filter) ->
                filters.put(
                    name,
                    new be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration
                        .FilterConfiguration(
                        filter.variable(), filter.datatype(), filter.label())));
    Map<String, be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.SortConfiguration>
        sorts = new HashMap<>();
    filterSort
        .sorts()
        .forEach(
            (name, sort) ->
                sorts.put(
                    name,
                    new be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration
                        .SortConfiguration(sort.variable(), sort.direction(), sort.label())));
    return new be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterSortConfiguration(
        filters, sorts, filterSort.defaultSort(), filterSort.searchEnabled());
  }

  @Bean
  GetResourceUseCase getResourceUseCase(
      ResourceRepository resourceRepository,
      DescriptionCeiling descriptionCeiling,
      EventPublisher eventPublisher) {
    return new GetResourceService(resourceRepository, descriptionCeiling, eventPublisher);
  }

  /**
   * The event publisher of this deployment (FR-ES-01, feature 044, phase 1 write side; phase 2,
   * feature 062, ADR 0090): every tenant whose {@code event-publishing} is enabled with an {@code
   * inbox-url} gets an {@link HttpEventPublisher} that POSTs the detected moves and removals to
   * that inbox — wrapped in an {@link AsyncEventPublisher} when the tenant enables {@code async},
   * which queues the events on a single-threaded background executor (so the request thread never
   * waits for the inbox and one tenant's events are delivered in order) and retries a failed
   * delivery up to {@code max-attempts} times with {@code backoff-seconds} between attempts,
   * dropping and metering the event after the last attempt. Every other tenant publishes nothing.
   * The tenant id of the event selects the publisher, so one tenant's inbox never receives another
   * tenant's events. The router closes the asynchronous publishers when the deployment stops;
   * events still queued then may be lost.
   */
  @Bean
  EventPublisher eventPublisher(ObjectProvider<MeterRegistry> meterRegistry) {
    MeterRegistry registry = meterRegistry.getIfAvailable();
    Map<String, EventPublisher> publishers = new HashMap<>();
    properties
        .tenants()
        .forEach(
            (tenantName, tenant) -> {
              TenantConfiguration.EventPublishing eventPublishing = eventPublishingOf(tenant);
              if (eventPublishing.enabled() && eventPublishing.inboxUrl() != null) {
                HttpEventPublisher http = new HttpEventPublisher(eventPublishing.inboxUrl());
                if (eventPublishing.async()) {
                  publishers.put(
                      tenantName,
                      new AsyncEventPublisher(
                          http,
                          newEventExecutor(tenantName),
                          eventPublishing.maxAttempts(),
                          eventPublishing.backoffSeconds(),
                          registry));
                } else {
                  publishers.put(tenantName, http);
                }
              }
            });
    return new RoutingEventPublisher(publishers, new NoOpEventPublisher());
  }

  /**
   * The single-threaded daemon executor that delivers one asynchronous tenant's events in the order
   * they were detected (feature 062); daemon, so it never keeps the JVM alive.
   */
  private static ExecutorService newEventExecutor(String tenantName) {
    return Executors.newSingleThreadExecutor(
        runnable -> {
          Thread thread = new Thread(runnable, "spiegel-event-publisher-" + tenantName);
          thread.setDaemon(true);
          return thread;
        });
  }

  /**
   * The identity of this deployment: a random id per boot (ADR 0020, decision 3). It bounds the
   * in-memory description cache to this boot and is the per-boot data version of every entity tag,
   * so a restart never serves another version's descriptions or tags.
   */
  @Bean
  DeploymentInfo deploymentInfo() {
    return new DeploymentInfo(UUID.randomUUID().toString());
  }

  /**
   * The description cache of this deployment (ADR 0020): in memory, keyed by tenant, endpoint,
   * resource, profile and access level, holding descriptions (graphs), never their serialisation.
   */
  @Bean
  DescriptionCache descriptionCache(DeploymentInfo deploymentInfo) {
    return new InMemoryDescriptionCache(deploymentInfo.bootId());
  }

  /**
   * The background refresher of the description cache (NFR-PERF-02, feature 048, phase 1, ADR 0075;
   * phase 4, feature 069, ADR 0097), wired next to the cache bean. It reloads the cached
   * descriptions of every tenant that enables {@code cache-refresh} before their time-to-live ends,
   * so a request never waits for the store, and serves a stale entry for at most {@code
   * max-stale-seconds} after a failed reload. Since phase 4 the due entries of a round reload on a
   * bounded pool of daemon workers, most urgent first, so one slow store no longer delays every
   * other entry; the data-source timeout stays the bound on a slow reload. The parallelism of that
   * worker pool is the deployment-wide {@code spiegel.cache-refresh-parallelism} (feature 071, ADR
   * 0099) — {@link CacheRefresher#DEFAULT_PARALLELISM} when not configured, a module-local default
   * of the bootstrap rather than a tenant setting. The bean is always present so the context stays
   * uniform, but it starts its scheduler only when at least one tenant enables {@code
   * cache-refresh}; without one it is inert and nothing changes.
   */
  @Bean
  CacheRefresher cacheRefresher(
      DescriptionCache descriptionCache, ObjectProvider<MeterRegistry> meterRegistry) {
    int parallelism =
        properties.cacheRefreshParallelism() != null
            ? properties.cacheRefreshParallelism()
            : CacheRefresher.DEFAULT_PARALLELISM;
    CacheRefresher refresher =
        new CacheRefresher(
            descriptionCache,
            enabledCacheRefreshSettings(),
            Clock.systemUTC(),
            meterRegistry.getIfAvailable(),
            parallelism);
    refresher.start();
    return refresher;
  }

  /**
   * Maps the profiles and queries of every configured endpoint to a {@link QueryCatalog} for the
   * SPARQL endpoint adapter (ADR 0032). The key of an endpoint is {@code tenantName:endpointPath};
   * an endpoint without profiles contributes nothing, so the catalog falls back to the shipped
   * default queries for it. A {@code collection} endpoint with its own {@code query} (FR-EP-06,
   * feature 042) contributes that query as the queries of its profile {@code list}, so the paged
   * listing of the query collection runs the configured query instead of the shipped list
   * templates; the configured query wins over a profile {@code list} of the same endpoint.
   */
  @Bean
  QueryCatalog queryCatalog() {
    Map<String, Map<String, List<String>>> catalog = new HashMap<>();
    properties
        .tenants()
        .forEach(
            (tenantName, tenant) ->
                endpointsOf(tenant)
                    .forEach(
                        (endpointName, endpoint) -> {
                          Map<String, List<String>> profiles = new HashMap<>();
                          if (endpoint.profiles() != null && !endpoint.profiles().isEmpty()) {
                            endpoint
                                .profiles()
                                .forEach(
                                    (profileName, profile) ->
                                        profiles.put(profileName, profile.queries()));
                          }
                          if (endpoint.kind() == EndpointProperties.Kind.COLLECTION
                              && endpoint.query() != null
                              && !endpoint.query().isBlank()) {
                            profiles.put(ListQueries.LIST_PROFILE, List.of(endpoint.query()));
                          }
                          if (!profiles.isEmpty()) {
                            catalog.put(tenantName + ":" + endpoint.path(), profiles);
                          }
                        }));
    return new ConfigDrivenQueryCatalog(catalog);
  }

  /**
   * The binding of every configured data source for the web adapter (feature 008, FR-SPARQL-01):
   * the port that runs caller's queries on it, its time-out and the maximum number of results per
   * query (ADR 0011, decision 9).
   */
  @Bean
  Map<String, be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding>
      dataSourceBindings(
          be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore) {
    Map<String, be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding>
        bindings = new HashMap<>();
    properties
        .dataSources()
        .forEach(
            (name, dataSource) -> {
              if ("sparql".equals(dataSource.kind())) {
                bindings.put(
                    name,
                    new be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration
                        .DataSourceBinding(
                        new SparqlQueryPort(
                            dataSource.url(),
                            null,
                            dataSource.levelCredentialKeys(),
                            dataSource.credentialKey(),
                            secretStore),
                        dataSource.timeout(),
                        MAX_QUERY_RESULTS,
                        dataSource.levelCredentialKeys()));
              }
            });
    return bindings;
  }

  /**
   * The keyword-search port of every configured {@code search} endpoint (FR-SRCH-01, feature 035),
   * keyed by {@code tenantName:endpointPath} like the query catalog: a {@link SparqlSearchPort} on
   * the endpoint's data source (the endpoint's own when named, else the tenant's default) with the
   * tenant's search query template. A search endpoint whose data source is not a configured SPARQL
   * data source gets no port; its search page answers that search is unavailable.
   */
  @Bean
  Map<String, SearchPort> searchPorts(
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore) {
    Map<String, SearchPort> ports = new HashMap<>();
    properties
        .tenants()
        .forEach(
            (tenantName, tenant) ->
                endpointsOf(tenant)
                    .forEach(
                        (endpointName, endpoint) -> {
                          if (endpoint.kind() == EndpointProperties.Kind.SEARCH) {
                            String dataSourceName =
                                endpoint.dataSource() != null
                                    ? endpoint.dataSource()
                                    : tenant.defaultDataSource();
                            DataSourceProperties dataSource =
                                dataSourceName != null
                                    ? properties.dataSources().get(dataSourceName)
                                    : null;
                            if (dataSource != null && "sparql".equals(dataSource.kind())) {
                              ports.put(
                                  tenantName + ":" + endpoint.path(),
                                  new SparqlSearchPort(
                                      dataSource.url(),
                                      searchSettingsOf(tenant).queryTemplate(),
                                      null,
                                      dataSource.levelCredentialKeys(),
                                      dataSource.credentialKey(),
                                      secretStore));
                            }
                          }
                        }));
    return ports;
  }

  /**
   * The cross-source search of every configured {@code search} endpoint whose tenant names several
   * data sources (FR-SRCH-02, feature 054, ADR 0082), keyed by {@code tenantName:endpointPath} like
   * the search ports: one {@link CrossSourceSearchService} per endpoint that fans one keyword out
   * to the named sources — each through its own {@link SparqlSearchPort} on that source's URL and
   * credentials, with that source's own time-out and the tenant's per-search result ceiling as its
   * ceiling — and merges the hits, deduplicated by resource IRI, bounded by the tenant's merged
   * maximum. A source that fails or times out is skipped and metered on the counter {@code
   * spiegel.search.source_failures} (tagged by tenant and source) and logged, rather than failing
   * the whole request. A named source that is not a configured SPARQL data source is skipped at
   * boot with a warning. A tenant that names no sources gets no service here, and its search
   * behaves exactly as feature 035 wired it.
   */
  @Bean
  Map<String, CrossSourceSearchService> crossSourceSearchServices(
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore,
      ObjectProvider<MeterRegistry> meterRegistry) {
    MeterRegistry registry = meterRegistry.getIfAvailable();
    Map<String, CrossSourceSearchService> services = new HashMap<>();
    properties
        .tenants()
        .forEach(
            (tenantName, tenant) ->
                endpointsOf(tenant)
                    .forEach(
                        (endpointName, endpoint) -> {
                          if (endpoint.kind() == EndpointProperties.Kind.SEARCH) {
                            TenantConfiguration.SearchSettings settings = searchSettingsOf(tenant);
                            if (!settings.sources().isEmpty()) {
                              List<CrossSourceSearchService.Source> sources = new ArrayList<>();
                              settings
                                  .sources()
                                  .forEach(
                                      sourceName -> {
                                        DataSourceProperties dataSource =
                                            properties.dataSources().get(sourceName);
                                        if (dataSource != null
                                            && "sparql".equals(dataSource.kind())) {
                                          sources.add(
                                              new CrossSourceSearchService.Source(
                                                  sourceName,
                                                  new SparqlSearchPort(
                                                      dataSource.url(),
                                                      settings.queryTemplate(),
                                                      null,
                                                      dataSource.levelCredentialKeys(),
                                                      dataSource.credentialKey(),
                                                      secretStore),
                                                  dataSource.timeout(),
                                                  settings.maxResults()));
                                        } else {
                                          log.warn(
                                              "Cross-source search of tenant {} skips source {}:"
                                                  + " not a configured SPARQL data source",
                                              tenantName,
                                              sourceName);
                                        }
                                      });
                              services.put(
                                  tenantName + ":" + endpoint.path(),
                                  new CrossSourceSearchService(
                                      sources,
                                      settings.maxMergedResults(),
                                      (sourceName, failure) -> {
                                        log.warn(
                                            "Cross-source search of tenant {} skips failed source"
                                                + " {}: {}",
                                            tenantName,
                                            sourceName,
                                            failure.getMessage());
                                        if (registry != null) {
                                          registry
                                              .counter(
                                                  SEARCH_SOURCE_FAILURES_METER,
                                                  "tenant",
                                                  tenantName,
                                                  "source",
                                                  sourceName)
                                              .increment();
                                        }
                                      }));
                            }
                          }
                        }));
    return services;
  }

  /**
   * The platform's secret store (ADR 0028, decision 6): resolves a credential key to a {@code
   * username:password} secret from the environment ({@code SPIEGEL_SECRET_<KEY>}). Used for the
   * per-access-level read-only credentials of a data source (FR-AC-03).
   */
  @Bean
  be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore() {
    return key -> {
      String envName =
          "SPIEGEL_SECRET_"
              + key.trim().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
      return java.util.Optional.ofNullable(System.getenv(envName));
    };
  }

  /**
   * The routing repository of this deployment (ADR 0029, decisions 2 to 5; feature 073, ADR 0101):
   * one repository per configured data source — not only for the tenant's default — built with the
   * same per-kind construction as before ({@link #repositoryOf}), and one route per {@code
   * document} and {@code collection} endpoint to the repository of the data source the endpoint
   * names, with the tenant's {@code default-data-source} as fallback. The router is the only {@code
   * ResourceRepository} bean, so the core keeps one repository, and a tenant with only a default
   * source behaves exactly as before: every one of its endpoints routes to that source's
   * repository.
   *
   * <p>An endpoint that refers to no repository fails the boot here with a clear message (ADR 0029,
   * decision 5): a {@code document} or {@code collection} endpoint that names no data source while
   * the tenant has no default, or that names one that is not configured. The validator refuses the
   * same references for every endpoint kind (AC-5.7); this check fails the boot even when the
   * configuration is mapped without the validator.
   */
  @Bean
  ResourceRepository resourceRepository(
      QueryCatalog queryCatalog,
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore,
      ObjectProvider<MeterRegistry> meterRegistry) {
    MeterRegistry registry = meterRegistry.getIfAvailable();
    Map<String, DataSourceProperties> dataSources =
        properties.dataSources() != null ? properties.dataSources() : Map.of();
    Map<String, ResourceRepository> byDataSource = new HashMap<>();
    dataSources.forEach(
        (name, dataSource) ->
            byDataSource.put(name, repositoryOf(dataSource, queryCatalog, secretStore, registry)));
    Map<String, RoutingResourceRepository.RouteTargets> byRoute = new HashMap<>();
    Map<String, TenantProperties> tenants =
        properties.tenants() != null ? properties.tenants() : Map.of();
    tenants.forEach(
        (tenantName, tenant) ->
            endpointsOf(tenant)
                .forEach(
                    (endpointName, endpoint) -> {
                      if (endpoint.kind() != EndpointProperties.Kind.DOCUMENT
                          && endpoint.kind() != EndpointProperties.Kind.COLLECTION) {
                        // Only the document and collection handlers fetch descriptions through the
                        // use case, so only their endpoints route through this repository.
                        return;
                      }
                      String dataSourceName =
                          endpoint.dataSource() != null
                              ? endpoint.dataSource()
                              : tenant.defaultDataSource();
                      ResourceRepository repository =
                          dataSourceName != null ? byDataSource.get(dataSourceName) : null;
                      if (repository == null) {
                        String reason =
                            dataSourceName == null
                                ? "it names no data source and the tenant has no default-data-source"
                                : "data source '"
                                    + dataSourceName
                                    + "' is not a configured data source";
                        throw new InvalidConfigurationException(
                            List.of(
                                "tenant '"
                                    + tenantName
                                    + "': endpoint '"
                                    + endpointName
                                    + "' ("
                                    + endpoint.kind()
                                    + ") refers to no repository: "
                                    + reason
                                    + " (ADR 0029, decision 5)"));
                      }
                      // ADR 0116, work item B, option 2: the endpoint may route each access level
                      // to its own data source. The level keys are normalized to the upper-case
                      // level name the router selects with; an unconfigured source fails the boot
                      // like an unconfigured default does.
                      Map<String, ResourceRepository> byLevel = new HashMap<>();
                      endpoint
                          .dataSourcesPerLevel()
                          .forEach(
                              (level, sourceName) -> {
                                ResourceRepository levelRepository =
                                    sourceName != null ? byDataSource.get(sourceName) : null;
                                if (levelRepository == null) {
                                  throw new InvalidConfigurationException(
                                      List.of(
                                          "tenant '"
                                              + tenantName
                                              + "': endpoint '"
                                              + endpointName
                                              + "' ("
                                              + endpoint.kind()
                                              + ") refers to no repository: data source '"
                                              + sourceName
                                              + "' of access level '"
                                              + level
                                              + "' is not a configured data source (ADR 0029,"
                                              + " decision 5; ADR 0116, work item B)"));
                                }
                                byLevel.put(
                                    RoutingResourceRepository.RouteTargets.normalize(level),
                                    levelRepository);
                              });
                      byRoute.put(
                          tenantName + ":" + endpoint.path(),
                          new RoutingResourceRepository.RouteTargets(repository, byLevel));
                    }));
    return RoutingResourceRepository.withTargets(byRoute);
  }

  /**
   * Builds the repository of one configured data source, switching on its kind exactly as the
   * single-repository wiring did before feature 073: {@code csv}, {@code json}, {@code postgresql},
   * {@code trino} and {@code xml} to their own adapters, every other kind — {@code sparql} in
   * particular — to the SPARQL endpoint repository. The operator settings of feature 071 (ADR 0099)
   * apply per source, exactly as they did for the default source. The verified emission-order flag
   * is passed only to the SPARQL repository; other repository kinds never receive it.
   * Package-private so the wiring tests can pin the per-kind construction directly.
   */
  static ResourceRepository repositoryOf(
      DataSourceProperties dataSource,
      QueryCatalog queryCatalog,
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore,
      MeterRegistry meterRegistry) {
    if ("csv".equals(dataSource.kind())) {
      return csvRepository(dataSource);
    }
    if ("json".equals(dataSource.kind())) {
      return jsonRepository(dataSource);
    }
    if ("postgresql".equals(dataSource.kind())) {
      return postgresqlRepository(dataSource, secretStore, meterRegistry);
    }
    if ("trino".equals(dataSource.kind())) {
      return trinoRepository(dataSource, secretStore, meterRegistry);
    }
    if ("xml".equals(dataSource.kind())) {
      return xmlRepository(dataSource);
    }
    return new SparqlEndpointRepository(
        dataSource.url(),
        null,
        queryCatalog,
        dataSource.timeout(),
        dataSource.levelCredentialKeys(),
        dataSource.credentialKey(),
        secretStore,
        Boolean.TRUE.equals(dataSource.emissionOrder()));
  }

  /**
   * Maps the YAML mapping of a {@code csv} data source (feature 043, FR-DS-02) to the CSV adapter's
   * own configuration type (ADR 0028, decision 4) and builds its repository. The file is read into
   * memory here, at boot: a missing or unreadable file fails the boot. When {@code reload-seconds}
   * is set (feature 050), the repository re-reads the file when its modification time changed. The
   * in-memory row threshold is the configured {@code csv-max-in-memory-rows} (feature 071, ADR
   * 0099) or the adapter's documented default {@link CsvTable#DEFAULT_MAX_IN_MEMORY_ROWS}; a
   * negative value fails the boot here, at the mapping.
   */
  private static CsvResourceRepository csvRepository(DataSourceProperties dataSource) {
    DataSourceProperties.CsvMapping mapping = dataSource.mapping();
    String subjectTemplate = mapping != null ? mapping.subjectTemplate() : null;
    List<CsvColumnMapping> columns =
        mapping == null
            ? List.of()
            : mapping.columns().stream()
                .map(
                    column ->
                        new CsvColumnMapping(
                            column.column(),
                            column.predicate(),
                            column.datatype(),
                            column.language(),
                            column.iri()))
                .toList();
    int maxInMemoryRows =
        dataSource.csvMaxInMemoryRows() != null
            ? dataSource.csvMaxInMemoryRows()
            : CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS;
    return new CsvResourceRepository(
        dataSource.url(), subjectTemplate, columns, dataSource.reloadSeconds(), maxInMemoryRows);
  }

  /**
   * Maps the YAML mapping of a {@code json} data source (feature 045, FR-DS-02) to the JSON
   * adapter's own configuration type (ADR 0028, decision 4) and builds its repository. The file is
   * read into memory here, at boot: a missing or unreadable file, or a rows pointer that does not
   * point to an array, fails the boot. When {@code reload-seconds} is set (feature 050), the
   * repository re-reads the file when its modification time changed. The stream threshold is the
   * configured {@code json-stream-threshold-bytes} (feature 071, ADR 0099); without one the
   * settings resolve exactly as before feature 071 — system property, environment variable,
   * documented default. A negative threshold fails the boot here, at the mapping.
   */
  private static JsonResourceRepository jsonRepository(DataSourceProperties dataSource) {
    DataSourceProperties.JsonMapping mapping = dataSource.jsonMapping();
    String rowsPointer = mapping != null ? mapping.rowsPointer() : null;
    String subjectTemplate = mapping != null ? mapping.subjectTemplate() : null;
    List<JsonPointerMapping> pointers =
        mapping == null
            ? List.of()
            : mapping.mappings().stream()
                .map(
                    pointer ->
                        new JsonPointerMapping(
                            pointer.pointer(),
                            pointer.predicate(),
                            pointer.datatype(),
                            pointer.language(),
                            pointer.iri()))
                .toList();
    JsonReaderSettings settings =
        dataSource.jsonStreamThresholdBytes() != null
            ? new JsonReaderSettings(dataSource.jsonStreamThresholdBytes())
            : JsonReaderSettings.resolve();
    return new JsonResourceRepository(
        dataSource.url(),
        rowsPointer,
        subjectTemplate,
        pointers,
        dataSource.reloadSeconds(),
        settings);
  }

  /**
   * Maps the YAML mapping of a {@code postgresql} data source (feature 046, FR-DS-02, phase 1) to
   * the PostgreSQL adapter's own configuration types (ADR 0028, decision 4) and builds its
   * repository. The mapping is validated against the database here, at boot: an unreachable
   * database or an unknown table or column fails the boot. The pool settings are the configured
   * {@code postgresql-pool} group (feature 071, ADR 0099) mapped onto the adapter's {@link
   * PostgresqlPoolOptions} — the documented defaults for every setting the group omits — and the
   * pool meters its usage on the actuator's meter registry when one is present (feature 071, ADR
   * 0099); without a registry nothing is metered and the repository behaves exactly as before. An
   * invalid pool setting fails the boot here, at the mapping, like an invalid layout rule.
   */
  private static PostgresqlResourceRepository postgresqlRepository(
      DataSourceProperties dataSource,
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore,
      MeterRegistry meterRegistry) {
    DataSourceProperties.PostgresqlMapping mapping = dataSource.postgresqlMapping();
    String table = mapping != null ? mapping.table() : null;
    String subjectTemplate = mapping != null ? mapping.subjectTemplate() : null;
    List<PostgresqlColumnMapping> columns =
        mapping == null
            ? List.of()
            : mapping.columns().stream()
                .map(
                    column ->
                        new PostgresqlColumnMapping(
                            column.column(),
                            column.predicate(),
                            column.datatype(),
                            column.language(),
                            column.iri()))
                .toList();
    return new PostgresqlResourceRepository(
        dataSource.url() != null ? dataSource.url().toString() : null,
        new PostgresqlMapping(table, subjectTemplate, columns),
        dataSource.credentialKey(),
        secretStore,
        postgresqlPoolOptionsOf(dataSource),
        meterRegistry);
  }

  /**
   * Maps the {@code postgresql-pool} group of a data source to the adapter's {@link
   * PostgresqlPoolOptions} (feature 071, ADR 0099): the documented defaults when the group is
   * absent, the configured values with the defaults for every setting it omits when it is present.
   * An invalid value (a max size below 1, a non-positive time-out) fails the boot here, at the
   * mapping, like an invalid layout rule. Package-private so the mapping tests can pin it directly.
   */
  static PostgresqlPoolOptions postgresqlPoolOptionsOf(DataSourceProperties dataSource) {
    DataSourceProperties.PostgresqlPoolProperties pool = dataSource.postgresqlPool();
    if (pool == null) {
      return PostgresqlPoolOptions.defaults();
    }
    PostgresqlPoolOptions defaults = PostgresqlPoolOptions.defaults();
    return new PostgresqlPoolOptions(
        pool.maxSize() != null ? pool.maxSize() : defaults.maxSize(),
        pool.borrowTimeout() != null ? pool.borrowTimeout() : defaults.borrowTimeout(),
        pool.validationTimeout() != null ? pool.validationTimeout() : defaults.validationTimeout(),
        pool.idleTimeout() != null ? pool.idleTimeout() : defaults.idleTimeout(),
        pool.maxLifetime() != null ? pool.maxLifetime() : defaults.maxLifetime());
  }

  /**
   * Maps the YAML mapping of a {@code trino} data source (feature 049, FR-DS-02, phase 1) to the
   * Trino adapter's own configuration types (ADR 0028, decision 4) and builds its repository. The
   * mapping is validated against the database here, at boot: an unreachable database or an unknown
   * table or column fails the boot. The pool settings are the configured {@code trino-pool} group
   * (feature 071, ADR 0099) mapped onto the adapter's {@link TrinoPoolConfig} — the documented
   * defaults for every setting the group omits — and the pool meters its usage on the actuator's
   * meter registry when one is present (feature 071, ADR 0099); without a registry nothing is
   * metered and the repository behaves exactly as before. An invalid pool setting fails the boot
   * here, at the mapping, like an invalid layout rule.
   */
  private static TrinoResourceRepository trinoRepository(
      DataSourceProperties dataSource,
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore,
      MeterRegistry meterRegistry) {
    DataSourceProperties.TrinoMapping mapping = dataSource.trinoMapping();
    String table = mapping != null ? mapping.table() : null;
    String subjectTemplate = mapping != null ? mapping.subjectTemplate() : null;
    List<TrinoColumnMapping> columns =
        mapping == null
            ? List.of()
            : mapping.columns().stream()
                .map(
                    column ->
                        new TrinoColumnMapping(
                            column.column(),
                            column.predicate(),
                            column.datatype(),
                            column.language(),
                            column.iri()))
                .toList();
    List<TrinoIdColumnCast> idColumnCasts =
        mapping == null || mapping.idColumnCasts() == null
            ? List.of()
            : mapping.idColumnCasts().stream()
                .map(cast -> new TrinoIdColumnCast(cast.column(), cast.type()))
                .toList();
    return new TrinoResourceRepository(
        dataSource.url() != null ? dataSource.url().toString() : null,
        new TrinoMapping(table, subjectTemplate, columns, idColumnCasts),
        dataSource.credentialKey(),
        secretStore,
        trinoPoolConfigOf(dataSource),
        meterRegistry);
  }

  /**
   * Maps the {@code trino-pool} group of a data source to the adapter's {@link TrinoPoolConfig}
   * (feature 071, ADR 0099): the documented defaults when the group is absent, the configured
   * values with the defaults for every setting it omits when it is present. An invalid value (a
   * pool size below 1, a non-positive time-out) fails the boot here, at the mapping, like an
   * invalid layout rule. Package-private so the mapping tests can pin it directly.
   */
  static TrinoPoolConfig trinoPoolConfigOf(DataSourceProperties dataSource) {
    DataSourceProperties.TrinoPoolProperties pool = dataSource.trinoPool();
    if (pool == null) {
      return TrinoPoolConfig.defaults();
    }
    TrinoPoolConfig defaults = TrinoPoolConfig.defaults();
    return new TrinoPoolConfig(
        pool.maximumPoolSize() != null ? pool.maximumPoolSize() : defaults.maximumPoolSize(),
        pool.borrowTimeout() != null ? pool.borrowTimeout() : defaults.borrowTimeout(),
        pool.idleTimeout() != null ? pool.idleTimeout() : defaults.idleTimeout(),
        pool.maxLifetime() != null ? pool.maxLifetime() : defaults.maxLifetime(),
        pool.testOnBorrow() != null ? pool.testOnBorrow() : defaults.testOnBorrow(),
        pool.validationTimeout() != null ? pool.validationTimeout() : defaults.validationTimeout());
  }

  /**
   * Maps the YAML mapping of an {@code xml} data source (feature 057, FR-DS-02, phase 1; feature
   * 080, phase 2) to the XML adapter's own configuration type (ADR 0028, decision 4) and builds its
   * repository. The file is read into memory here, at boot: a missing or unreadable file, an
   * invalid XPath or a rows XPath that selects no record elements fails the boot. When {@code
   * reload-seconds} is set, the repository re-reads the file when its modification time changed,
   * like the csv and json sources. The in-memory record threshold is the configured {@code
   * xml-mapping.max-in-memory-rows} (feature 080, ADR 0108) or the adapter's documented default
   * {@link XmlTable#DEFAULT_MAX_IN_MEMORY_ROWS}; a negative value fails the boot here, at the
   * mapping. An XPath mapping with {@code iri: true} publishes its value as an IRI resource instead
   * of a literal.
   */
  private static XmlResourceRepository xmlRepository(DataSourceProperties dataSource) {
    DataSourceProperties.XmlMapping mapping = dataSource.xmlMapping();
    String rowsXpath = mapping != null ? mapping.rowsXpath() : null;
    String subjectTemplate = mapping != null ? mapping.subjectTemplate() : null;
    List<XmlXPathMapping> xpaths =
        mapping == null
            ? List.of()
            : mapping.mappings().stream()
                .map(
                    xpath ->
                        new XmlXPathMapping(
                            xpath.xpath(),
                            xpath.predicate(),
                            xpath.datatype(),
                            xpath.language(),
                            xpath.iri()))
                .toList();
    int maxInMemoryRows =
        mapping != null && mapping.maxInMemoryRows() != null
            ? mapping.maxInMemoryRows()
            : XmlTable.DEFAULT_MAX_IN_MEMORY_ROWS;
    return new XmlResourceRepository(
        dataSource.url(),
        rowsXpath,
        subjectTemplate,
        xpaths,
        dataSource.reloadSeconds(),
        maxInMemoryRows);
  }

  /**
   * The health indicator that checks every configured data source (NFR-OPS-04), exposed by the
   * actuator at {@code /admin/health} together with the liveness and readiness probes.
   */
  @Bean
  DataSourceHealthIndicator dataSourceHealthIndicator(
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore) {
    return new DataSourceHealthIndicator(properties, secretStore);
  }
}
