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
 * Tests of the background refresh of the portal discovery (FR-HTML-08, feature 026; refresh since
 * feature 059, NFR-PERF-02 phase 3, ADR 0087): when the tenant enables {@code cache-refresh}, the
 * cached catalogue discovery is re-run ahead of its expiry so a request hits fresh domains; a
 * failed re-run keeps serving the previous discovery (stale-if-error), is logged and metered on
 * {@code spiegel.cache.refresh.failures}, and is dropped after {@code maxStaleSeconds}; without
 * {@code cache-refresh} nothing changes. Every test runs on a manual clock and invokes the refresh
 * directly or through a fake scheduler, so no test waits.
 */
class PortalDiscoveryRefreshTest {

  private static final String DISCOVERED = "https://data.discovered.example.org/";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh ENABLED =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

  private final MutableClock clock = new MutableClock();
  private final StubStore store = new StubStore();
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

  private PortalEndpointHandler handler(TenantConfiguration.CacheRefresh cacheRefresh) {
    return new PortalEndpointHandler(
        tenant(cacheRefresh),
        portalEndpoint(),
        List.of(),
        new DataSourceBinding(store, Duration.ofSeconds(10), 1000),
        new SpringTemplateEngine(),
        clock,
        registry);
  }

  private static EndpointConfiguration portalEndpoint() {
    return new EndpointConfiguration(EndpointConfiguration.Kind.PORTAL, "/portal", null, 0, null);
  }

