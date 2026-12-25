package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.refresh.ParallelRefreshRunner;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Tests of the parallel and prioritised background refresh of the front-page content blocks
 * (FR-HTML-09, feature 015; refresh since feature 059, ADR 0087; parallel since feature 077,
 * NFR-PERF-02 phase 5, ADR 0105): the due blocks of a round reload on a bounded pool of daemon
 * workers instead of serially on the scheduler thread, most urgent first, so one slow block query
 * no longer delays the other due blocks. The pre-existing behaviour — refresh-ahead,
 * stale-if-error, drop, failure metering, the inert refresh of a deployment without {@code
 * cache-refresh} — is pinned by {@link FrontPageBlocksRefreshTest}, which stays green unchanged.
 * Every test runs on a manual clock and coordinates with latches instead of sleeping, so no test
 * waits longer than its timeouts.
 */
class FrontPageBlocksParallelRefreshTest {

  private static final String ITEM = "https://data.example.org/ns/item1";

  /** The worker-thread name prefix of the block refresh pool (ADR 0105). */
  private static final String WORKER_PREFIX = "spiegel-front-page-blocks-refresh-worker-";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh ENABLED =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

  private final MutableClock clock = new MutableClock();
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final List<PageEndpointHandler> handlers = new ArrayList<>();

  @AfterEach
  void closeHandlers() {
    handlers.forEach(PageEndpointHandler::close);
  }

  private PageEndpointHandler handler(
      QueryPort store,
      TenantConfiguration.CacheRefresh cacheRefresh,
      int parallelism,
      List<TenantConfiguration.Block> blocks) {
    PageEndpointHandler handler =
        new PageEndpointHandler(
            tenant(cacheRefresh, blocks),
            pageEndpoint(),
            new DataSourceBinding(store, Duration.ofSeconds(10), 1000),
            new SpringTemplateEngine(),
            DatasetStatistics.none(),
            clock,
            registry,
            parallelism);
    handlers.add(handler);
    return handler;
  }

  /**
   * The handler as the wiring in {@code EndpointRouteRegistrar} builds it: the bootstrap-facing
   * constructor, so the module-local default parallelism applies.
   */
  private PageEndpointHandler handlerWithDefaults(
      QueryPort store,
      TenantConfiguration.CacheRefresh cacheRefresh,
      List<TenantConfiguration.Block> blocks) {
    PageEndpointHandler handler =
        new PageEndpointHandler(
            tenant(cacheRefresh, blocks),
            pageEndpoint(),
            new DataSourceBinding(store, Duration.ofSeconds(10), 1000),
            new SpringTemplateEngine(),
            DatasetStatistics.none(),
            clock,
            registry);
    handlers.add(handler);
    return handler;
  }

