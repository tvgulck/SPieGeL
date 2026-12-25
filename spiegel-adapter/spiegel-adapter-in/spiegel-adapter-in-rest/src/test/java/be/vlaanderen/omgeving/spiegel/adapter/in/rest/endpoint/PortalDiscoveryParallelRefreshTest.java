package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Tests of the background refresh of the portal discovery running through the bounded,
 * deadline-prioritised worker pool (FR-HTML-08, feature 026; refresh since feature 059, ADR 0087;
 * parallel since feature 077, NFR-PERF-02 phase 5, ADR 0105). The discovery is this cache's single
 * cached value, so a round has at most one due reload and the bound and the order apply trivially;
 * these tests pin that the round runs its reload on the worker pool, that a round after {@code
 * close()} degrades to a serial reload instead of failing, and that an escaping {@code Error} is
 * logged and never suppresses the next rounds. The pre-existing behaviour — refresh-ahead,
 * stale-if-error, drop, failure metering, the inert refresh of a deployment without {@code
 * cache-refresh} — is pinned by {@link PortalDiscoveryRefreshTest}, which stays green unchanged.
 * Every test runs on a manual clock, so no test waits.
 */
class PortalDiscoveryParallelRefreshTest {

  private static final String DISCOVERED = "https://data.discovered.example.org/";

  /** The worker-thread name prefix of the discovery refresh pool (ADR 0105). */
  private static final String WORKER_PREFIX = "spiegel-portal-discovery-refresh-worker-";

  /** ttl 60 s, refresh 10 s ahead of the expiry, stale-if-error 30 s, max backoff 60 s. */
  private static final TenantConfiguration.CacheRefresh ENABLED =
      new TenantConfiguration.CacheRefresh(true, 60, 10, 30, 60);

  private final MutableClock clock = new MutableClock();
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final List<PortalEndpointHandler> handlers = new ArrayList<>();

  @AfterEach
  void closeHandlers() {
    handlers.forEach(PortalEndpointHandler::close);
  }

  private PortalEndpointHandler handler(
      QueryPort store, TenantConfiguration.CacheRefresh cacheRefresh) {
    PortalEndpointHandler handler =
        new PortalEndpointHandler(
            tenant(cacheRefresh),
            portalEndpoint(),
            List.of(),
            new DataSourceBinding(store, Duration.ofSeconds(10), 1000),
            new SpringTemplateEngine(),
            clock,
            registry);
    handlers.add(handler);
    return handler;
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

  /** One titled row, the answer of the catalogue query of the stubs. */
  private static QueryResult catalogueRow(String title) {
    SimpleRDF rdf = new SimpleRDF();
    Map<String, RDFTerm> row = new LinkedHashMap<>();
    row.put("s", rdf.createIRI(DISCOVERED));
    row.put("title", rdf.createLiteral(title));
    row.put("description", rdf.createLiteral("d1"));
    return QueryResult.select(List.of(row));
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
  void theRefreshRoundRunsOnTheBoundedWorkerPool() {
    AtomicInteger calls = new AtomicInteger();
    AtomicBoolean refreshing = new AtomicBoolean();
    List<String> threads = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          threads.add(Thread.currentThread().getName());
          return catalogueRow(refreshing.get() ? "second" : "first");
        };
    PortalEndpointHandler handler = handler(store, ENABLED);
    // The first request runs the discovery on the calling thread and caches it.
    assertThat(handler.discoveredDomains()).containsExactly(domain(DISCOVERED, "first", "d1"));
    String callingThread = Thread.currentThread().getName();
    assertThat(threads.get(0)).isEqualTo(callingThread);

    refreshing.set(true);
    clock.advanceSeconds(50);
    handler.refreshDue();

    assertThat(calls.get()).isEqualTo(2);
    // The reload ran on a worker of the bounded pool, not on the calling thread.
    assertThat(threads.get(1)).startsWith(WORKER_PREFIX);
    assertThat(handler.discoveredDomains()).containsExactly(domain(DISCOVERED, "second", "d1"));
    assertThat(handler.discoveryFailed()).isFalse();
    assertThat(failureCount()).isEqualTo(0);
  }

  @Test
  void aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing() {
    AtomicInteger calls = new AtomicInteger();
    List<String> threads = Collections.synchronizedList(new ArrayList<>());
    QueryPort store =
        (userContext, query, timeout, maxResults) -> {
          calls.incrementAndGet();
          threads.add(Thread.currentThread().getName());
          return catalogueRow("first");
        };
    PortalEndpointHandler handler = handler(store, ENABLED);
    handler.discoveredDomains();
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(calls.get()).isEqualTo(2);
    assertThat(threads.get(1)).startsWith(WORKER_PREFIX);

    handler.close();

    // The next window opens at 100 s; a round after the close still reloads, on the calling
    // thread.
    clock.advanceSeconds(50);
    handler.refreshDue();

    assertThat(calls.get()).isEqualTo(3);
    assertThat(threads.get(2)).isEqualTo(Thread.currentThread().getName());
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
          return catalogueRow(refreshing.get() ? "second" : "first");
        };
    PortalEndpointHandler handler = handler(store, ENABLED);
    handler.discoveredDomains();

    // The refresh lets an Error escape: the round returns normally, the discovery is unchanged and
    // nothing is metered — an Error is not a store failure.
    erroring.set(true);
    refreshing.set(true);
    clock.advanceSeconds(50);
    handler.refreshDue();
    assertThat(handler.discoveredDomains()).containsExactly(domain(DISCOVERED, "first", "d1"));
    assertThat(handler.discoveryFailed()).isFalse();
    assertThat(failureCount()).isEqualTo(0);

    // The discovery is still due (the Error marked no failure), so the next round retries and
    // recovers.
    erroring.set(false);
    handler.refreshDue();
    assertThat(handler.discoveredDomains()).containsExactly(domain(DISCOVERED, "second", "d1"));
    assertThat(handler.discoveryFailed()).isFalse();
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
