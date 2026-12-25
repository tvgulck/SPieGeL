package be.vlaanderen.omgeving.spiegel.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache.CacheKey;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of the parallel and prioritised cache refresh (NFR-PERF-02, feature 069, phase 4, ADR
 * 0097): the due entries of a round reload on a bounded pool of daemon workers instead of serially
 * on the scheduler thread, most urgent first, so one slow store no longer delays every other entry.
 * The pre-existing behaviour — tick, refresh-ahead, backoff with jitter, stale-if-error, failure
 * metering, the inert refresher of a deployment without cache refresh — is pinned by {@link
 * CacheRefresherTest}, which stays green unchanged. Every test drives a manual clock and
 * coordinates with latches instead of sleeping, so no test waits longer than its timeouts.
 */
class CacheRefresherParallelTest {

  private static final String TENANT = "example";
  private static final String OTHER_TENANT = "other";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh SETTINGS =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

  /** The same windows with a longer time-to-live, so its entries expire later. */
  private static final TenantConfiguration.CacheRefresh OTHER_SETTINGS =
      new TenantConfiguration.CacheRefresh(true, 120, 10, 30, 60);

  /** A long stale-if-error bound, so a failed entry survives long enough to be prioritised. */
  private static final TenantConfiguration.CacheRefresh LONG_STALE_SETTINGS =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 300, 60);

  private final MutableClock clock = new MutableClock();
  private final InMemoryDescriptionCache cache = new InMemoryDescriptionCache("test-boot", clock);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final List<CacheRefresher> refreshers = new ArrayList<>();

  @AfterEach
  void closeRefreshers() {
    refreshers.forEach(CacheRefresher::close);
  }

  private static CacheKey key(String tenant, String localId) {
    return new CacheKey(
        tenant,
        tenant + ":/doc/{concept}/{id}",
        "https://data.example.org",
        "/id/organisatie",
        localId,
        "default",
        "public");
  }

  private static Graph graph(String value) {
    SimpleRDF rdf = new SimpleRDF();
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI("https://data.example.org/id/organisatie/" + value),
        rdf.createIRI("http://example.org/p"),
        rdf.createLiteral(value));
    return graph;
  }

  /** The single literal of a one-triple test graph. */
  private static String onlyLiteral(Graph graph) {
    org.apache.commons.rdf.api.Triple triple = graph.iterate().iterator().next();
    return ((org.apache.commons.rdf.api.Literal) triple.getObject()).getLexicalForm();
  }

  private CacheRefresher refresher(
      Map<String, TenantConfiguration.CacheRefresh> settings, int parallelism) {
    CacheRefresher refresher =
        new CacheRefresher(
            cache,
            settings,
            clock,
            registry,
            CacheRefresher.DEFAULT_TICK_SECONDS,
            () -> 0.0,
            parallelism);
    refreshers.add(refresher);
    return refresher;
  }

  /**
   * A refresher with the bootstrap's defaults, built like the wiring in {@code ApplicationConfig}.
   */
  private CacheRefresher refresherWithDefaults(
      Map<String, TenantConfiguration.CacheRefresh> settings) {
    CacheRefresher refresher =
        new CacheRefresher(
            cache, settings, clock, registry, CacheRefresher.DEFAULT_TICK_SECONDS, () -> 0.0);
    refreshers.add(refresher);
    return refresher;
  }

  /**
   * Waits for the latch for at most five seconds; never throws, so a reloader never breaks a round.
   */
  private static boolean await(CountDownLatch latch) {
    try {
      return latch.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  /** Runs one refresh round on its own daemon thread, so the test can observe it while it runs. */
  private static Thread startRound(CacheRefresher refresher) {
    Thread round = new Thread(refresher::refreshDue, "test-refresh-round");
    round.setDaemon(true);
    round.start();
    return round;
  }

  /** A reloader that records its call and answers a fresh graph. */
  private static Supplier<Graph> recording(List<String> order, String id) {
    return () -> {
      order.add(id);
      return graph("new-" + id);
    };
  }

  /** A reloader that records its call and then blocks until the test releases it. */
  private static Supplier<Graph> blocking(
      List<String> order, String id, CountDownLatch started, CountDownLatch release) {
    return () -> {
      order.add(id);
      started.countDown();
      await(release);
      return graph("new-" + id);
    };
  }

  @Test
  void reloadsDueEntriesInParallelOnABoundedPool() throws Exception {
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS), 2);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch twoStarted = new CountDownLatch(2);
    AtomicInteger started = new AtomicInteger();
    AtomicInteger inFlight = new AtomicInteger();
    AtomicInteger maxInFlight = new AtomicInteger();
    for (String id : List.of("1", "2", "3")) {
      cache.put(
          key(TENANT, id),
          graph("old-" + id),
          () -> {
            int concurrent = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(concurrent, Math::max);
            started.incrementAndGet();
            twoStarted.countDown();
            try {
              await(release);
            } finally {
              inFlight.decrementAndGet();
            }
            return graph("new-" + id);
          });
    }
    // All three windows open at storedAt + (ttl - refreshAhead) = 50 s.
    clock.advanceSeconds(50);

    Thread round = startRound(refresher);

    assertThat(twoStarted.await(5, TimeUnit.SECONDS)).isTrue();
    // Two reloads are in flight at the same time — the round overlaps — and the third entry waits
    // for a free worker: the parallelism is bounded. The round itself is still running.
    assertThat(started.get()).isEqualTo(2);
    assertThat(maxInFlight.get()).isEqualTo(2);
    assertThat(round.isAlive()).isTrue();

    release.countDown();
    round.join(5000);

    assertThat(round.isAlive()).isFalse();
    assertThat(started.get()).isEqualTo(3);
    assertThat(maxInFlight.get()).isEqualTo(2);
    for (String id : List.of("1", "2", "3")) {
      assertThat(cache.get(key(TENANT, id)))
          .hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("new-" + id));
    }
  }

  @Test
  void theDefaultParallelismIsFourConcurrentReloads() throws Exception {
    // The module-local default of ADR 0097, which the bootstrap wiring uses.
    assertThat(CacheRefresher.DEFAULT_PARALLELISM).isEqualTo(4);
    CacheRefresher refresher = refresherWithDefaults(Map.of(TENANT, SETTINGS));
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch fourStarted = new CountDownLatch(CacheRefresher.DEFAULT_PARALLELISM);
    AtomicInteger started = new AtomicInteger();
    List<String> ids = List.of("1", "2", "3", "4", "5", "6");
    for (String id : ids) {
      cache.put(
          key(TENANT, id),
          graph("old-" + id),
          () -> {
            started.incrementAndGet();
            fourStarted.countDown();
            await(release);
            return graph("new-" + id);
          });
    }
    clock.advanceSeconds(50);

    Thread round = startRound(refresher);

    assertThat(fourStarted.await(5, TimeUnit.SECONDS)).isTrue();
    // Six entries are due, but only the default parallelism of them runs at once.
    assertThat(started.get()).isEqualTo(CacheRefresher.DEFAULT_PARALLELISM);

    release.countDown();
    round.join(5000);

    assertThat(round.isAlive()).isFalse();
    assertThat(started.get()).isEqualTo(ids.size());
  }

  @Test
  void reloadsTheEntriesWhoseExpiryComesFirst() {
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS, OTHER_TENANT, OTHER_SETTINGS), 1);
    List<String> order = Collections.synchronizedList(new ArrayList<>());
    // Four entries with four different expiries, stored in an order that is not the expiry order:
    // stored at 0 s with expiry 60 s (example) and 120 s (other), at 30 s with expiry 90 s, at 60 s
    // with expiry 180 s.
    cache.put(key(TENANT, "1"), graph("old-1"), recording(order, "1"));
    cache.put(key(OTHER_TENANT, "2"), graph("old-2"), recording(order, "2"));
    clock.advanceSeconds(30);
    cache.put(key(TENANT, "3"), graph("old-3"), recording(order, "3"));
    clock.advanceSeconds(30);
    cache.put(key(OTHER_TENANT, "4"), graph("old-4"), recording(order, "4"));
    // At 170 s every refresh window is open (50, 110, 80 and 170 s), so all four entries are due.
    clock.advanceSeconds(110);

    refresher.refreshDue();

    assertThat(order).containsExactly("1", "3", "2", "4");
  }

  @Test
  void reloadsTheMostUrgentEntriesFirstWhenTheWorkersAreBusy() throws Exception {
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS), 2);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch twoStarted = new CountDownLatch(2);
    List<String> order = Collections.synchronizedList(new ArrayList<>());
    // Stored at 0, 10, 20 and 30 s: expiries at 60, 70, 80 and 90 s, all due at 90 s.
    for (String id : List.of("1", "2", "3", "4")) {
      cache.put(key(TENANT, id), graph("old-" + id), blocking(order, id, twoStarted, release));
      clock.advanceSeconds(10);
    }
    clock.advanceSeconds(50);

    Thread round = startRound(refresher);

    assertThat(twoStarted.await(5, TimeUnit.SECONDS)).isTrue();
    // The two busy workers took the two entries whose expiry comes first, not just any two. The
    // list records the order in which the workers entered their reloads, not the submission order;
    // within a cohort that entry order is not deterministic, so the priority contract pinned here
    // is the cohort membership, not the order within the cohort.
    assertThat(order).containsExactlyInAnyOrder("1", "2");

    release.countDown();
    round.join(5000);

    assertThat(round.isAlive()).isFalse();
    assertThat(order).hasSize(4);
    assertThat(order.subList(0, 2)).containsExactlyInAnyOrder("1", "2");
    assertThat(order.subList(2, 4)).containsExactlyInAnyOrder("3", "4");
  }

  @Test
  void aFailedEntryIsPrioritisedByItsStaleBound() {
    CacheRefresher refresher = refresher(Map.of(TENANT, LONG_STALE_SETTINGS), 1);
    List<String> order = Collections.synchronizedList(new ArrayList<>());
    // Four entries stored at 0, 10, 20 and 30 s: expiries at 60, 70, 80 and 90 s, refresh windows
    // open at 50, 60, 70 and 80 s. The first entry's reloader always fails.
    cache.put(
        key(TENANT, "1"),
        graph("old-1"),
        () -> {
          order.add("1");
          throw new RuntimeException("store down");
        });
    clock.advanceSeconds(10);
    cache.put(key(TENANT, "2"), graph("old-2"), recording(order, "2"));
    clock.advanceSeconds(10);
    cache.put(key(TENANT, "3"), graph("old-3"), recording(order, "3"));
    clock.advanceSeconds(10);
    cache.put(key(TENANT, "4"), graph("old-4"), recording(order, "4"));

    // At 50 s only the first entry is due; its reload fails, so its stale bound is 50 + 300 s.
    clock.advanceSeconds(20);
    refresher.refreshDue();
    assertThat(order).containsExactly("1");
    order.clear();

    // At 80 s all four are due. The fresh entries are prioritised by their expiry (70, 80 and 90
    // s), the failed one by its stale bound (350 s), so it is reloaded last even though it was
    // stored first.
    clock.advanceSeconds(30);
    refresher.refreshDue();

    assertThat(order).containsExactly("2", "3", "4", "1");
    assertThat(registry.get(CacheRefresher.FAILURES_METER).tag("tenant", TENANT).counter().count())
        .isEqualTo(2);
    // The failed entry is still served stale, well inside its stale-if-error bound.
    assertThat(cache.get(key(TENANT, "1")))
        .hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old-1"));
  }

  @Test
  void aSlowFailingEntryDoesNotBlockTheOtherReloads() throws Exception {
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS), 2);
    CacheKey slow = key(TENANT, "1");
    CacheKey fast = key(TENANT, "2");
    CountDownLatch fastDone = new CountDownLatch(1);
    AtomicBoolean slowWasStillWaiting = new AtomicBoolean();
    // Stored at 0 s and 10 s: expiries at 60 s and 70 s, both due at 70 s. The slow entry is the
    // more urgent one, so a serial round would run it first and block on the other entry.
    cache.put(
        slow,
        graph("old-slow"),
        () -> {
          slowWasStillWaiting.set(await(fastDone));
          throw new RuntimeException("store down");
        });
    clock.advanceSeconds(10);
    cache.put(
        fast,
        graph("old-fast"),
        () -> {
          try {
            return graph("new-fast");
          } finally {
            fastDone.countDown();
          }
        });
    clock.advanceSeconds(60);

    Thread round = startRound(refresher);
    round.join(10_000);

    assertThat(round.isAlive()).isFalse();
    // The failing reload was still in flight when the other one finished: the two overlapped, so
    // the slow store did not delay the other entry.
    assertThat(slowWasStillWaiting).isTrue();
    assertThat(cache.get(fast))
        .hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("new-fast"));
    // Stale-if-error is unchanged: the failed entry is still served and its failure is metered
    // once.
    assertThat(cache.get(slow))
        .hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("old-slow"));
    assertThat(registry.get(CacheRefresher.FAILURES_METER).tag("tenant", TENANT).counter().count())
        .isEqualTo(1);
  }

  @Test
  void anInvalidatedEntryIsEvictedWithoutAffectingTheOthers() {
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS), 2);
    CacheKey moved = key(TENANT, "1");
    CacheKey kept = key(TENANT, "2");
    cache.put(
        moved,
        graph("old-moved"),
        () -> {
          throw new MovedException("https://data.example.org/id/organisatie/99");
        });
    cache.put(kept, graph("old-kept"), () -> graph("new-kept"));
    clock.advanceSeconds(50);

    refresher.refreshDue();

    assertThat(cache.get(moved)).isEmpty();
    assertThat(cache.get(kept))
        .hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("new-kept"));
    // An invalidated entry is not a store failure: nothing is metered.
    assertThat(registry.find(CacheRefresher.FAILURES_METER).counter()).isNull();
  }

  @Test
  void aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing() {
    CacheRefresher refresher = refresher(Map.of(TENANT, SETTINGS), 2);
    AtomicInteger calls = new AtomicInteger();
    CacheKey key = key(TENANT, "1");
    cache.put(
        key,
        graph("old"),
        () -> {
          calls.incrementAndGet();
          return graph("new");
        });
    clock.advanceSeconds(50);
    refresher.refreshDue();
    assertThat(calls.get()).isEqualTo(1);

    refresher.close();

    // The next window opens at 100 s; a round after the close still reloads, on the calling thread.
    clock.advanceSeconds(50);
    refresher.refreshDue();

    assertThat(calls.get()).isEqualTo(2);
    assertThat(cache.get(key)).hasValueSatisfying(g -> assertThat(onlyLiteral(g)).isEqualTo("new"));
  }

  @Test
  void parallelismMustBeAtLeastOne() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new CacheRefresher(
                    cache,
                    Map.of(TENANT, SETTINGS),
                    clock,
                    registry,
                    CacheRefresher.DEFAULT_TICK_SECONDS,
                    () -> 0.0,
                    0));
  }
}
