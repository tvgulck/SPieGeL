package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Tests of the background refresh of the front-page content blocks (FR-HTML-09, feature 015;
 * refresh since feature 059, NFR-PERF-02 phase 3, ADR 0087): when the tenant enables {@code
 * cache-refresh}, a cached block is re-run ahead of its expiry so a request hits fresh entries; a
 * failed re-run keeps serving the previous outcome (stale-if-error), is logged and metered on
 * {@code spiegel.cache.refresh.failures}, and is dropped after {@code maxStaleSeconds}; without
 * {@code cache-refresh} nothing changes. Every test runs on a manual clock and invokes the refresh
 * directly or through a fake scheduler, so no test waits.
 */
class FrontPageBlocksRefreshTest {

  private static final String ITEM = "https://data.example.org/ns/item1";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh ENABLED =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

  private final MutableClock clock = new MutableClock();
  private final StubStore store = new StubStore();
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

  private PageEndpointHandler handler(TenantConfiguration.CacheRefresh cacheRefresh) {
    return new PageEndpointHandler(
        tenant(cacheRefresh),
        pageEndpoint(),
        new DataSourceBinding(store, Duration.ofSeconds(10), 1000),
        new SpringTemplateEngine(),
        DatasetStatistics.none(),
        clock,
        registry);
  }

  private static EndpointConfiguration pageEndpoint() {
    return new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null);
  }

  /**
   * A tenant with only its base, host, default data source, one front-page block and the given
   * cache-refresh settings.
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
        List.of(
            new TenantConfiguration.Block(
                "Catalogues", "SELECT ?s ?label WHERE { ?s ?p ?label }", 100)),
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

  @Test
  void refreshesAheadOfExpiry() {
    PageEndpointHandler handler = handler(ENABLED);
    // The first request runs the block and caches the outcome.
    List<Map<String, Object>> first = handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(1);
    assertThat(entriesOf(first, "Catalogues")).containsExactly(entry(ITEM, "first"));
    assertThat(failedOf(first, "Catalogues")).isFalse();

    // Not yet due: the refresh window opens at storedAt + (ttl - refreshAhead) = 50 s.
    store.label = "second";
    clock.advanceSeconds(49);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(1);

    // Due at 50 s: the block is re-run ahead of the expiry, so a request hits the fresh entries.
    clock.advanceSeconds(1);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(2);
    List<Map<String, Object>> second = handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(entriesOf(second, "Catalogues")).containsExactly(entry(ITEM, "second"));

    // The successful refresh started a new freshness interval: the next window opens at 100 s.
    clock.advanceSeconds(49);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(2);
    clock.advanceSeconds(1);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(3);
    assertThat(failureCount()).isEqualTo(0);
  }

  @Test
  void keepsServingStaleOnFailureDropsAfterMaxStaleAndRecovers() {
    PageEndpointHandler handler = handler(ENABLED);
    handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(1);

    // The refresh at 50 s fails and the previous entries are still served (stale-if-error).
    store.failing = true;
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(failureCount()).isEqualTo(1);
    List<Map<String, Object>> stale = handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(entriesOf(stale, "Catalogues")).containsExactly(entry(ITEM, "first"));
    assertThat(failedOf(stale, "Catalogues")).isFalse();

    // Within the stale window the refresh is not retried.
    clock.advanceSeconds(29);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(failureCount()).isEqualTo(1);

    // After maxStaleSeconds (30 s after the failure at 50 s) the block is dropped; the next
    // request re-runs it synchronously and, with the store still down, reports it as failed.
    clock.advanceSeconds(1);
    handler.refreshDue();
    List<Map<String, Object>> dropped = handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(3);
    assertThat(failedOf(dropped, "Catalogues")).isTrue();

    // When the store recovers, the next background refresh re-runs the block — the failure
    // outcome was stored at 80 s and comes due at 80 + (60 - 10) = 130 s — and a request hits
    // fresh entries again without having waited for the store.
    store.failing = false;
    store.label = "recovered";
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(4);
    List<Map<String, Object>> recovered = handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(4);
    assertThat(failedOf(recovered, "Catalogues")).isFalse();
    assertThat(entriesOf(recovered, "Catalogues")).containsExactly(entry(ITEM, "recovered"));
    assertThat(failureCount()).isEqualTo(1);
  }

  @Test
  void disabledConfigChangesNothing() {
    PageEndpointHandler handler = handler(TenantConfiguration.CacheRefresh.DEFAULT);
    List<Map<String, Object>> first = handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(1);
    assertThat(entriesOf(first, "Catalogues")).containsExactly(entry(ITEM, "first"));

    // No refresh, ever: the block lives until the end of the boot, exactly as before feature 059.
    store.label = "second";
    clock.advanceSeconds(100_000);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(1);
    List<Map<String, Object>> second = handler.blocksOf();
    assertThat(store.calls.get()).isEqualTo(1);
    assertThat(entriesOf(second, "Catalogues")).containsExactly(entry(ITEM, "first"));
    assertThat(failureCount()).isEqualTo(0);

    // start() schedules nothing.
    FakeScheduler scheduler = new FakeScheduler();
    handler.start(scheduler);
    assertThat(scheduler.command).isNull();
  }

  @Test
  void noDataSourceChangesNothing() {
    PageEndpointHandler handler =
        new PageEndpointHandler(
            tenant(ENABLED),
            pageEndpoint(),
            null,
            new SpringTemplateEngine(),
            DatasetStatistics.none(),
            clock,
            registry);
    // Without a data source every block is reported as failed, as before feature 059.
    List<Map<String, Object>> blocks = handler.blocksOf();
    assertThat(failedOf(blocks, "Catalogues")).isTrue();
    assertThat(store.calls.get()).isEqualTo(0);

    // The refresh never runs and start() schedules nothing.
    clock.advanceSeconds(100_000);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(0);
    assertThat(failureCount()).isEqualTo(0);
    FakeScheduler scheduler = new FakeScheduler();
    handler.start(scheduler);
    assertThat(scheduler.command).isNull();
  }

  @Test
  void startSchedulesTheRefreshOnTheGivenScheduler() {
    PageEndpointHandler handler = handler(ENABLED);
    FakeScheduler scheduler = new FakeScheduler();

    handler.start(scheduler);
    assertThat(scheduler.command).isNotNull();
    assertThat(scheduler.periodSeconds).isEqualTo(PageEndpointHandler.DEFAULT_TICK_SECONDS);

    handler.close();
    assertThat(scheduler.shutdown).isTrue();
  }

  /**
   * A store stub that answers the block query with one labelled row, counts every call, and can be
   * switched to failing and to a new label.
   */
  private static final class StubStore implements QueryPort {

    private final AtomicInteger calls = new AtomicInteger();
    private volatile boolean failing;
    private volatile String label = "first";

    @Override
    public QueryResult execute(
        UserContext userContext, String query, Duration timeout, int maxResults) {
      calls.incrementAndGet();
      if (failing) {
        throw new RuntimeException("store down");
      }
      SimpleRDF rdf = new SimpleRDF();
      Map<String, RDFTerm> row = new LinkedHashMap<>();
      row.put("s", rdf.createIRI(ITEM));
      row.put("label", rdf.createLiteral(label, "nl"));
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