  /**
   * An umbrella tenant with only its base, host, default data source, the catalogue portal source
   * and query, and the given cache-refresh settings.
   */
  private static TenantConfiguration tenant(TenantConfiguration.CacheRefresh cacheRefresh) {
    return new TenantConfiguration(
        "example",
        URI.create("https://portal.example.org"),
        "portal.example.org",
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
        TenantConfiguration.PORTAL_SOURCE_CATALOGUE,
        "SELECT ?s ?title ?description WHERE { ?s a ?t }",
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

  private static Map<String, String> domain(String url, String name, String description) {
    Map<String, String> domain = new LinkedHashMap<>();
    domain.put("url", url);
    domain.put("name", name);
    domain.put("description", description);
    return domain;
  }

  /** The number of failed background refreshes metered for the tenant. */
  private double failureCount() {
    Counter counter =
        registry.find(MetricsRecorder.CACHE_REFRESH_FAILURES).tag("tenant", "example").counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  void refreshesAheadOfExpiry() {
    PortalEndpointHandler handler = handler(ENABLED);
    // The first request runs the discovery and caches it.
    List<Map<String, String>> first = handler.discoveredDomains();
    assertThat(store.calls.get()).isEqualTo(1);
    assertThat(first).containsExactly(domain(DISCOVERED, "first", "d1"));
    assertThat(handler.discoveryFailed()).isFalse();

    // Not yet due: the refresh window opens at storedAt + (ttl - refreshAhead) = 50 s.
    store.title = "second";
    clock.advanceSeconds(49);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(1);

    // Due at 50 s: the discovery is re-run ahead of the expiry, so a request hits fresh domains.
    clock.advanceSeconds(1);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(2);
    List<Map<String, String>> second = handler.discoveredDomains();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(second).containsExactly(domain(DISCOVERED, "second", "d1"));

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
    PortalEndpointHandler handler = handler(ENABLED);
    handler.discoveredDomains();
    assertThat(store.calls.get()).isEqualTo(1);

    // The refresh at 50 s fails and the previous discovery is still served (stale-if-error).
    store.failing = true;
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(failureCount()).isEqualTo(1);
    List<Map<String, String>> stale = handler.discoveredDomains();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(stale).containsExactly(domain(DISCOVERED, "first", "d1"));
    assertThat(handler.discoveryFailed()).isFalse();

    // Within the stale window the refresh is not retried.
    clock.advanceSeconds(29);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(2);
    assertThat(failureCount()).isEqualTo(1);

    // After maxStaleSeconds (30 s after the failure at 50 s) the discovery is dropped; the next
    // request re-runs it synchronously and, with the store still down, falls back to an empty
    // discovery with the failure note.
    clock.advanceSeconds(1);
    handler.refreshDue();
    List<Map<String, String>> dropped = handler.discoveredDomains();
    assertThat(store.calls.get()).isEqualTo(3);
    assertThat(dropped).isEmpty();
    assertThat(handler.discoveryFailed()).isTrue();

    // When the store recovers, the next background refresh re-runs the discovery — the failed
    // discovery was stored at 80 s and comes due at 80 + (60 - 10) = 130 s — and a request hits
    // fresh domains again without having waited for the store.
    store.failing = false;
    store.title = "recovered";
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(4);
    List<Map<String, String>> recovered = handler.discoveredDomains();
    assertThat(store.calls.get()).isEqualTo(4);
    assertThat(recovered).containsExactly(domain(DISCOVERED, "recovered", "d1"));
    assertThat(handler.discoveryFailed()).isFalse();
    assertThat(failureCount()).isEqualTo(1);
  }

  @Test
  void disabledConfigChangesNothing() {
    PortalEndpointHandler handler = handler(TenantConfiguration.CacheRefresh.DEFAULT);
    List<Map<String, String>> first = handler.discoveredDomains();
    assertThat(store.calls.get()).isEqualTo(1);
    assertThat(first).containsExactly(domain(DISCOVERED, "first", "d1"));

    // No refresh, ever: the discovery lives until the end of the boot, as before feature 059.
    store.title = "second";
    clock.advanceSeconds(100_000);
    handler.refreshDue();
    assertThat(store.calls.get()).isEqualTo(1);
    assertThat(handler.discoveredDomains()).containsExactly(domain(DISCOVERED, "first", "d1"));
    assertThat(store.calls.get()).isEqualTo(1);
    assertThat(failureCount()).isEqualTo(0);

    // start() schedules nothing.
    FakeScheduler scheduler = new FakeScheduler();
    handler.start(scheduler);
    assertThat(scheduler.command).isNull();
  }

  @Test
  void noDataSourceChangesNothing() {
    PortalEndpointHandler handler =
        new PortalEndpointHandler(
            tenant(ENABLED),
            portalEndpoint(),
            List.of(),
            null,
            new SpringTemplateEngine(),
            clock,
            registry);
    // Without a data source the discovery is empty with the failure note, as before feature 059.
    assertThat(handler.discoveredDomains()).isEmpty();
    assertThat(handler.discoveryFailed()).isTrue();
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
    PortalEndpointHandler handler = handler(ENABLED);
    FakeScheduler scheduler = new FakeScheduler();

    handler.start(scheduler);
    assertThat(scheduler.command).isNotNull();
    assertThat(scheduler.periodSeconds).isEqualTo(PortalEndpointHandler.DEFAULT_TICK_SECONDS);

    handler.close();
    assertThat(scheduler.shutdown).isTrue();
  }

  /**
   * A store stub that answers the portal query with one titled row, counts every call, and can be
   * switched to failing and to a new title.
   */
  private static final class StubStore implements QueryPort {

    private final AtomicInteger calls = new AtomicInteger();
    private volatile boolean failing;
    private volatile String title = "first";

    @Override
    public QueryResult execute(
        UserContext userContext, String query, Duration timeout, int maxResults) {
      calls.incrementAndGet();
      if (failing) {
        throw new RuntimeException("store down");
      }
      SimpleRDF rdf = new SimpleRDF();
      Map<String, RDFTerm> row = new LinkedHashMap<>();
      row.put("s", rdf.createIRI(DISCOVERED));
      row.put("title", rdf.createLiteral(title));
      row.put("description", rdf.createLiteral("d1"));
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
