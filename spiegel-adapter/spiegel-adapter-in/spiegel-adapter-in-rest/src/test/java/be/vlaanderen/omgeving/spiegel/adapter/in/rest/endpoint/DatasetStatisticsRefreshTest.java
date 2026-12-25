package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.vocabulary.VOID;
import org.junit.jupiter.api.Test;

/**
 * Tests of the background refresh of the derived dataset statistics (FR-HTML-15, feature 016;
 * refresh since feature 056, NFR-PERF-02 phase 2, ADR 0084): when the tenant enables {@code
 * cache-refresh}, the cached VoID statistics are recomputed ahead of their expiry so a request hits
 * fresh statistics; a failed recomputation keeps serving the previous statistics (stale-if-error)
 * and is dropped after {@code maxStaleSeconds}; without {@code cache-refresh} nothing changes.
 * Every test runs on a manual clock and invokes the refresh directly or through a fake scheduler,
 * so no test waits.
 */
class DatasetStatisticsRefreshTest {

  private static final String DATASET_URI = "https://data.example.org/.well-known/void";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh ENABLED =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

  private final MutableClock clock = new MutableClock();
  private final StubStore store = new StubStore();

  private DatasetStatistics statistics(TenantConfiguration.CacheRefresh cacheRefresh) {
    return new DatasetStatistics(
        tenant(cacheRefresh), new DataSourceBinding(store, Duration.ofSeconds(10), 1000), clock);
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
  void refreshesAheadOfExpiry() {
    DatasetStatistics statistics = statistics(ENABLED);
    Model first = model();
    statistics.addTo(first, DATASET_URI);
    assertThat(triplesOf(first)).isEqualTo("1234");
    assertThat(store.calls.get()).isEqualTo(3);

    // Not yet due: the refresh window opens at storedAt + (ttl - refreshAhead) = 50 s.
    store.triples = "9999";
    clock.advanceSeconds(49);
    statistics.refreshDue();
    assertThat(store.calls.get()).isEqualTo(3);

    // Due at 50 s: the statistics are recomputed ahead of the expiry, so a request hits fresh ones.
    clock.advanceSeconds(1);
    statistics.refreshDue();
    assertThat(store.calls.get()).isEqualTo(6);
    Model second = model();
    statistics.addTo(second, DATASET_URI);
    assertThat(triplesOf(second)).isEqualTo("9999");

    // The successful refresh started a new freshness interval: the next window opens at 100 s.
    clock.advanceSeconds(49);
    statistics.refreshDue();
    assertThat(store.calls.get()).isEqualTo(6);
    clock.advanceSeconds(1);
    statistics.refreshDue();
    assertThat(store.calls.get()).isEqualTo(9);
  }

  @Test
  void keepsServingStaleOnFailureAndDropsAfterMaxStale() {
    DatasetStatistics statistics = statistics(ENABLED);
    statistics.addTo(model(), DATASET_URI);
    assertThat(store.calls.get()).isEqualTo(3);

    // The refresh at 50 s fails — on the first of the three queries — and the previous statistics
    // are still served (stale-if-error).
    store.failing = true;
    clock.advanceSeconds(50);
    statistics.refreshDue();
    assertThat(store.calls.get()).isEqualTo(4);
    Model stale = model();
    statistics.addTo(stale, DATASET_URI);
    assertThat(triplesOf(stale)).isEqualTo("1234");
    assertThat(store.calls.get()).isEqualTo(4);

    // Within the stale window the refresh is not retried.
    clock.advanceSeconds(29);
    statistics.refreshDue();
    assertThat(store.calls.get()).isEqualTo(4);

    // After maxStaleSeconds (30 s after the failure at 50 s) the statistics are dropped and the
    // description is served without them, as before feature 056.
    clock.advanceSeconds(1);
    statistics.refreshDue();
    Model dropped = model();
    statistics.addTo(dropped, DATASET_URI);
    assertThat(triplesOf(dropped)).isNull();
    assertThat(store.calls.get()).isEqualTo(5);

    // When the store recovers, the next request recomputes the statistics and re-caches them.
    store.failing = false;
    store.triples = "7777";
    Model recovered = model();
    statistics.addTo(recovered, DATASET_URI);
    assertThat(triplesOf(recovered)).isEqualTo("7777");
  }

  @Test
  void disabledConfigChangesNothing() {
    DatasetStatistics statistics = statistics(TenantConfiguration.CacheRefresh.DEFAULT);
    Model first = model();
    statistics.addTo(first, DATASET_URI);
    assertThat(triplesOf(first)).isEqualTo("1234");
    assertThat(store.calls.get()).isEqualTo(3);

    // No refresh, ever: the statistics live until the end of the boot, exactly as before feature
    // 056.
    store.triples = "9999";
    clock.advanceSeconds(100_000);
    statistics.refreshDue();
    assertThat(store.calls.get()).isEqualTo(3);
    Model second = model();
    statistics.addTo(second, DATASET_URI);
    assertThat(triplesOf(second)).isEqualTo("1234");

    // start() schedules nothing.
    FakeScheduler scheduler = new FakeScheduler();
    statistics.start(scheduler);
    assertThat(scheduler.command).isNull();
  }

  @Test
  void startSchedulesTheRefreshOnTheGivenScheduler() {
    DatasetStatistics statistics = statistics(ENABLED);
    FakeScheduler scheduler = new FakeScheduler();

    statistics.start(scheduler);
    assertThat(scheduler.command).isNotNull();
    assertThat(scheduler.periodSeconds).isEqualTo(DatasetStatistics.DEFAULT_TICK_SECONDS);

    statistics.close();
    assertThat(scheduler.shutdown).isTrue();
  }

  /**
   * A store stub that answers the three statistics queries, counts every call, and can be switched
   * to failing and to a new triple count.
   */
  private static final class StubStore implements QueryPort {

    private final AtomicInteger calls = new AtomicInteger();
    private volatile boolean failing;
    private volatile String triples = "1234";

    @Override
    public QueryResult execute(
        UserContext userContext, String query, Duration timeout, int maxResults) {
      calls.incrementAndGet();
      if (failing) {
        throw new RuntimeException("store down");
      }
      SimpleRDF rdf = new SimpleRDF();
      if (query.contains("COUNT(*)") && !query.contains("?class") && !query.contains("?property")) {
        return QueryResult.select(List.of(Map.of("count", rdf.createLiteral(triples))));
      }
      if (query.contains("?class")) {
        Map<String, RDFTerm> row = new java.util.LinkedHashMap<>();
        row.put("class", rdf.createIRI("https://data.example.org/ns/co#Organisatie"));
        row.put("count", rdf.createLiteral("42"));
        return QueryResult.select(List.of(row));
      }
      Map<String, RDFTerm> row = new java.util.LinkedHashMap<>();
      row.put("property", rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"));
      row.put("count", rdf.createLiteral("500"));
      return QueryResult.select(List.of(row));
    }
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

  /** A scheduler that captures the scheduled command instead of running it. */
  private static final class FakeScheduler extends ScheduledThreadPoolExecutor {

    private Runnable command;
    private long periodSeconds;
    private boolean shutdown;

    FakeScheduler() {
      super(1);
    }

    @Override
    public ScheduledFuture<?> scheduleWithFixedDelay(
        Runnable command, long initialDelay, long delay, TimeUnit unit) {
      this.command = command;
      this.periodSeconds = unit.toSeconds(delay);
      return null;
    }

    @Override
    public void shutdown() {
      this.shutdown = true;
    }
  }
}
