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
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;
import org.apache.commons.rdf.api.Graph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Background refresher of the description cache (NFR-PERF-02, feature 048, phase 1, ADR 0075; phase
 * 2, feature 056, ADR 0084). A request should not have to wait for the store when a cached
 * description is about to expire, so this refresher reloads the entries of every tenant that
 * enables {@code cache-refresh} before their time-to-live ends: on each tick it reloads every entry
 * that is within {@code refreshAheadSeconds} of its expiry (or past it), through the reloader the
 * request that filled the entry registered with the cache. A successful reload replaces the entry
 * and starts a new freshness interval, so requests hit a fresh cache entry.
 *
 * <p>When a reload fails, the entry is kept and may still be served stale for up to {@code
 * maxStaleSeconds} after the failure (stale-if-error, RFC 5861); the failure is logged and metered
 * on the counter {@value #FAILURES_METER} tagged by tenant. After that bound the entry is dropped,
 * so the next request re-fetches from the store like any cache miss. A reload that finds the data
 * itself invalidated (a move, a removal or a resource that is no longer there) drops the entry
 * immediately, so the next request answers {@code 301}/{@code 410}/{@code 404} correctly instead of
 * being served the stale description.
 *
 * <p>Since phase 2 (feature 056, ADR 0084) a failed reload is retried within the stale window
 * instead of waiting for the drop: after each failure the next attempt is delayed exponentially — 1
 * s, 2 s, 4 s, … — capped at {@code maxBackoffSeconds}, with equal jitter (the actual delay is
 * drawn uniformly from the second half of the capped delay, so simultaneous failures do not retry
 * in lockstep). A successful reload re-puts the entry and resets the backoff. The stale-if-error
 * bound still wins: the drop check runs before the backoff check on every round, so when the
 * backoff delay would fall after {@code maxStaleSeconds}, no further attempt happens and the entry
 * is dropped at the bound.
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

  /** The backoff after the first failed reload (feature 056): one second, doubled per failure. */
  public static final long BASE_BACKOFF_SECONDS = 1;

  private static final Logger log = LoggerFactory.getLogger(CacheRefresher.class);

  private final InMemoryDescriptionCache cache;
  private final Map<String, TenantConfiguration.CacheRefresh> settings;
  private final Clock clock;
  private final MeterRegistry registry;
  private final long tickSeconds;
  private final DoubleSupplier jitter;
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
    this(cache, settings, clock, registry, tickSeconds, new Random()::nextDouble);
  }

  /**
   * Creates the refresher with the given tick and jitter source (a fixed or seeded source in tests,
   * so the backoff delays are deterministic and no test waits).
   *
   * @param cache the description cache; the refresher is inert when it is not an {@link
   *     InMemoryDescriptionCache}
   * @param settings the refresh settings of the tenants that enable {@code cache-refresh}, by
   *     tenant id; empty when no tenant enables it
   * @param clock the clock that times the refresh rounds; the same clock that timestamps the
   *     cache's entries
   * @param registry the meter registry for the failure counter; {@code null} meters nothing
   * @param tickSeconds the interval between two refresh rounds, in seconds
   * @param jitter supplies the jitter of the backoff delay, a double in {@code [0, 1)}
   */
  public CacheRefresher(
      DescriptionCache cache,
      Map<String, TenantConfiguration.CacheRefresh> settings,
      Clock clock,
      MeterRegistry registry,
      long tickSeconds,
      DoubleSupplier jitter) {
    this.cache = cache instanceof InMemoryDescriptionCache inMemory ? inMemory : null;
    this.settings = Map.copyOf(Objects.requireNonNull(settings, "settings"));
    this.clock = Objects.requireNonNull(clock, "clock");
    this.registry = registry;
    this.tickSeconds = tickSeconds;
    this.jitter = Objects.requireNonNull(jitter, "jitter");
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
        // Stale-if-error: the entry may be served stale up to maxStaleSeconds after the first
        // failed reload, then it is dropped. The drop check runs before the backoff check, so the
        // bound wins even when the backoff delay would fall after it (feature 056, ADR 0084).
        if (now >= failedAt + setting.maxStaleSeconds() * 1000) {
          cache.evict(key);
          log.debug("Dropped the stale cache entry {} after a failed refresh", key);
          continue;
        }
        Long nextAttemptAt = entry.nextAttemptAtMillis();
        if (nextAttemptAt != null && now < nextAttemptAt) {
          // Backing off: the next attempt is not due yet.
          continue;
        }
        reload(key, entry, now, setting);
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
      // Stale-if-error: keep the entry, count the failure and schedule the next attempt with an
      // exponential backoff and jitter (feature 056, ADR 0084); the stale bound does not move. Log
      // and meter the failure.
      int failures = entry.consecutiveFailures() + 1;
      long backoffMillis = backoffMillis(failures, setting.maxBackoffSeconds(), jitter);
      cache.markRefreshFailed(key, now, now + backoffMillis);
      log.warn(
          "Background refresh of {} failed (attempt {}); the stale entry may be served for at most"
              + " {} more seconds, next attempt in {} ms: {}",
          key,
          failures,
          setting.maxStaleSeconds(),
          backoffMillis,
          failure.toString());
      if (registry != null) {
        registry.counter(FAILURES_METER, "tenant", key.tenantId()).increment();
      }
    }
  }

  /**
   * The delay before the next refresh attempt after {@code consecutiveFailures} failed attempts
   * (feature 056, ADR 0084): exponential from {@value #BASE_BACKOFF_SECONDS} second, doubling per
   * failure, capped at {@code maxBackoffSeconds}, with equal jitter — the actual delay is drawn
   * uniformly from the second half of the capped delay, so it always lies in {@code [cap/2, cap]}
   * and simultaneous failures do not retry in lockstep.
   *
   * @param consecutiveFailures the number of consecutive failed attempts, at least 1
   * @param maxBackoffSeconds the configured cap of the delay, in seconds
   * @param jitter supplies a double in {@code [0, 1)}; {@code 0} gives the lower bound, a value
   *     approaching 1 the cap
   * @return the delay in milliseconds
   */
  static long backoffMillis(
      int consecutiveFailures, long maxBackoffSeconds, DoubleSupplier jitter) {
    long capSeconds = BASE_BACKOFF_SECONDS;
    for (int failure = 1;
        failure < consecutiveFailures
            && capSeconds < maxBackoffSeconds
            && capSeconds < Long.MAX_VALUE / 2;
        failure++) {
      capSeconds = Math.min(capSeconds * 2, maxBackoffSeconds);
    }
    capSeconds = Math.min(capSeconds, maxBackoffSeconds);
    long capMillis = capSeconds * 1000;
    long lowerMillis = capMillis / 2;
    long drawn = lowerMillis + (long) (jitter.getAsDouble() * (capMillis - lowerMillis + 1));
    return Math.max(lowerMillis, Math.min(capMillis, drawn));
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
