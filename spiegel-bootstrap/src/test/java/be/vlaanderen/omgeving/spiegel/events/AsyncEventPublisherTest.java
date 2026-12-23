package be.vlaanderen.omgeving.spiegel.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher.Event;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link AsyncEventPublisher} (FR-ES-01, feature 062, phase 2 write side, ADR 0090): the
 * request thread only queues the event and never waits for the inbox, a failed delivery (a 5xx or
 * an unreachable inbox) is retried up to the configured number of attempts with the configured
 * backoff between them, a success stops the retrying, and after the last attempt the event is
 * dropped and metered. All tests use latches, a manual executor or a recording sleeper — no test
 * waits for a real backoff.
 */
class AsyncEventPublisherTest {

  private static final String RESOURCE = "https://data.example.org/id/organisatie/42";
  private static final String TARGET = "https://data.example.org/id/organisatie/43";

  private HttpServer server;
  private final List<AsyncEventPublisher> publishers = new ArrayList<>();

  @AfterEach
  void stop() {
    publishers.forEach(AsyncEventPublisher::close);
    if (server != null) {
      server.stop(0);
    }
  }

  /**
   * Starts an inbox on the loopback address that answers with the given statuses (the last one
   * repeats).
   */
  private Inbox startInbox(int... statuses) throws IOException {
    Inbox inbox = new Inbox(statuses);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/inbox", inbox);
    server.start();
    return inbox;
  }

  private URI inboxUrl() {
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/inbox");
  }

  private AsyncEventPublisher track(AsyncEventPublisher publisher) {
    publishers.add(publisher);
    return publisher;
  }

  /**
   * An inbox that captures every request. {@code blockResponses()} makes the handler wait on a
   * latch before it answers, so a test can prove who is blocked; the latches let a test wait for
   * the background delivery without sleeping.
   */
  private static final class Inbox implements HttpHandler {
    private final int[] statuses;
    private final AtomicInteger requests = new AtomicInteger();
    private final List<String> bodies = Collections.synchronizedList(new ArrayList<>());
    private volatile CountDownLatch started = new CountDownLatch(0);
    private volatile CountDownLatch release = new CountDownLatch(0);
    private volatile CountDownLatch answered = new CountDownLatch(0);

    Inbox(int... statuses) {
      this.statuses = statuses;
    }

    void expectStarted(int count) {
      started = new CountDownLatch(count);
    }

    void blockResponses() {
      release = new CountDownLatch(1);
    }

    void releaseResponses() {
      release.countDown();
    }

    void expectAnswered(int count) {
      answered = new CountDownLatch(count);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
      int request = requests.incrementAndGet();
      bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      started.countDown();
      try {
        release.await(5, TimeUnit.SECONDS);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
      exchange.sendResponseHeaders(statuses[Math.min(request - 1, statuses.length - 1)], -1);
      exchange.close();
      answered.countDown();
    }
  }

  /** An executor that runs nothing until a test runs the queued tasks itself. */
  private static final class ManualExecutor extends AbstractExecutorService {
    private final List<Runnable> tasks = new ArrayList<>();
    private boolean shutdown;

    @Override
    public void execute(Runnable command) {
      if (shutdown) {
        throw new RejectedExecutionException("shut down");
      }
      tasks.add(command);
    }

    void runNext() {
      tasks.remove(0).run();
    }

    @Override
    public void shutdown() {
      shutdown = true;
    }

    @Override
    public List<Runnable> shutdownNow() {
      shutdown = true;
      return List.of();
    }

    @Override
    public boolean isShutdown() {
      return shutdown;
    }

    @Override
    public boolean isTerminated() {
      return shutdown;
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) {
      return true;
    }
  }

  /** A sleeper that records the requested backoffs instead of waiting. */
  private static final class RecordingSleeper implements AsyncEventPublisher.Sleeper {
    private final List<Long> millis = new ArrayList<>();

    @Override
    public void sleep(long millis) {
      this.millis.add(millis);
    }
  }

  @Test
  void publishOnlyQueuesTheEventAndNeverDeliversItOnTheCallingThread() throws Exception {
    Inbox inbox = startInbox(204);
    ManualExecutor executor = new ManualExecutor();
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(inboxUrl()), executor, 3, 1, new SimpleMeterRegistry()));

    publisher.publish(Event.moved("example", RESOURCE, TARGET));

    // The request thread only queued the event: no delivery attempt has happened.
    assertThat(executor.tasks).hasSize(1);
    assertThat(inbox.requests.get()).isZero();

