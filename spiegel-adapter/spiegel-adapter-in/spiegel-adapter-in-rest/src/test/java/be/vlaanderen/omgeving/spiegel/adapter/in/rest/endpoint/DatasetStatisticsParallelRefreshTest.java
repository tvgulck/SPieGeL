package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.vocabulary.VOID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of the background refresh of the derived dataset statistics running through the bounded,
 * deadline-prioritised worker pool (FR-HTML-15, feature 016; refresh since feature 056, ADR 0084;
 * parallel since feature 077, NFR-PERF-02 phase 5, ADR 0105). The statistics are this cache's
 * single cached value, so a round has at most one due reload and the bound and the order apply
 * trivially; these tests pin that the round runs its reload on the worker pool, that a round after
 * {@code close()} degrades to a serial reload instead of failing, and that an escaping {@code
 * Error} is logged and never suppresses the next rounds. The pre-existing behaviour —
 * refresh-ahead, stale-if-error, drop, the inert refresh of a deployment without {@code
 * cache-refresh} — is pinned by {@link DatasetStatisticsRefreshTest}, which stays green unchanged.
 * Every test runs on a manual clock, so no test waits.
 */
class DatasetStatisticsParallelRefreshTest {

  private static final String DATASET_URI = "https://data.example.org/.well-known/void";

  /** The worker-thread name prefix of the statistics refresh pool (ADR 0105). */
  private static final String WORKER_PREFIX = "spiegel-dataset-statistics-refresh-worker-";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh ENABLED =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

  private final MutableClock clock = new MutableClock();
  private final List<DatasetStatistics> statistics = new ArrayList<>();

  @AfterEach
  void closeStatistics() {
    statistics.forEach(DatasetStatistics::close);
  }

  private DatasetStatistics statistics(
      QueryPort store, TenantConfiguration.CacheRefresh cacheRefresh) {
    DatasetStatistics stats =
        new DatasetStatistics(
            tenant(cacheRefresh),
            new DataSourceBinding(store, Duration.ofSeconds(10), 1000),
            clock);
    statistics.add(stats);
    return stats;
  }

