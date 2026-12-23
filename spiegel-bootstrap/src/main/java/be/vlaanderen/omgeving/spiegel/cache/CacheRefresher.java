package be.vlaanderen.omgeving.spiegel.cache;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache.CacheKey;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.commons.rdf.api.Graph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Background refresher of the description cache (NFR-PERF-02, feature 048, phase 1, ADR 0075). A
 * request should not have to wait for the store when a cached description is about to expire, so
 * this refresher reloads the entries of every tenant that enables {@code cache-refresh} before
 * their time-to-live ends: on each tick it reloads every entry that is within {@code
 * refreshAheadSeconds} of its expiry (or past it), through the reloader the request that filled the
 * entry registered with the cache. A successful reload replaces the entry and starts a new
 * freshness interval, so requests hit a fresh cache entry.
 *
 * <p>When a reload fails, the entry is kept and may still be served stale for up to {@code
 * maxStaleSeconds} after the failure (stale-if-error, RFC 5861); the failure is logged and metered
 * on the counter {@value #FAILURES_METER} tagged by tenant. After that bound the entry is dropped,
 * so the next request re-fetches from the store like any cache miss. A reload that finds the data
 * itself invalidated (a move, a removal or a resource that is no longer there) drops the entry
 * immediately, so the next request answers {@code 301}/{@code 410}/{@code 404} correctly instead of
 * being served the stale description. Within the stale window the refresh is not retried (phase 1
 * keeps the state machine small and spares a down store); the next request after the drop
 * re-fetches and re-caches.
 *
 * <p>The refresher is inert unless at least one tenant enables {@code cache-refresh} and the cache
 * is an {@link InMemoryDescriptionCache}: {@link #start()} then schedules nothing and {@link
 * #refreshDue()} does nothing, so a deployment that configures none behaves exactly as before
 * feature 048. Entries stored without a reloader are never refreshed and never dropped.
 */
public class CacheRefresher implements AutoCloseable {

  /** The counter of failed background refreshes, tagged by tenant (feature 048, ADR 0075). */
  public static final String FAILURES_METER = "spiegel.cache.refresh.failures";

  /** The default interval between two refresh rounds (feature 048): one second. */
  public static final long DEFAULT_TICK_SECONDS = 1;

  private static final Logger log = LoggerFactory.getLogger(CacheRefresher.class);

  private final InMemoryDescriptionCache cache;
  private final Map<String, TenantConfiguration.CacheRefresh> settings;
  private final Clock clock;
  private final MeterRegistry registry;
  private final long tickSeconds;
  private ScheduledExecutorService scheduler;

  /**
   * Creates the refresher with the default tick of {@value #DEFAULT_TICK_SECONDS} second.
   *
   * @param cache the description cache; the refresher is inert when it is not an {@link
   *     InMemoryDescriptionCache}
   * @param settings the refresh settings of the tenants that enable {@code cache-refresh}, by
   *     tenant id; empty when no tenant enables it
   * @param clock the clock that times the refresh rounds; the same clock that timestamps the
   *     cache's entries
   * @param registry the meter registry for the failure counter; {@code null} meters nothing
   */
  public CacheRefresher(
      DescriptionCache cache,
      Map<String, TenantConfiguration.CacheRefresh> settings,
      Clock clock,
      MeterRegistry registry) {
    this(cache, settings, clock, registry, DEFAULT_TICK_SECONDS);
  }

  /**
   * Creates the refresher with the given tick.
   *
   * @param cache the description cache; the refresher is inert when it is not an {@link
   *     InMemoryDescriptionCache}
   * @param settings the refresh settings of the tenants that enable {@code cache-refresh}, by
   *     tenant id; empty when no tenant enables it
   * @param clock the clock that times the refresh rounds; the same clock that timestamps the
   *     cache's entries
   * @param registry the meter registry for the failure counter; {@code null} meters nothing
   * @param tickSeconds the interval between two refresh rounds, in seconds
   */
  public CacheRefresher(
      DescriptionCache cache,
      Map<String, TenantConfiguration.CacheRefresh> settings,
      Clock clock,
      MeterRegistry registry,
      long tickSeconds) {
    this.cache = cache instanceof InMemoryDescriptionCache inMemory ? inMemory : null;
    this.settings = Map.copyOf(Objects.requireNonNull(settings, "settings"));
    this.clock = Objects.requireNonNull(clock, "clock");
    this.registry = registry;
    this.tickSeconds = tickSeconds;
  }

  /** Whether this refresher has anything to refresh: an in-memory cache and an enabled tenant. */
  public boolean isEnabled() {
    return cache != null && !settings.isEmpty();
  }

  /**
   * Starts the background refresh on a new daemon thread; no-op when no tenant enables {@code
   * cache-refresh} or the cache does not support it, so nothing changes for a deployment that
   * configures none.
   */
  public void start() {
    if (!isEnabled()) {
      return;
    }
    start(
        Executors.newSingleThreadScheduledExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "spiegel-cache-refresh");
              thread.setDaemon(true);
              return thread;
            }));
  }

  /**
   * Starts the background refresh on the given scheduler (a fake or manual one in tests, so no real
   * waiting is needed); no-op when the refresher is not enabled.
   */
  public void start(ScheduledExecutorService scheduler) {
    if (!isEnabled()) {
      return;
    }
    this.scheduler = scheduler;
    scheduler.scheduleWithFixedDelay(
        this::refreshDueSafely, tickSeconds, tickSeconds, TimeUnit.SECONDS);
  }

  /**
   * One refresh round: reloads every due entry of every enabled tenant and drops the entries whose
   * stale-if-error bound has passed. Called by the scheduler on each tick; public so a test can
   * invoke it directly with a manual clock, without waiting.
   */
  public void refreshDue() {
    if (cache == null) {
      return;
    }
    long now = clock.millis();
    for (Map.Entry<CacheKey, InMemoryDescriptionCache.Entry> candidate :
        cache.entries().entrySet()) {
      CacheKey key = candidate.getKey();
      TenantConfiguration.CacheRefresh setting = settings.get(key.tenantId());
      if (setting == null) {
        continue;
      }
      InMemoryDescriptionCache.Entry entry = candidate.getValue();
      if (entry.reloader() == null) {
        continue;
      }
      Long failedAt = entry.failedAtMillis();
      if (failedAt != null) {
        // Stale-if-error: the entry may be served stale up to maxStaleSeconds after the failed
        // reload, then it is dropped. No retry within the window (phase 1, ADR 0075).
        if (now >= failedAt + setting.maxStaleSeconds() * 1000) {
          cache.evict(key);
          log.debug("Dropped the stale cache entry {} after a failed refresh", key);
        }
        continue;
      }
      long refreshFrom =
          entry.storedAtMillis() + (setting.ttlSeconds() - setting.refreshAheadSeconds()) * 1000;
      if (now < refreshFrom) {
        continue;
      }
      reload(key, entry, now, setting);
    }
  }

  /** Reloads one due entry through its reloader and stores the result back into the cache. */
  private void reload(
      CacheKey key,
      InMemoryDescriptionCache.Entry entry,
      long now,
      TenantConfiguration.CacheRefresh setting) {
    try {
      Graph fresh = entry.reloader().get();
      cache.put(key, fresh, entry.reloader());
      log.debug("Background refresh of {} stored a fresh description", key);
    } catch (MovedException | RemovedException | ResourceNotFoundException invalid) {
      // The data itself invalidated the entry: drop it, so the next request re-fetches and answers
      // 301/410/404 correctly instead of being served the stale description.
      cache.evict(key);
      log.debug("Background refresh of {} found the entry no longer valid: {}", key, invalid);
    } catch (RuntimeException failure) {
      // Stale-if-error: keep the entry, mark the first failure (the bound does not move), log and
      // meter the failure.
      cache.markRefreshFailed(key, now);
      log.warn(
          "Background refresh of {} failed; the stale entry may be served for at most {} more"
              + " seconds: {}",
          key,
          setting.maxStaleSeconds(),
          failure.toString());
      if (registry != null) {
        registry.counter(FAILURES_METER, "tenant", key.tenantId()).increment();
      }
    }
  }

  /** One refresh round that never throws: a failing round must not suppress the next ticks. */
  private void refreshDueSafely() {
    try {
      refreshDue();
    } catch (RuntimeException failure) {
      log.warn("Background cache refresh round failed: {}", failure.toString());
    }
  }

  /** Stops the background refresh. */
  @Override
  public void close() {
    if (scheduler != null) {
      scheduler.shutdown();
    }
  }
}
