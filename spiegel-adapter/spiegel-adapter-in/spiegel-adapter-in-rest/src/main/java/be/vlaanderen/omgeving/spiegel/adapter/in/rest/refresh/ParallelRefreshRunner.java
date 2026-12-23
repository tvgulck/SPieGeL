package be.vlaanderen.omgeving.spiegel.adapter.in.rest.refresh;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bounded, prioritised parallel execution of the due reloads of one background refresh round
 * (NFR-PERF-02, feature 077, ADR 0105). The web adapter's per-boot caches — the front-page blocks
 * (feature 059, ADR 0087), the portal discovery (feature 059, ADR 0087) and the derived dataset
 * statistics (feature 056, ADR 0084) — each run their refresh round on their own daemon scheduler;
 * this runner gives every round the same bounded parallelism and deadline prioritisation that
 * feature 069 (ADR 0097) gave the bootstrap's description cache, so one slow source no longer
 * delays the other due reloads of the round.
 *
 * <p>The round's policy stays on the calling thread: the cache owner collects its due reloads as
 * {@link DueReload}s — each with the deadline that prioritises it (the expiry of the cached
 * content) and a key that breaks deadline ties deterministically — and calls {@link #runAll(List)}.
 * The runner sorts the due reloads by ascending deadline, submits them to a bounded pool of daemon
 * workers and returns when all of them are done, so a round waits for its slowest reload, not for
 * the sum of them, and that wait stays bounded by the data-source timeout, which bounds every
 * single reload exactly as it bounded a serial round. A reload that lets an {@code Error} escape is
 * logged rather than swallowed and never suppresses the next ticks; a round that runs after {@link
 * #close()} degrades to serial reloads on the calling thread instead of failing.
 *
 * <p>The worker pool is created lazily on the first round that has due reloads — so a deployment
 * that enables no cache refresh, or has no due reload yet, starts no worker thread — is shared by
 * all rounds of the same runner and is shut down by {@link #close()}. The parallelism is a
 * module-local documented default ({@value #DEFAULT_PARALLELISM}), not a tenant setting: no
 * component is added to the shared configuration records and no {@code application.yml} key is
 * introduced.
 */
public class ParallelRefreshRunner implements AutoCloseable {

  /**
   * The default maximum number of due reloads executed at the same time (feature 077, ADR 0105):
   * four. Module-local on purpose: the parallelism bounds the load one deployment puts on its
   * stores, so it is a deployment-wide knob of the web adapter, not a per-tenant policy of the
   * shared {@code CacheRefresh} group record. The same value as the bootstrap's {@code
   * CacheRefresher.DEFAULT_PARALLELISM} of feature 069 (ADR 0097), which the web adapter cannot
   * reference (module direction).
   */
  public static final int DEFAULT_PARALLELISM = 4;

  private static final Logger log = LoggerFactory.getLogger(ParallelRefreshRunner.class);

  private final String workerNamePrefix;
  private final int parallelism;
  private volatile ExecutorService executor;

  /**
   * Creates the runner with the default parallelism of {@value #DEFAULT_PARALLELISM} reloads.
   *
   * @param workerNamePrefix the prefix of the worker thread names; the worker number is appended
   */
  public ParallelRefreshRunner(String workerNamePrefix) {
    this(workerNamePrefix, DEFAULT_PARALLELISM);
  }

  /**
   * Creates the runner with the given parallelism (feature 077, ADR 0105).
   *
   * @param workerNamePrefix the prefix of the worker thread names; the worker number is appended
   * @param parallelism the maximum number of due reloads executed at the same time, at least 1
   */
  public ParallelRefreshRunner(String workerNamePrefix, int parallelism) {
    if (parallelism < 1) {
      throw new IllegalArgumentException("parallelism must be at least 1: " + parallelism);
    }
    this.workerNamePrefix = Objects.requireNonNull(workerNamePrefix, "workerNamePrefix");
    this.parallelism = parallelism;
  }

  /**
   * One due reload of a refresh round (feature 077, ADR 0105): the work to run, the deadline that
   * prioritises it — the expiry of the cached content, the moment by which it needs attention — and
   * a key that breaks deadline ties deterministically and names the reload in the logs.
   *
   * @param key the deterministic tie-break key and log name of the reload
   * @param deadlineMillis the moment by which the cached content needs attention
   * @param reload the reload itself; the cache owner's reload method, which keeps its own failure
   *     handling (stale-if-error, marking, metering)
   */
  public record DueReload(String key, long deadlineMillis, Runnable reload) {}

  /**
   * Runs the due reloads of one round on the bounded worker pool and returns when all of them are
   * done (feature 077, ADR 0105). The reloads are submitted most urgent first — the lowest deadline
   * first, ties broken by the key so the order is deterministic — so when the due reloads outnumber
   * the workers, the content whose expiry comes first is reloaded first. A round waits for its
   * slowest reload, never for the sum of them; that wait stays bounded by the data-source timeout
   * of the store, which bounds every single reload. Does nothing when no reload is due, so no
   * worker thread starts before the first due round.
   *
   * @param due the due reloads of the round, in any order
   */
  public void runAll(List<DueReload> due) {
    if (due.isEmpty()) {
      return;
    }
    List<DueReload> ordered = new ArrayList<>(due);
    ordered.sort(Comparator.comparingLong(DueReload::deadlineMillis).thenComparing(DueReload::key));
    List<Callable<Void>> tasks = new ArrayList<>(ordered.size());
    for (DueReload dueReload : ordered) {
      tasks.add(
          () -> {
            dueReload.reload().run();
            return null;
          });
    }
    try {
      List<Future<Void>> futures = executor().invokeAll(tasks);
      for (int index = 0; index < futures.size(); index++) {
        try {
          futures.get(index).get();
        } catch (ExecutionException failure) {
          // The caches' reload methods catch every RuntimeException of a query themselves;
          // whatever surfaces here is an Error, which is logged so that it neither passes
          // unnoticed nor suppresses the next ticks.
          Throwable cause = failure.getCause() == null ? failure : failure.getCause();
          log.warn(
              "Background refresh of {} failed unexpectedly: {}", ordered.get(index).key(), cause);
        }
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      log.warn("Background refresh round interrupted: {}", interrupted.toString());
    } catch (RejectedExecutionException stopped) {
      // The runner was closed while a round was due: degrade to serial reloads on the calling
      // thread rather than failing the round.
      log.warn("Background refresh is closed; reloading serially: {}", stopped.toString());
      for (DueReload dueReload : ordered) {
        dueReload.reload().run();
      }
    }
  }

  /**
   * The executor the due reloads run on (feature 077, ADR 0105): a pool of {@link #parallelism}
   * daemon threads named {@code <workerNamePrefix>N}, created on the first round that has due
   * reloads — so a deployment that enables no cache refresh, or has no due reload yet, starts no
   * worker thread. One pool serves all rounds of this runner; {@link #close()} stops it.
   */
  private ExecutorService executor() {
    ExecutorService result = executor;
    if (result == null) {
      synchronized (this) {
        result = executor;
        if (result == null) {
          AtomicInteger workerIds = new AtomicInteger();
          result =
              Executors.newFixedThreadPool(
                  parallelism,
                  runnable -> {
                    Thread thread =
                        new Thread(runnable, workerNamePrefix + workerIds.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                  });
          executor = result;
        }
      }
    }
    return result;
  }

  /**
   * The maximum number of due reloads executed at the same time (feature 077, ADR 0105); exposed
   * for tests and operational wiring.
   */
  public int parallelism() {
    return parallelism;
  }

  /**
   * Stops the worker pool. A round that runs afterwards degrades to serial reloads on the calling
   * thread instead of failing.
   */
  @Override
  public void close() {
    ExecutorService result = executor;
    if (result != null) {
      result.shutdown();
    }
  }
}
