package be.vlaanderen.omgeving.spiegel.adapter.in.rest.refresh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests of the bounded, prioritised parallel execution of a refresh round's due reloads
 * (NFR-PERF-02, feature 077, ADR 0105): the due reloads run on a bounded pool of daemon workers
 * instead of serially on the scheduler thread, most urgent first, so one slow source no longer
 * delays the other due reloads of the round. Every test coordinates with latches instead of
 * sleeping, so no test waits longer than its timeouts.
 */
class ParallelRefreshRunnerTest {

  private final List<ParallelRefreshRunner> runners = new ArrayList<>();

  @AfterEach
  void closeRunners() {
    runners.forEach(ParallelRefreshRunner::close);
  }

  private ParallelRefreshRunner runner(String prefix, int parallelism) {
    ParallelRefreshRunner runner = new ParallelRefreshRunner(prefix, parallelism);
    runners.add(runner);
    return runner;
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

  /** The names of the live threads whose name starts with the given prefix. */
  private static List<String> workerThreads(String prefix) {
    return Thread.getAllStackTraces().keySet().stream()
        .filter(thread -> thread.getName().startsWith(prefix))
        .map(Thread::getName)
        .toList();
  }

  private static ParallelRefreshRunner.DueReload task(
      String key, long deadlineMillis, Runnable reload) {
    return new ParallelRefreshRunner.DueReload(key, deadlineMillis, reload);
  }

  @Test
  void reloadsDueTasksInParallelOnABoundedPool() throws Exception {
    ParallelRefreshRunner runner = runner("test-bound-worker-", 2);
    CountDownLatch release = new CountDownLatch(1);
    CountDownLatch twoStarted = new CountDownLatch(2);
    AtomicInteger started = new AtomicInteger();
    AtomicInteger inFlight = new AtomicInteger();
    AtomicInteger maxInFlight = new AtomicInteger();
    List<ParallelRefreshRunner.DueReload> due = new ArrayList<>();
    for (String id : List.of("1", "2", "3")) {
      due.add(
          task(
              id,
              0,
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
              }));
    }

    Thread round = new Thread(() -> runner.runAll(due), "test-refresh-round");
    round.setDaemon(true);
    round.start();

    assertThat(twoStarted.await(5, TimeUnit.SECONDS)).isTrue();
    // Two reloads are in flight at the same time — the round overlaps — and the third waits for a
    // free worker: the parallelism is bounded. The round itself is still running.
    assertThat(started.get()).isEqualTo(2);
    assertThat(maxInFlight.get()).isEqualTo(2);
    assertThat(round.isAlive()).isTrue();

    release.countDown();
    round.join(5000);

    assertThat(round.isAlive()).isFalse();
    assertThat(started.get()).isEqualTo(3);
    assertThat(maxInFlight.get()).isEqualTo(2);
  }

  @Test
  void reloadsTheTasksWhoseDeadlineComesFirstWithDeterministicTies() {
    ParallelRefreshRunner runner = runner("test-order-worker-", 1);
    List<String> order = Collections.synchronizedList(new ArrayList<>());
    // Submitted in an order that is neither the deadline order nor the key order.
    List<ParallelRefreshRunner.DueReload> due =
        List.of(
            task("c", 30, () -> order.add("c")),
            task("b", 10, () -> order.add("b")),
            task("d", 20, () -> order.add("d")),
            task("a", 10, () -> order.add("a")));

    runner.runAll(due);

    // Ascending deadline; the two tasks with deadline 10 are tied and broken by their key.
    assertThat(order).containsExactly("a", "b", "d", "c");
  }

  @Test
  void startsNoWorkerThreadBeforeTheFirstDueRound() {
    String prefix = "test-lazy-worker-";
    ParallelRefreshRunner runner = runner(prefix, 2);
    assertThat(workerThreads(prefix)).isEmpty();

    // A round without due reloads starts no worker thread either.
    runner.runAll(List.of());
    assertThat(workerThreads(prefix)).isEmpty();

    // The first round with a due reload creates the pool.
    runner.runAll(List.of(task("only", 0, () -> {})));
    assertThat(workerThreads(prefix)).isNotEmpty();
  }

  @Test
  void aRoundAfterCloseDegradesToSerialReloadsInsteadOfFailing() {
    ParallelRefreshRunner runner = runner("test-closed-worker-", 2);
    List<String> threads = Collections.synchronizedList(new ArrayList<>());
    runner.runAll(List.of(task("first", 0, () -> threads.add(Thread.currentThread().getName()))));
    assertThat(threads.get(0)).startsWith("test-closed-worker-");

    runner.close();

    // The next round still reloads, on the calling thread.
    String callingThread = Thread.currentThread().getName();
    runner.runAll(List.of(task("second", 0, () -> threads.add(Thread.currentThread().getName()))));
    assertThat(threads.get(1)).isEqualTo(callingThread);
  }

  @Test
  void anErrorEscapingATaskIsLoggedAndDoesNotSuppressTheOthersOrTheNextRounds() {
    ParallelRefreshRunner runner = runner("test-error-worker-", 2);
    List<String> order = Collections.synchronizedList(new ArrayList<>());
    List<ParallelRefreshRunner.DueReload> due =
        List.of(
            task(
                "bad",
                0,
                () -> {
                  order.add("bad");
                  throw new AssertionError("boom");
                }),
            task("good", 1, () -> order.add("good")));

    // The round returns normally: the Error is logged, not propagated, and the other task runs.
    runner.runAll(due);
    assertThat(order).containsExactlyInAnyOrder("bad", "good");

    // The next round still runs.
    order.clear();
    runner.runAll(List.of(task("next", 0, () -> order.add("next"))));
    assertThat(order).containsExactly("next");
  }

  @Test
  void theDefaultParallelismIsFour() {
    assertThat(ParallelRefreshRunner.DEFAULT_PARALLELISM).isEqualTo(4);
    ParallelRefreshRunner runner = new ParallelRefreshRunner("test-default-worker-");
    runners.add(runner);
    assertThat(runner.parallelism()).isEqualTo(4);
  }

  @Test
  void parallelismMustBeAtLeastOne() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new ParallelRefreshRunner("test-invalid-worker-", 0));
  }
}