  private static EndpointConfiguration pageEndpoint() {
    return new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null);
  }

  /**
   * One front-page block; the query carries the block name as a comment, so a stub can tell the
   * blocks apart.
   */
  private static TenantConfiguration.Block block(String name) {
    return new TenantConfiguration.Block(
        name, "SELECT ?s ?label WHERE { ?s ?p ?label } # " + name, 100);
  }

  /**
   * A tenant with only its base, host, default data source, the given front-page blocks and the
   * given cache-refresh settings.
   */
  private static TenantConfiguration tenant(
      TenantConfiguration.CacheRefresh cacheRefresh, List<TenantConfiguration.Block> blocks) {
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
        blocks,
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

  /** One labelled row, the answer of every block query of the stubs. */
  private static QueryResult row(String label) {
    SimpleRDF rdf = new SimpleRDF();
    Map<String, RDFTerm> row = new LinkedHashMap<>();
    row.put("s", rdf.createIRI(ITEM));
    row.put("label", rdf.createLiteral(label, "nl"));
    return QueryResult.select(List.of(row));
  }

  /** The entries of one block of the serving-path model. */
  @SuppressWarnings("unchecked")
  private static List<Map<String, String>> entriesOf(
      List<Map<String, Object>> blocks, String name) {
    for (Map<String, Object> block : blocks) {
      if (name.equals(block.get("name"))) {
        return (List<Map<String, String>>) block.get("entries");
      }
    }
    return List.of();
  }

  /** Whether one block of the serving-path model is reported as failed. */
  private static boolean failedOf(List<Map<String, Object>> blocks, String name) {
    for (Map<String, Object> block : blocks) {
      if (name.equals(block.get("name"))) {
        return (Boolean) block.get("failed");
      }
    }
    return false;
  }

  private static Map<String, String> entry(String uri, String label) {
    Map<String, String> entry = new LinkedHashMap<>();
    entry.put("uri", uri);
    entry.put("label", label);
    return entry;
  }

  /** The number of failed background refreshes metered for the tenant. */
  private double failureCount() {
    Counter counter =
        registry.find(MetricsRecorder.CACHE_REFRESH_FAILURES).tag("tenant", "example").counter();
    return counter == null ? 0 : counter.count();
  }

  /**
   * Waits for the latch for at most five seconds; never throws, so a reload never breaks a round.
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
  private static Thread startRound(PageEndpointHandler handler) {
    Thread round = new Thread(handler::refreshDue, "test-refresh-round");
    round.setDaemon(true);
    round.start();
    return round;
  }

  @Test
  void dueBlocksReloadInParallelOnABoundedPool() throws Exception {
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch twoStarted = new CountDownLatch(2);
    AtomicInteger calls = new AtomicInteger();
    AtomicInteger inFlight = new AtomicInteger();
    AtomicInteger maxInFlight = new AtomicInteger();
    AtomicBoolean blocking = new AtomicBoolean();
    List<String> threads = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          threads.add(Thread.currentThread().getName());
          if (blocking.get()) {
            int concurrent = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(concurrent, Math::max);
            twoStarted.countDown();
            try {
              await(release);
            } finally {
              inFlight.decrementAndGet();
            }
          }
          return row("first");
        };
    PageEndpointHandler handler =
        handler(store, ENABLED, 2, List.of(block("one"), block("two"), block("three")));
    // The first request runs the three blocks and caches their outcomes.
    handler.blocksOf();
    assertThat(calls.get()).isEqualTo(3);

    // All three windows open at storedAt + (ttl - refreshAhead) = 50 s.
    blocking.set(true);
    clock.advanceSeconds(50);
    Thread round = startRound(handler);

    assertThat(twoStarted.await(5, TimeUnit.SECONDS)).isTrue();
    // Two block reloads are in flight at the same time — the round overlaps — and the third block
    // waits for a free worker: the parallelism is bounded. The round itself is still running.
    assertThat(inFlight.get()).isEqualTo(2);
    assertThat(maxInFlight.get()).isEqualTo(2);
    assertThat(round.isAlive()).isTrue();

    release.countDown();
    round.join(5000);

    assertThat(round.isAlive()).isFalse();
    assertThat(calls.get()).isEqualTo(6);
    assertThat(maxInFlight.get()).isEqualTo(2);
    // The reloads ran on the worker pool, not on the round thread.
    assertThat(threads.subList(3, 6))
        .allSatisfy(name -> assertThat(name).startsWith(WORKER_PREFIX));
  }

  @Test
  void theDefaultParallelismIsFourConcurrentBlockReloads() throws Exception {
    assertThat(ParallelRefreshRunner.DEFAULT_PARALLELISM).isEqualTo(4);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch fourStarted = new CountDownLatch(ParallelRefreshRunner.DEFAULT_PARALLELISM);
    AtomicInteger calls = new AtomicInteger();
    AtomicInteger inFlight = new AtomicInteger();
    AtomicBoolean blocking = new AtomicBoolean();
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          if (blocking.get()) {
            inFlight.incrementAndGet();
            fourStarted.countDown();
            try {
              await(release);
            } finally {
              inFlight.decrementAndGet();
            }
          }
          return row("first");
        };
    List<TenantConfiguration.Block> blocks = new ArrayList<>();
    for (int index = 1; index <= 6; index++) {
      blocks.add(block("block-" + index));
    }
    PageEndpointHandler handler = handlerWithDefaults(store, ENABLED, blocks);
    handler.blocksOf();
    assertThat(calls.get()).isEqualTo(6);

    blocking.set(true);
    clock.advanceSeconds(50);
    Thread round = startRound(handler);

    assertThat(fourStarted.await(5, TimeUnit.SECONDS)).isTrue();
    // Six blocks are due, but only the default parallelism of them runs at once.
    assertThat(inFlight.get()).isEqualTo(ParallelRefreshRunner.DEFAULT_PARALLELISM);

    release.countDown();
    round.join(5000);

    assertThat(round.isAlive()).isFalse();
    assertThat(calls.get()).isEqualTo(12);
  }

  @Test
  void reloadsTheBlocksWhoseExpiryComesFirst() {
    AtomicInteger calls = new AtomicInteger();
    AtomicBoolean failABlock = new AtomicBoolean();
    List<String> order = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          boolean aBlock = query.contains("# a-block");
          order.add(aBlock ? "a-block" : "b-block");
          if (aBlock && failABlock.get()) {
            throw new RuntimeException("store down");
          }
          return row("first");
        };
    // The tenant's list order is [a-block, b-block]; both are stored at 0 s and expire at 60 s.
    PageEndpointHandler handler =
        handler(store, ENABLED, 1, List.of(block("a-block"), block("b-block")));
    handler.blocksOf();
    assertThat(calls.get()).isEqualTo(2);
    order.clear();

    // At 50 s both are due with the same deadline: the tie-break reloads "a-block" first; its
    // reload fails and "b-block" is re-stored at 50 s (expiry 110 s).
    failABlock.set(true);
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(order).containsExactly("a-block", "b-block");
    order.clear();

    // At 80 s the stale bound of "a-block" (50 s + 30 s) has passed, so it is dropped inline, and
    // the next request recomputes it at 80 s (expiry 140 s).
    failABlock.set(false);
    clock.advanceSeconds(30);
    handler.refreshDue();
    handler.blocksOf();
    order.clear();

    // At 130 s both are due again. The collection order — the tenant's list order — and the name
    // order both put "a-block" first, but its expiry (140 s) is later than "b-block"'s (110 s), so
    // the deadline order must reload "b-block" first.
    clock.advanceSeconds(50);
    handler.refreshDue();

    assertThat(order).containsExactly("b-block", "a-block");
  }

  @Test
  void breaksDeadlineTiesByBlockName() {
    List<String> order = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          order.add(query.contains("# a") ? "a" : "b");
          return row("first");
        };
    // Both blocks are stored at 0 s and expire at 60 s: the deadline tie is broken by the name.
    PageEndpointHandler handler = handler(store, ENABLED, 1, List.of(block("b"), block("a")));
    handler.blocksOf();
    order.clear();

    clock.advanceSeconds(50);
    handler.refreshDue();

    assertThat(order).containsExactly("a", "b");
  }

  @Test
  void aSlowFailingBlockDoesNotBlockTheOtherBlocks() throws Exception {
    CountDownLatch fastDone = new CountDownLatch(1);
    AtomicBoolean slowWasStillWaiting = new AtomicBoolean();
    AtomicInteger calls = new AtomicInteger();
    AtomicBoolean refreshing = new AtomicBoolean();
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          if (refreshing.get() && query.contains("# a-slow")) {
            // The slow block's reload is still in flight when the fast one finishes, then fails.
            slowWasStillWaiting.set(await(fastDone));
            throw new RuntimeException("store down");
          }
          try {
            return row(refreshing.get() ? "second" : "first");
          } finally {
            if (refreshing.get() && query.contains("# b-fast")) {
              fastDone.countDown();
            }
          }
        };
    // Same deadline (both stored at 0 s): the tie-break reloads "a-slow" first, so a serial round
    // would block on the slow block before the fast one even started.
    PageEndpointHandler handler =
        handler(store, ENABLED, 2, List.of(block("a-slow"), block("b-fast")));
    handler.blocksOf();
    assertThat(calls.get()).isEqualTo(2);

    refreshing.set(true);
    clock.advanceSeconds(50);
    Thread round = startRound(handler);
    round.join(10_000);

    assertThat(round.isAlive()).isFalse();
    // The failing reload was still in flight when the other one finished: the two overlapped, so
    // the slow block did not delay the fast one.
    assertThat(slowWasStillWaiting).isTrue();
    List<Map<String, Object>> blocks = handler.blocksOf();
    assertThat(entriesOf(blocks, "b-fast")).containsExactly(entry(ITEM, "second"));
    // Stale-if-error is unchanged: the failed block still serves its previous outcome ...
    assertThat(entriesOf(blocks, "a-slow")).containsExactly(entry(ITEM, "first"));
    assertThat(failedOf(blocks, "a-slow")).isFalse();
    // ... and its failure is metered exactly once.
    assertThat(failureCount()).isEqualTo(1);
  }

  @Test
  void anErrorEscapingOneBlockIsLoggedAndDoesNotAffectTheOthersOrTheNextRounds() {
    AtomicInteger calls = new AtomicInteger();
    AtomicBoolean erroring = new AtomicBoolean();
    AtomicBoolean refreshing = new AtomicBoolean();
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          if (erroring.get() && query.contains("# a-error")) {
            throw new AssertionError("store error");
          }
          return row(refreshing.get() ? "second" : "first");
        };
    PageEndpointHandler handler =
        handler(store, ENABLED, 2, List.of(block("a-error"), block("b-ok")));
    handler.blocksOf();

    // The refresh of "a-error" lets an Error escape; the round still returns normally and the
    // other block is refreshed.
    erroring.set(true);
    refreshing.set(true);
    clock.advanceSeconds(50);
    handler.refreshDue();

    List<Map<String, Object>> blocks = handler.blocksOf();
    assertThat(entriesOf(blocks, "b-ok")).containsExactly(entry(ITEM, "second"));
    // The Error is not a store failure: the entry is unchanged and nothing is metered.
    assertThat(entriesOf(blocks, "a-error")).containsExactly(entry(ITEM, "first"));
    assertThat(failureCount()).isEqualTo(0);

    // The next round still runs: with the store recovered, the still-due block refreshes.
    erroring.set(false);
    handler.refreshDue();
    List<Map<String, Object>> recovered = handler.blocksOf();
    assertThat(entriesOf(recovered, "a-error")).containsExactly(entry(ITEM, "second"));
  }

  @Test
  void aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing() {
    AtomicInteger calls = new AtomicInteger();
    List<String> threads = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          threads.add(Thread.currentThread().getName());
          return row("first");
        };
    PageEndpointHandler handler = handler(store, ENABLED, 2, List.of(block("a"), block("b")));
    handler.blocksOf();
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(calls.get()).isEqualTo(4);
    assertThat(threads.get(2)).startsWith(WORKER_PREFIX);

    handler.close();

    // The next window opens at 100 s; a round after the close still reloads, on the calling
    // thread.
    clock.advanceSeconds(50);
    String callingThread = Thread.currentThread().getName();
    handler.refreshDue();

    assertThat(calls.get()).isEqualTo(6);
    assertThat(threads.get(4)).isEqualTo(callingThread);
    assertThat(threads.get(5)).isEqualTo(callingThread);
  }

  @Test
  void disabledConfigChangesNothing() {
    AtomicInteger calls = new AtomicInteger();
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          return row("first");
        };
    PageEndpointHandler handler =
        handler(
            store, TenantConfiguration.CacheRefresh.DEFAULT, 2, List.of(block("a"), block("b")));
    List<Map<String, Object>> first = handler.blocksOf();
    assertThat(calls.get()).isEqualTo(2);
    assertThat(entriesOf(first, "a")).containsExactly(entry(ITEM, "first"));

    // No refresh, ever: the blocks live until the end of the boot, exactly as before feature 059,
    // and no worker pool starts.
    clock.advanceSeconds(100_000);
    handler.refreshDue();
    assertThat(calls.get()).isEqualTo(2);
    List<Map<String, Object>> second = handler.blocksOf();
    assertThat(calls.get()).isEqualTo(2);
    assertThat(entriesOf(second, "a")).containsExactly(entry(ITEM, "first"));
    assertThat(failureCount()).isEqualTo(0);
  }

  @Test
  void parallelismMustBeAtLeastOne() {
    QueryPort store = (userContext, query, timeout, maxResults) -> row("first");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> handler(store, ENABLED, 0, List.of(block("a"))));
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
