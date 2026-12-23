package be.vlaanderen.omgeving.spiegel.cache;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache.CacheKey;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;

/**
 * Tests of the background cache refresher (NFR-PERF-02, feature 048, phase 1, ADR 0075): a due
 * entry is reloaded ahead of its expiry so a request hits a fresh cache entry; a failed reload
 * keeps serving the stale entry for up to maxStaleSeconds (stale-if-error) and drops it after, with
 * the failure metered; a reload that finds the data invalidated drops the entry at once; a tenant
 * that does not enable cache-refresh changes nothing. Every test runs on a manual clock and invokes
 * the refresher directly or through a fake scheduler, so no test waits.
 */
class CacheRefresherTest {

  private static final String TENANT = "example";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s. */
  private static final TenantConfiguration.CacheRefresh SETTINGS =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30);

  private static final CacheKey KEY =
      new CacheKey(
          TENANT,
          "example:/doc/{concept}/{id}",
          "https://data.example.org",
          "/id/organisatie",
          "42",
          "default",
          "public");

  private final MutableClock clock = new MutableClock();
  private final InMemoryDescriptionCache cache = new InMemoryDescriptionCache("test-boot", clock);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

  private static Graph graph(String value) {
    SimpleRDF rdf = new SimpleRDF();
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI("https://data.example.org/id/organisatie/42"),
        rdf.createIRI("http://example.org/p"),
        rdf.createLiteral(value));
    return graph;
  }

  private CacheRefresher refresher(Map<String, TenantConfiguration.CacheRefresh> settings) {
    return new CacheRefresher(cache, settings, clock, registry);
  }

  private static Supplier<Graph> counting(Supplier<Graph> delegate, AtomicInteger calls) {
    return () -> {
      calls.incrementAndGet();
      return delegate.get();
    };
  }

  @Test
  void reloadsAnEntryAheadOfItsExpiry() {
    AtomicInteger calls = new AtomicInteger();
    cache.put(KEY, graph("old"), counting(() -> graph("new"), calls));
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));

    // The refresh window opens at storedAt + (ttl - refreshAhead) = 50 s.
    clock.advanceSeconds(49);
    refresher.refreshDue();
    assertThat(calls.get()).isZero();
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(g.size()).isEqualTo(1));

    clock.advanceSeconds(1);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("new"));

    // The successful reload started a new freshness interval: the next window opens at 100 s.
    clock.advanceSeconds(49);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);
    clock.advanceSeconds(1);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(2);
  }

  @Test
  void keepsServingStaleWithinMaxStaleAndDropsItAfter() {
    AtomicInteger calls = new AtomicInteger();
    cache.put(
        KEY,
        graph("old"),
        counting(
            () -> {
              throw new RuntimeException("store down");
            },
            calls));
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));

    clock.advanceSeconds(50);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);
    // The failure is metered, and the stale entry is still served.
    assertThat(registry.get(CacheRefresher.FAILURES_METER).tag("tenant", TENANT).counter().count())
        .isEqualTo(1);
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));

    // Within the stale-if-error window the refresh is not retried and the entry is still served.
    clock.advanceSeconds(29);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));
    assertThat(registry.get(CacheRefresher.FAILURES_METER).tag("tenant", TENANT).counter().count())
        .isEqualTo(1);

    // After maxStaleSeconds (30 s after the failure at 50 s) the entry is dropped.
    clock.advanceSeconds(1);
    refresher.refreshDue();
    assertThat(cache.get(KEY)).isEmpty();
  }

  @Test
  void dropsTheEntryAtOnceWhenTheDataInvalidatedIt() {
    cache.put(
        KEY,
        graph("old"),
        () -> {
          throw new ResourceNotFoundException(
              new SpResource(
                  "https://data.example.org",
                  "/id/organisatie",
                  "42",
                  "document",
                  Map.of(),
                  "example:/doc/{concept}/{id}"));
        });
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));

    clock.advanceSeconds(50);
    refresher.refreshDue();

    assertThat(cache.get(KEY)).isEmpty();
    // A resource that is no longer there is not a store failure: nothing is metered.
    assertThat(registry.find(CacheRefresher.FAILURES_METER).counter()).isNull();
  }

  @Test
  void dropsTheEntryAtOnceWhenTheResourceMoved() {
    cache.put(
        KEY,
        graph("old"),
        () -> {
          throw new MovedException("https://data.example.org/id/organisatie/43");
        });
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));

    clock.advanceSeconds(50);
    refresher.refreshDue();

    assertThat(cache.get(KEY)).isEmpty();
  }

  @Test
  void disabledTenantChangesNothing() {
    AtomicInteger calls = new AtomicInteger();
    cache.put(KEY, graph("old"), counting(() -> graph("new"), calls));
    // No tenant enables cache-refresh: the settings map is empty.
    CacheRefresher refresher = refresher(Map.of());

    clock.advanceSeconds(100_000);
    refresher.refreshDue();

    assertThat(calls.get()).isZero();
    // Entries live until the end of the boot, exactly as before feature 048.
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));
    assertThat(refresher.isEnabled()).isFalse();
  }

  @Test
  void refreshesOnlyTheEnabledTenants() {
    CacheKey otherTenant =
        new CacheKey(
            "other",
            "other:/doc/{concept}/{id}",
            "https://data.example.org",
            "/id/organisatie",
            "42",
            "default",
            "public");
    AtomicInteger calls = new AtomicInteger();
    AtomicInteger otherCalls = new AtomicInteger();
    cache.put(KEY, graph("old"), counting(() -> graph("new"), calls));
    cache.put(otherTenant, graph("old"), counting(() -> graph("new"), otherCalls));
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));

    clock.advanceSeconds(50);
    refresher.refreshDue();

    assertThat(calls.get()).isEqualTo(1);
    assertThat(otherCalls.get()).isZero();
    assertThat(cache.get(otherTenant))
        .hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));
  }

  @Test
  void ignoresEntriesStoredWithoutAReloader() {
    cache.put(KEY, graph("old"));
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));

    clock.advanceSeconds(100_000);
    refresher.refreshDue();

    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));
  }

  @Test
  void startSchedulesTheRefreshOnTheGivenScheduler() {
    AtomicInteger calls = new AtomicInteger();
    cache.put(KEY, graph("old"), counting(() -> graph("new"), calls));
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));
    FakeScheduler scheduler = new FakeScheduler();

    refresher.start(scheduler);
    assertThat(scheduler.command).isNotNull();
    assertThat(scheduler.periodSeconds).isEqualTo(CacheRefresher.DEFAULT_TICK_SECONDS);

    // The scheduler fires the tick; the test runs it by hand, without waiting.
    clock.advanceSeconds(50);
    scheduler.command.run();
    assertThat(calls.get()).isEqualTo(1);

    refresher.close();
    assertThat(scheduler.shutdown).isTrue();
  }

  @Test
  void startDoesNothingWhenNoTenantEnablesTheRefresh() {
    CacheRefresher refresher = refresher(Map.of());
    FakeScheduler scheduler = new FakeScheduler();

    refresher.start(scheduler);

    assertThat(scheduler.command).isNull();
    refresher.close();
    assertThat(scheduler.shutdown).isFalse();
  }

  /** The single literal of a one-triple test graph. */
  private static String onlyLiteral(Graph graph) {
    org.apache.commons.rdf.api.Triple triple = graph.iterate().iterator().next();
    return ((org.apache.commons.rdf.api.Literal) triple.getObject()).getLexicalForm();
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
