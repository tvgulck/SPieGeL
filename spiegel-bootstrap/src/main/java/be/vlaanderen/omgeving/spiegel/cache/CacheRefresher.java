package be.vlaanderen.omgeving.spiegel.cache;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache.CacheKey;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.DoubleSupplier;
import org.apache.commons.rdf.api.Graph;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Background refresher of the description cache (NFR-PERF-02, feature 048, phase 1, ADR 0075; phase
 * 2, feature 056, ADR 0084; phase 4, feature 069, ADR 0097). A request should not have to wait for
 * the store when a cached description is about to expire, so this refresher reloads the entries of
 * every tenant that enables {@code cache-refresh} before their time-to-live ends: on each tick it
 * reloads every entry that is within {@code refreshAheadSeconds} of its expiry (or past it),
 * through the reloader the request that filled the entry registered with the cache. A successful
 * reload replaces the entry and starts a new freshness interval, so requests hit a fresh cache
 * entry.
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
 * <p>Since phase 4 (feature 069, ADR 0097) a round no longer reloads its due entries serially on
 * the scheduler thread: it reloads them on a bounded pool of daemon workers — {@value
 * #DEFAULT_PARALLELISM} by default, a module-local constant of this class rather than a tenant
 * setting — so one slow store no longer delays every other entry. A round waits for its slowest
 * reload, not for the sum of them, and that wait stays bounded by the data-source timeout of the
 * store, which bounds every single reload, exactly as a serial round was bounded. The due entries
 * are reloaded in the order of their deadline — the expiry of a fresh entry, the stale-if-error
 * bound of a failed one — so the entry that needs attention first is reloaded first when the due
 * entries outnumber the workers. The tick, the refresh-ahead window, the backoff with jitter, the
 * stale-if-error bound and the failure metering are unchanged, and a round still returns only when
 * all of its reloads are done, so the policy decisions of a round stay sequential and
 * deterministic.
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

  /**
   * The default maximum number of due entries reloaded in parallel (feature 069, ADR 0097): four.
   * Module-local on purpose: the parallelism bounds the load one deployment puts on its stores, so
   * it is a deployment-wide knob of the bootstrap, not a per-tenant policy of the shared {@code
   * CacheRefresh} group record.
   */
  public static final int DEFAULT_PARALLELISM = 4;

  private static final Logger log = LoggerFactory.getLogger(CacheRefresher.class);

  private final InMemoryDescriptionCache cache;
  private final Map<String, TenantConfiguration.CacheRefresh> settings;
  private final Clock clock;
  private final MeterRegistry registry;
  private final long tickSeconds;
  private final DoubleSupplier jitter;
  private final int parallelism;
  private volatile ExecutorService reloadExecutor;
  private ScheduledExecutorService scheduler;

  /**
   * Creates the refresher with the default tick of {@value #DEFAULT_TICK_SECONDS} second and the
   * default parallelism of {@value #DEFAULT_PARALLELISM} reloads.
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
   * Creates the refresher with the default tick of {@value #DEFAULT_TICK_SECONDS} second, the
   * default jitter source and the given parallelism (feature 071, ADR 0099): the overload the
   * bootstrap wiring uses to pass the configured {@code cache-refresh-parallelism} through.
   *
   * @param cache the description cache; the refresher is inert when it is not an {@link
   *     InMemoryDescriptionCache}
   * @param settings the refresh settings of the tenants that enable {@code cache-refresh}, by
   *     tenant id; empty when no tenant enables it
   * @param clock the clock that times the refresh rounds; the same clock that timestamps the
   *     cache's entries
   * @param registry the meter registry for the failure counter; {@code null} meters nothing
   * @param parallelism the maximum number of due entries reloaded at the same time, at least 1;
   *     {@value #DEFAULT_PARALLELISM} when not configured
   */
  public CacheRefresher(
      DescriptionCache cache,
      Map<String, TenantConfiguration.CacheRefresh> settings,
      Clock clock,
      MeterRegistry registry,
      int parallelism) {
    this(
        cache,
        settings,
        clock,
        registry,
        DEFAULT_TICK_SECONDS,
        new Random()::nextDouble,
        parallelism);
  }

  /**
   * Creates the refresher with the given tick and the default parallelism of {@value
   * #DEFAULT_PARALLELISM} reloads.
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
   * so the backoff delays are deterministic and no test waits), and the default parallelism of
   * {@value #DEFAULT_PARALLELISM} reloads.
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
    this(cache, settings, clock, registry, tickSeconds, jitter, DEFAULT_PARALLELISM);
  }

  /**
   * Creates the refresher with the given tick, jitter source and parallelism (feature 069, ADR
   * 0097).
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
   * @param parallelism the maximum number of due entries reloaded at the same time, at least 1;
   *     {@value #DEFAULT_PARALLELISM} in the bootstrap wiring
   */
  public CacheRefresher(
      DescriptionCache cache,
      Map<String, TenantConfiguration.CacheRefresh> settings,
      Clock clock,
      MeterRegistry registry,
      long tickSeconds,
      DoubleSupplier jitter,
      int parallelism) {
    if (parallelism < 1) {
      throw new IllegalArgumentException("parallelism must be at least 1: " + parallelism);
    }
    this.cache = cache instanceof InMemoryDescriptionCache inMemory ? inMemory : null;
    this.settings = Map.copyOf(Objects.requireNonNull(settings, "settings"));
    this.clock = Objects.requireNonNull(clock, "clock");
    this.registry = registry;
    this.tickSeconds = tickSeconds;
    this.jitter = Objects.requireNonNull(jitter, "jitter");
    this.parallelism = parallelism;
  }

  /** Whether this refresher has anything to refresh: an in-memory cache and an enabled tenant. */
  public boolean isEnabled() {
    return cache != null && !settings.isEmpty();
  }

  /**
   * The maximum number of due entries reloaded at the same time (feature 069, ADR 0097; configured
   * since feature 071, ADR 0099); exposed for tests and operational wiring.
   */
  public int parallelism() {
    return parallelism;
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
   * invoke it directly with a manual clock, without waiting. Since phase 4 (feature 069, ADR 0097)
   * the due reloads run on the bounded worker pool, most urgent first, and the round returns when
   * all of them are done.
   */
  public void refreshDue() {
    if (cache == null) {
      return;
    }
    long now = clock.millis();
    List<DueReload> due = new ArrayList<>();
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
        // A failed entry is prioritised by its stale-if-error bound: the moment by which it must
        // have been reloaded or dropped (feature 069, ADR 0097).
        due.add(new DueReload(key, entry, setting, failedAt + setting.maxStaleSeconds() * 1000));
        continue;
      }
      long refreshFrom =
          entry.storedAtMillis() + (setting.ttlSeconds() - setting.refreshAheadSeconds()) * 1000;
      if (now < refreshFrom) {
        continue;
      }
      // A fresh entry is prioritised by its expiry (feature 069, ADR 0097).
      due.add(
          new DueReload(key, entry, setting, entry.storedAtMillis() + setting.ttlSeconds() * 1000));
    }
    reloadAll(due, now);
  }

  /**
   * Reloads the due entries of one round on the bounded worker pool and returns when all of them
   * are done (feature 069, ADR 0097). The entries are submitted most urgent first — the lowest
   * deadline first, ties broken by the cache key so the order is deterministic — so when the due
   * entries outnumber the workers, the entries whose expiry (or stale bound) comes first are
   * reloaded first. A round waits for its slowest reload, never for the sum of them; that wait
   * stays bounded by the data-source timeout of the store, which bounds every single reload. All
   * policy decisions of the round (the drop checks, the backoff, the failure marking) use the
   * round's own {@code now}, so they stay sequential and deterministic.
   */
  private void reloadAll(List<DueReload> due, long now) {
    if (due.isEmpty()) {
      return;
    }
    due.sort(
        Comparator.comparingLong(DueReload::deadlineMillis)
            .thenComparing(dueReload -> dueReload.key().toString()));
    List<Callable<Void>> tasks = new ArrayList<>(due.size());
    for (DueReload dueReload : due) {
      tasks.add(
          () -> {
            reload(dueReload.key(), dueReload.entry(), now, dueReload.setting());
            return null;
          });
    }
    try {
      List<Future<Void>> futures = reloadExecutor().invokeAll(tasks);
      for (int index = 0; index < futures.size(); index++) {
        try {
          futures.get(index).get();
        } catch (ExecutionException failure) {
          // reload() catches every RuntimeException of a reloader itself; whatever surfaces here is
          // an Error, which is logged so that it neither passes unnoticed nor suppresses the next
          // ticks.
          Throwable cause = failure.getCause() == null ? failure : failure.getCause();
          log.warn("Background refresh of {} failed unexpectedly: {}", due.get(index).key(), cause);
        }
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      log.warn("Background cache refresh round interrupted: {}", interrupted.toString());
    } catch (RejectedExecutionException stopped) {
      // The refresher was closed while a round was due: degrade to serial reloads on the calling
      // thread rather than failing the round.
      log.warn("Background cache refresh is closed; reloading serially: {}", stopped.toString());
      for (DueReload dueReload : due) {
        reload(dueReload.key(), dueReload.entry(), now, dueReload.setting());
      }
    }
  }

  /**
   * The executor the due reloads run on (feature 069, ADR 0097): a pool of {@link #parallelism}
   * daemon threads named {@code spiegel-cache-refresh-worker-N}, created on the first round that
   * has due reloads — so a deployment that enables no cache refresh, or has no due entry yet,
   * starts no worker thread. One pool serves all rounds; {@link #close()} stops it.
   */
  private ExecutorService reloadExecutor() {
    ExecutorService executor = reloadExecutor;
    if (executor == null) {
      synchronized (this) {
        executor = reloadExecutor;
        if (executor == null) {
          AtomicInteger workerIds = new AtomicInteger();
          executor =
              Executors.newFixedThreadPool(
                  parallelism,
                  runnable -> {
                    Thread thread =
                        new Thread(
                            runnable,
                            "spiegel-cache-refresh-worker-" + workerIds.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                  });
          reloadExecutor = executor;
        }
      }
    }
    return executor;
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

  /**
   * Stops the background refresh: the scheduler of the rounds and the worker pool of the reloads.
   */
  @Override
  public void close() {
    if (scheduler != null) {
      scheduler.shutdown();
    }
    ExecutorService executor = reloadExecutor;
    if (executor != null) {
      executor.shutdown();
    }
  }

  /**
   * One due entry of a round (feature 069, ADR 0097): the entry to reload, the refresh settings of
   * its tenant and the deadline that prioritises it — the expiry of a fresh entry, the
   * stale-if-error bound of a failed one.
   */
  private record DueReload(
      CacheKey key,
      InMemoryDescriptionCache.Entry entry,
      TenantConfiguration.CacheRefresh setting,
      long deadlineMillis) {}
}
