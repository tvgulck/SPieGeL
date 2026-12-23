package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.refresh.ParallelRefreshRunner;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.VOID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The derived statistics of a tenant's dataset (FR-HTML-15 derived structure, FR-META-01): the
 * number of triples and the VoID class and property partitions, queried from the tenant's data
 * source at the public access level, bounded, and cached for the boot (NFR-OPS-03 — deriving them
 * is costly on a large store, so they are computed once, not per request). When the data source
 * fails, the description is served without the derived statistics.
 *
 * <p>Since feature 056 (NFR-PERF-02 phase 2, ADR 0084) the same refresh-ahead mechanism as the
 * description cache (feature 048, ADR 0075) applies to this second per-boot cache: when the tenant
 * enables {@code cache-refresh}, a background round recomputes the statistics when they come within
 * {@code refreshAheadSeconds} of their {@code ttlSeconds} expiry, so a request hits fresh
 * statistics. A failed recomputation keeps serving the previous statistics (stale-if-error) and is
 * not retried within the stale window; after {@code maxStaleSeconds} the statistics are dropped and
 * the description is served without them, as before this feature — the next request then recomputes
 * them synchronously, like any cache miss. Without {@code cache-refresh} nothing changes: the
 * statistics are computed on the first request and live until the end of the boot.
 *
 * <p>Since feature 077 (NFR-PERF-02 phase 5, ADR 0105) the round runs its due reload through the
 * same bounded, deadline-prioritised worker pool as the other web-adapter refreshes ({@link
 * ParallelRefreshRunner}): the statistics are this cache's single cached value, so a round has at
 * most one due reload and the bound and the order apply trivially — the round still returns only
 * when the reload is done, bounded by the data-source timeout exactly as before. The tick, the
 * refresh-ahead window, the stale-if-error bound and the drop are unchanged.
 */
public class DatasetStatistics implements AutoCloseable {

  /** The maximum number of class or property partitions published (FR-HTML-15: bounded). */
  public static final int MAX_PARTITIONS = 100;

  /** The default interval between two refresh rounds (feature 056): one second. */
  public static final long DEFAULT_TICK_SECONDS = 1;

  /** The worker-thread name prefix of the statistics refresh pool (feature 077, ADR 0105). */
  private static final String REFRESH_WORKER_PREFIX = "spiegel-dataset-statistics-refresh-worker-";

  private static final Logger log = LoggerFactory.getLogger(DatasetStatistics.class);

  private static final String TRIPLES_QUERY = "SELECT (COUNT(*) AS ?count) WHERE { ?s ?p ?o }";

  private static final String CLASS_PARTITIONS_QUERY =
      "SELECT ?class (COUNT(DISTINCT ?s) AS ?count) WHERE { ?s a ?class } GROUP BY ?class"
          + " ORDER BY DESC(?count) LIMIT "
          + MAX_PARTITIONS;

  private static final String PROPERTY_PARTITIONS_QUERY =
      "SELECT ?property (COUNT(*) AS ?count) WHERE { ?s ?property ?o } GROUP BY ?property"
          + " ORDER BY DESC(?count) LIMIT "
          + MAX_PARTITIONS;

  private final TenantConfiguration tenant;
  private final DataSourceBinding binding;
  private final Clock clock;
  private final ParallelRefreshRunner refreshRunner;

  /** The derived statistics of this boot; computed once, then served from memory. */
  private volatile Stats stats;

  /**
   * When the cached statistics were stored (feature 056); only meaningful when {@code stats} is.
   */
  private volatile long storedAtMillis;

  /**
   * The first failed background refresh of the current stale episode (feature 056); {@code null}
   * while no refresh has failed.
   */
  private volatile Long failedAtMillis;

  private ScheduledExecutorService scheduler;

  public DatasetStatistics(TenantConfiguration tenant, DataSourceBinding binding) {
    this(tenant, binding, Clock.systemUTC());
  }

  /**
   * Creates the statistics with the given clock (a manual clock in tests, so the background refresh
   * can be tested without waiting), and the default refresh parallelism of {@link
   * ParallelRefreshRunner#DEFAULT_PARALLELISM} due reloads.
   *
   * @param tenant the tenant, for the query policy and the cache-refresh settings
   * @param binding the tenant's data source; {@code null} derives nothing
   * @param clock the clock that times the cached statistics
   */
  public DatasetStatistics(TenantConfiguration tenant, DataSourceBinding binding, Clock clock) {
    this(tenant, binding, clock, ParallelRefreshRunner.DEFAULT_PARALLELISM);
  }