  /**
   * A tenant with only its base, host, default data source and the given cache-refresh settings.
   */
  private static TenantConfiguration tenant(TenantConfiguration.CacheRefresh cacheRefresh) {
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        "data.example.org",
        null,
        List.of(),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of(),
        null,
        "store",
        Map.of(),
        List.of("nl"),
        List.of(),
        List.of(),
        List.of(),
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        cacheRefresh,
        null,
        null,
        null);
  }

  /** The answer of one of the three statistics queries of the stubs. */
  private static QueryResult statisticsRow(String query, String triples) {
    SimpleRDF rdf = new SimpleRDF();
    if (query.contains("COUNT(*)") && !query.contains("?class") && !query.contains("?property")) {
      return QueryResult.select(List.of(Map.of("count", rdf.createLiteral(triples))));
    }
    if (query.contains("?class")) {
      Map<String, RDFTerm> row = new LinkedHashMap<>();
      row.put("class", rdf.createIRI("https://data.example.org/ns/co#Organisatie"));
      row.put("count", rdf.createLiteral("42"));
      return QueryResult.select(List.of(row));
    }
    Map<String, RDFTerm> row = new LinkedHashMap<>();
    row.put("property", rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"));
    row.put("count", rdf.createLiteral("500"));
    return QueryResult.select(List.of(row));
  }

  private static Model model() {
    return ModelFactory.createDefaultModel();
  }

  /**
   * The lexical form of the {@code void:triples} value of the model, or {@code null} when absent.
   */
  private static String triplesOf(Model model) {
    java.util.Iterator<RDFNode> values =
        model.listObjectsOfProperty(model.createProperty(VOID.getURI(), "triples"));
    return values.hasNext() ? values.next().asLiteral().getLexicalForm() : null;
  }

  @Test
  void theRefreshRoundRunsOnTheBoundedWorkerPool() {
    AtomicInteger calls = new AtomicInteger();
    AtomicBoolean refreshing = new AtomicBoolean();
    List<String> threads = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          threads.add(Thread.currentThread().getName());
          return statisticsRow(query, refreshing.get() ? "9999" : "1234");
        };
    DatasetStatistics stats = statistics(store, ENABLED);
    // The first request computes the statistics on the calling thread and caches them.
    Model first = model();
    stats.addTo(first, DATASET_URI);
    assertThat(triplesOf(first)).isEqualTo("1234");
    assertThat(calls.get()).isEqualTo(3);
    String callingThread = Thread.currentThread().getName();
    assertThat(threads.subList(0, 3)).allSatisfy(name -> assertThat(name).isEqualTo(callingThread));

    refreshing.set(true);
    clock.advanceSeconds(50);
    stats.refreshDue();

    assertThat(calls.get()).isEqualTo(6);
    // The three queries of the recomputation ran as one reload on a worker of the bounded pool.
    assertThat(threads.subList(3, 6))
        .allSatisfy(name -> assertThat(name).startsWith(WORKER_PREFIX));
    assertThat(threads.get(3)).isEqualTo(threads.get(4)).isEqualTo(threads.get(5));
    Model second = model();
    stats.addTo(second, DATASET_URI);
    assertThat(triplesOf(second)).isEqualTo("9999");
  }

  @Test
  void aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing() {
    AtomicInteger calls = new AtomicInteger();
    List<String> threads = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          threads.add(Thread.currentThread().getName());
          return statisticsRow(query, "1234");
        };
    DatasetStatistics stats = statistics(store, ENABLED);
    stats.addTo(model(), DATASET_URI);
    clock.advanceSeconds(50);
    stats.refreshDue();
    assertThat(calls.get()).isEqualTo(6);
    assertThat(threads.get(3)).startsWith(WORKER_PREFIX);

    stats.close();

    // The next window opens at 100 s; a round after the close still reloads, on the calling
    // thread.
    clock.advanceSeconds(50);
    stats.refreshDue();

    assertThat(calls.get()).isEqualTo(9);
    assertThat(threads.subList(6, 9))
        .allSatisfy(name -> assertThat(name).isEqualTo(Thread.currentThread().getName()));
  }

  @Test
  void anErrorEscapingTheReloadIsLoggedAndNeverSuppressesTheNextRounds() {
    AtomicInteger calls = new AtomicInteger();
    AtomicBoolean erroring = new AtomicBoolean();
    AtomicBoolean refreshing = new AtomicBoolean();
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          if (erroring.get()) {
            throw new AssertionError("store error");
          }
          return statisticsRow(query, refreshing.get() ? "7777" : "1234");
        };
    DatasetStatistics stats = statistics(store, ENABLED);
    stats.addTo(model(), DATASET_URI);
    assertThat(calls.get()).isEqualTo(3);

    // The refresh lets an Error escape on the first of the three queries: the round returns
    // normally and the previous statistics are still served.
    erroring.set(true);
    refreshing.set(true);
    clock.advanceSeconds(50);
    stats.refreshDue();
    assertThat(calls.get()).isEqualTo(4);
    Model stale = model();
    stats.addTo(stale, DATASET_URI);
    assertThat(triplesOf(stale)).isEqualTo("1234");
    assertThat(calls.get()).isEqualTo(4);

    // The statistics are still due (the Error marked no failure), so the next round retries and
    // recovers.
    erroring.set(false);
    stats.refreshDue();
    assertThat(calls.get()).isEqualTo(7);
    Model recovered = model();
    stats.addTo(recovered, DATASET_URI);
    assertThat(triplesOf(recovered)).isEqualTo("7777");
  }

  /** A manual clock: time only moves when the test advances it, so no test ever waits. */
  private static final class MutableClock extends Clock {

    private long millis;

    void advanceSeconds(long seconds) {
      millis += seconds * 1000;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return Instant.ofEpochMilli(millis);
    }

    @Override
    public long millis() {
      return millis;
    }
  }
}