    // The background executor delivers it.
    executor.runNext();
    assertThat(inbox.requests.get()).isEqualTo(1);
    assertThat(inbox.bodies.get(0)).contains("\"type\":\"move\"");
  }

  @Test
  void theRequestThreadReturnsWhileASlowInboxIsStillBlocked() throws Exception {
    Inbox inbox = startInbox(204);
    inbox.expectStarted(1);
    inbox.blockResponses();
    inbox.expectAnswered(1);
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(inboxUrl()),
                Executors.newSingleThreadExecutor(),
                3,
                1,
                new SimpleMeterRegistry()));

    // publish returns immediately, even though the inbox does not answer until it is released.
    assertTimeoutPreemptively(
        Duration.ofSeconds(5), () -> publisher.publish(Event.moved("example", RESOURCE, TARGET)));
    // The background thread is inside the delivery, blocked on the inbox — not the request thread.
    assertThat(inbox.started.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(inbox.requests.get()).isEqualTo(1);

    inbox.releaseResponses();
    assertThat(inbox.answered.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void aFailingInboxIsRetriedTheConfiguredNumberOfTimesWithTheBackoffBetweenAttempts()
      throws Exception {
    Inbox inbox = startInbox(500);
    ManualExecutor executor = new ManualExecutor();
    RecordingSleeper sleeper = new RecordingSleeper();
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(inboxUrl()), executor, 3, 2, registry, sleeper));

    publisher.publish(Event.moved("example", RESOURCE, TARGET));
    executor.runNext();

    assertThat(inbox.requests.get()).isEqualTo(3);
    assertThat(sleeper.millis).containsExactly(2000L, 2000L);
    assertThat(
            registry
                .get(AsyncEventPublisher.FAILURES_METER)
                .tag("tenant", "example")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void aSuccessStopsTheRetrying() throws Exception {
    Inbox inbox = startInbox(500, 500, 204);
    ManualExecutor executor = new ManualExecutor();
    RecordingSleeper sleeper = new RecordingSleeper();
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(inboxUrl()), executor, 5, 1, registry, sleeper));

    publisher.publish(Event.moved("example", RESOURCE, TARGET));
    executor.runNext();

    assertThat(inbox.requests.get()).isEqualTo(3);
    assertThat(sleeper.millis).containsExactly(1000L, 1000L);
    assertThat(registry.find(AsyncEventPublisher.FAILURES_METER).counter()).isNull();
  }

  @Test
  void anUnreachableInboxIsRetriedAndTheEventIsDroppedAndMeteredAfterTheLastAttempt()
      throws Exception {
    int freePort;
    try (ServerSocket socket = new ServerSocket(0)) {
      freePort = socket.getLocalPort();
    }
    URI unreachable = URI.create("http://127.0.0.1:" + freePort + "/inbox");
    ManualExecutor executor = new ManualExecutor();
    RecordingSleeper sleeper = new RecordingSleeper();
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(unreachable), executor, 2, 1, registry, sleeper));

    assertThatCode(() -> publisher.publish(Event.removed("example", RESOURCE, null)))
        .doesNotThrowAnyException();
    executor.runNext();

    // Two attempts with one backoff between them, then the drop is metered once.
    assertThat(sleeper.millis).containsExactly(1000L);
    assertThat(
            registry
                .get(AsyncEventPublisher.FAILURES_METER)
                .tag("tenant", "example")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void aSingleThreadedExecutorDeliversOneTenantsEventsInOrder() throws Exception {
    Inbox inbox = startInbox(204);
    inbox.expectAnswered(3);
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(inboxUrl()),
                Executors.newSingleThreadExecutor(),
                1,
                0,
                new SimpleMeterRegistry()));

    publisher.publish(Event.moved("example", RESOURCE, TARGET));
    publisher.publish(Event.removed("example", RESOURCE, "2026-12-18"));
    publisher.publish(Event.moved("example", TARGET, RESOURCE));

    assertThat(inbox.answered.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(inbox.bodies)
        .containsExactly(
            "{\"type\":\"move\",\"resource\":\""
                + RESOURCE
                + "\",\"tenant\":\"example\","
                + "\"target\":\""
                + TARGET
                + "\"}",
            "{\"type\":\"removal\",\"resource\":\""
                + RESOURCE
                + "\",\"tenant\":\"example\","
                + "\"removedAt\":\"2026-12-18\"}",
            "{\"type\":\"move\",\"resource\":\""
                + TARGET
                + "\",\"tenant\":\"example\","
                + "\"target\":\""
                + RESOURCE
                + "\"}");
  }

  @Test
  void anEventThatCannotBeQueuedAfterShutdownIsMeteredAndNeverThrows() {
    ManualExecutor executor = new ManualExecutor();
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(URI.create("http://127.0.0.1:1/inbox")),
                executor,
                3,
                1,
                registry));
    executor.shutdown();

    assertThatCode(() -> publisher.publish(Event.moved("example", RESOURCE, TARGET)))
        .doesNotThrowAnyException();
    assertThat(
            registry
                .get(AsyncEventPublisher.FAILURES_METER)
                .tag("tenant", "example")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void anInterruptDuringTheBackoffDropsTheEventWithoutMeteringItAsAnInboxFailure()
      throws Exception {
    Inbox inbox = startInbox(500);
    ManualExecutor executor = new ManualExecutor();
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(inboxUrl()),
                executor,
                3,
                1,
                registry,
                millis -> {
                  throw new InterruptedException("shutdown");
                }));

    publisher.publish(Event.moved("example", RESOURCE, TARGET));
    executor.runNext();

    // No retry after the interrupt; the interrupt flag was restored on the delivering thread.
    assertThat(inbox.requests.get()).isEqualTo(1);
    assertThat(registry.find(AsyncEventPublisher.FAILURES_METER).counter()).isNull();
    assertThat(Thread.interrupted()).isTrue();
  }

  @Test
  void closeStopsTheExecutorWithoutDrainingTheQueue() {
    ManualExecutor executor = new ManualExecutor();
    AsyncEventPublisher publisher =
        track(
            new AsyncEventPublisher(
                new HttpEventPublisher(URI.create("http://127.0.0.1:1/inbox")),
                executor,
                3,
                1,
                new SimpleMeterRegistry()));

    publisher.publish(Event.moved("example", RESOURCE, TARGET));
    publisher.close();

    assertThat(executor.isShutdown()).isTrue();
    // The queued event was not drained: on shutdown a queued event may be lost.
    assertThat(executor.tasks).hasSize(1);
  }
}