  /**
   * Creates the statistics with the given clock and refresh parallelism (feature 077, ADR 0105: the
   * maximum number of due reloads executed at the same time; {@link
   * ParallelRefreshRunner#DEFAULT_PARALLELISM} in the wiring, so no call site changes).
   *
   * @param tenant the tenant, for the query policy and the cache-refresh settings
   * @param binding the tenant's data source; {@code null} derives nothing
   * @param clock the clock that times the cached statistics
   * @param parallelism the maximum number of due reloads executed at the same time, at least 1
   */
  public DatasetStatistics(
      TenantConfiguration tenant, DataSourceBinding binding, Clock clock, int parallelism) {
    this.tenant = tenant;
    this.binding = binding;
    this.clock = clock;
    this.refreshRunner = new ParallelRefreshRunner(REFRESH_WORKER_PREFIX, parallelism);
  }

  /** A statistics object that derives nothing (no data source bound). */
  public static DatasetStatistics none() {
    return new DatasetStatistics(null, null);
  }

  /** The derived statistics: the triple count and the class and property partitions. */
  private record Stats(
      Long triples, List<Map<String, RDFTerm>> classes, List<Map<String, RDFTerm>> properties) {}

  /**
   * Adds the derived statistics to the dataset description model: {@code void:triples}, and a
   * {@code void:classPartition} and {@code void:propertyPartition} per entry. When the data source
   * fails or is absent, the model is left unchanged.
   */
  public void addTo(Model model, String datasetUri) {
    Stats computed = stats;
    if (computed == null) {
      computed = compute();
      if (computed != null) {
        // A fresh computation starts a new freshness interval and clears a previous refresh
        // failure (feature 056, ADR 0084).
        stats = computed;
        storedAtMillis = clock.millis();
        failedAtMillis = null;
      }
    }
    if (computed == null) {
      return;
    }
    Resource subject = model.createResource(datasetUri);
    Property triples = model.createProperty(VOID.getURI(), "triples");
    Property classPartition = model.createProperty(VOID.getURI(), "classPartition");
    Property propertyPartition = model.createProperty(VOID.getURI(), "propertyPartition");
    Property partitionClass = model.createProperty(VOID.getURI(), "class");
    Property partitionProperty = model.createProperty(VOID.getURI(), "property");
    Property entities = model.createProperty(VOID.getURI(), "entities");
    if (computed.triples() != null) {
      model.add(subject, triples, model.createTypedLiteral(computed.triples()));
    }
    Resource classPartitionType = model.createResource(VOID.getURI() + "ClassPartition");
    for (Map<String, RDFTerm> row : computed.classes()) {
      RDFTerm clazz = row.get("class");
      Long count = countOf(row.get("count"));
      if (clazz == null || count == null) {
        continue;
      }
      Resource partition = model.createResource();
      model.add(partition, RDF.type, classPartitionType);
      model.add(partition, partitionClass, toJenaTerm(model, clazz));
      model.add(partition, entities, model.createTypedLiteral(count));
      model.add(subject, classPartition, partition);
    }
    Resource propertyPartitionType = model.createResource(VOID.getURI() + "PropertyPartition");
    for (Map<String, RDFTerm> row : computed.properties()) {
      RDFTerm property = row.get("property");
      Long count = countOf(row.get("count"));
      if (property == null || count == null) {
        continue;
      }
      Resource partition = model.createResource();
      model.add(partition, RDF.type, propertyPartitionType);
      model.add(partition, partitionProperty, toJenaTerm(model, property));
      model.add(partition, triples, model.createTypedLiteral(count));
      model.add(subject, propertyPartition, partition);
    }
  }

  /** Queries the statistics once; {@code null} when the data source is absent or fails. */
  private Stats compute() {
    if (tenant == null || binding == null) {
      return null;
    }
    try {
      return queryStatistics();
    } catch (Exception e) {
      return null;
    }
  }

  /** Queries the statistics; throws when the data source fails. */
  private Stats queryStatistics() {
    Long triples =
        countOf(
            select(TRIPLES_QUERY).stream().findFirst().map(row -> row.get("count")).orElse(null));
    List<Map<String, RDFTerm>> classes = select(CLASS_PARTITIONS_QUERY);
    List<Map<String, RDFTerm>> properties = select(PROPERTY_PARTITIONS_QUERY);
    return new Stats(triples, classes, properties);
  }

  /**
   * Whether the background refresh runs: a tenant that enables {@code cache-refresh}, with a data
   * source.
   */
  private boolean refreshEnabled() {
    return tenant != null
        && binding != null
        && tenant.cacheRefresh() != null
        && tenant.cacheRefresh().enabled();
  }

