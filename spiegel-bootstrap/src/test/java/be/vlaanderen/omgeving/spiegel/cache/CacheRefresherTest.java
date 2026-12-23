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
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;

/**
 * Tests of the background cache refresher (NFR-PERF-02, feature 048, phase 1, ADR 0075; phase 2,
 * feature 056, ADR 0084): a due entry is reloaded ahead of its expiry so a request hits a fresh
 * cache entry; a failed reload keeps serving the stale entry for up to maxStaleSeconds
 * (stale-if-error) and drops it after, with the failure metered; since phase 2 the failed reload is
 * retried within the stale window with an exponential backoff and jitter, and a successful reload
 * resets the backoff; a reload that finds the data invalidated drops the entry at once; a tenant
 * that does not enable cache-refresh changes nothing. Every test runs on a manual clock and invokes
 * the refresher directly or through a fake scheduler, so no test waits.
 */
class CacheRefresherTest {

  private static final String TENANT = "example";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh SETTINGS =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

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

  /**
   * The jitter source of the refresher under test: the lower bound of every backoff delay, so the
   * retry times are deterministic. The jitter-bounds test exercises the static backoff computation
   * directly.
   */
  private DoubleSupplier jitter = () -> 0.0;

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
    return new CacheRefresher(
        cache, settings, clock, registry, CacheRefresher.DEFAULT_TICK_SECONDS, jitter);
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
  void retriesWithBackoffWithinTheStaleWindowAndDropsAtTheBound() {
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

    // The first failure at 50 s: metered, and the stale entry is still served.
    clock.advanceSeconds(50);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);
    assertThat(registry.get(CacheRefresher.FAILURES_METER).tag("tenant", TENANT).counter().count())
        .isEqualTo(1);
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));

    // Backoff with jitter at its lower bound: the next attempt is 500 ms out, not on the next
    // round immediately.
    clock.advanceMillis(400);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);

    // At 50.5 s the backoff has elapsed: the refresh is retried within the stale window and fails
    // again; the next delay doubles (cap 2 s, lower bound 1 s).
    clock.advanceMillis(100);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(2);
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));

    // A round long after the last attempt retries once more (cap 4 s, lower bound 2 s, so the next
    // attempt would fall at 81.9 s) and the stale entry is still served.
    clock.advanceMillis(29_400);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(3);
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old"));

    // At 80 s — maxStaleSeconds (30 s) after the first failure — the entry is dropped, even though
    // the pending backoff attempt (81.9 s) would fall after the bound: the stale-if-error bound
    // wins over the backoff.
    clock.advanceMillis(100);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(3);
    assertThat(cache.get(KEY)).isEmpty();
  }

  @Test
  void backoffIntervalsGrowAndResetOnASuccessfulReload() {
    AtomicInteger calls = new AtomicInteger();
    cache.put(
        KEY,
        graph("old"),
        counting(
            () -> {
              int attempt = calls.get();
              if (attempt <= 2 || attempt >= 4) {
                throw new RuntimeException("store down");
              }
              return graph("new");
            },
            calls));
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS));

    // First failure at 50 s: backoff cap 1 s, lower bound 500 ms.
    clock.advanceSeconds(50);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);
    clock.advanceMillis(400);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);

    // Second failure at 50.5 s: the interval grows — cap 2 s, lower bound 1 s.
    clock.advanceMillis(100);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(2);
    clock.advanceMillis(900);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(2);

    // Third attempt at 51.5 s succeeds: the entry is fresh again and the backoff resets.
    clock.advanceMillis(100);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(3);
    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("new"));

    // The successful reload started a new freshness interval: the next window opens at 101.5 s.
    clock.advanceMillis(49_900);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(3);

    // The next failure at 101.5 s starts the backoff over at cap 1 s (lower bound 500 ms), not at
    // the grown interval of the previous episode.
    clock.advanceMillis(100);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(4);
    clock.advanceMillis(400);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(4);
    clock.advanceMillis(100);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(5);
  }

  @Test
  void jitterStaysWithinBounds() {
    // The capped delay doubles per consecutive failure and never exceeds maxBackoffSeconds.
    long[] expectedCaps = {1, 2, 4, 8, 16, 32, 60, 60, 60, 60};
    for (int failures = 1; failures <= expectedCaps.length; failures++) {
      long capMillis = expectedCaps[failures - 1] * 1000;
      long lowerMillis = capMillis / 2;
      // The lower bound of the equal jitter.
      assertThat(CacheRefresher.backoffMillis(failures, 60, () -> 0.0)).isEqualTo(lowerMillis);
      // A draw approaching 1 reaches the cap.
      assertThat(CacheRefresher.backoffMillis(failures, 60, () -> 0.999999)).isEqualTo(capMillis);
      // Every draw stays within [cap/2, cap].
      java.util.Random random = new java.util.Random(42);
      for (int sample = 0; sample < 200; sample++) {
        double draw = random.nextDouble();
        assertThat(CacheRefresher.backoffMillis(failures, 60, () -> draw))
            .isBetween(lowerMillis, capMillis);
      }
    }
    // The cap is respected also when the exponential delay would exceed it.
    assertThat(CacheRefresher.backoffMillis(20, 60, () -> 0.999999)).isEqualTo(60_000);
    assertThat(CacheRefresher.backoffMillis(20, 60, () -> 0.0)).isEqualTo(30_000);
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