  /**
   * Starts the background refresh on a new daemon thread (feature 056, ADR 0084); no-op when the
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
              Thread thread = new Thread(runnable, "spiegel-dataset-statistics-refresh");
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
   * One refresh round (feature 056, ADR 0084; parallel since feature 077, ADR 0105): recomputes the
   * cached statistics when they come within {@code refreshAheadSeconds} of their {@code ttlSeconds}
   * expiry, so a request hits fresh statistics. A failed recomputation keeps serving the previous
   * statistics (stale-if-error) and is not retried within the stale window; after {@code
   * maxStaleSeconds} the statistics are dropped and the description is served without them, as
   * before this feature. Called by the scheduler on each tick; public so a test can invoke it
   * directly with a manual clock, without waiting. Does nothing when the refresh is disabled or no
   * statistics are cached yet (the first request computes them).
   *
   * <p>The policy decisions stay on the calling thread and use the round's single clock reading:
   * the stale statistics whose bound has passed are dropped inline, immediately. The statistics are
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
    if (stats == null) {
      return;
    }
    Long failedAt = failedAtMillis;
    if (failedAt != null) {
      // Stale-if-error: the previous statistics may be served up to maxStaleSeconds after the
      // failed refresh, then they are dropped. No retry within the window.
      if (now >= failedAt + refresh.maxStaleSeconds() * 1000) {
        stats = null;
        failedAtMillis = null;
        log.debug(
            "Dropped the stale dataset statistics of tenant {} after a failed refresh",
            tenant.id());
      }
      return;
    }
    long refreshFrom =
        storedAtMillis + (refresh.ttlSeconds() - refresh.refreshAheadSeconds()) * 1000;
    if (now < refreshFrom) {
      return;
    }
    // Due: prioritised by the statistics' expiry (feature 077, ADR 0105) and reloaded on the
    // bounded worker pool like every web-adapter refresh.
    refreshRunner.runAll(
        List.of(
            new ParallelRefreshRunner.DueReload(
                "statistics",
                storedAtMillis + refresh.ttlSeconds() * 1000,
                () -> reloadStatistics(now, refresh))));
  }

  /** Recomputes the due statistics and stores the fresh result back into the cache. */
  private void reloadStatistics(long now, TenantConfiguration.CacheRefresh refresh) {
    try {
      Stats fresh = queryStatistics();
      stats = fresh;
      storedAtMillis = now;
      log.debug(
          "Background refresh of the dataset statistics of tenant {} stored fresh statistics",
          tenant.id());
    } catch (RuntimeException failure) {
      // Stale-if-error: keep the previous statistics, mark the first failure (the bound does not
      // move) and log; the next request still sees the previous statistics.
      if (failedAtMillis == null) {
        failedAtMillis = now;
      }
      log.warn(
          "Background refresh of the dataset statistics of tenant {} failed; the stale statistics"
              + " may be served for at most {} more seconds: {}",
          tenant.id(),
          refresh.maxStaleSeconds(),
          failure.toString());
    }
  }

  /** One refresh round that never throws: a failing round must not suppress the next ticks. */
  private void refreshDueSafely() {
    try {
      refreshDue();
    } catch (RuntimeException failure) {
      log.warn("Background dataset statistics refresh round failed: {}", failure.toString());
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

  /** Runs one policy-checked SELECT at the public access level, bounded by the binding. */
  private List<Map<String, RDFTerm>> select(String query) {
    QueryPolicy.check(tenant, query);
    QueryResult result =
        binding
            .queryPort()
            .execute(
                UserContext.of("anonymous", Set.of()),
                query,
                binding.timeout(),
                Math.min(MAX_PARTITIONS, binding.maxResults()));
    return result.form() == QueryResult.Form.SELECT ? result.rows() : List.of();
  }

  private static Long countOf(RDFTerm term) {
    if (term instanceof Literal literal) {
      try {
        return Long.parseLong(literal.getLexicalForm());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    return null;
  }

  private static org.apache.jena.rdf.model.RDFNode toJenaTerm(Model model, RDFTerm term) {
    if (term instanceof org.apache.commons.rdf.api.IRI iri) {
      return model.createResource(iri.getIRIString());
    }
    if (term instanceof Literal literal) {
      return literal.getLanguageTag().isPresent()
          ? model.createLiteral(literal.getLexicalForm(), literal.getLanguageTag().get())
          : model.createLiteral(literal.getLexicalForm());
    }
    return model.createResource(term.ntriplesString());
  }
}
