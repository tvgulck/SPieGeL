package be.vlaanderen.omgeving.spiegel.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher.Event;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link HttpEventPublisher} (FR-ES-01, feature 044, phase 1 write side; phase 2, feature
 * 062, ADR 0090): every detected move or removal is POSTed to the configured inbox URL as a small
 * JSON document with the event type, the resource URI, the tenant id and the type's own field; a
 * failing inbox never throws, so the answer that detected the event is never broken; since phase 2
 * one delivery attempt reports whether the inbox accepted the event, so the asynchronous publisher
 * can retry a failed delivery.
 */
class HttpEventPublisherTest {

  private HttpServer server;

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
    }
  }

  /**
   * Starts an inbox on the loopback address that captures one request and answers {@code status}.
   */
  private CapturedRequest startInbox(int status) throws IOException {
    CapturedRequest captured = new CapturedRequest();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/inbox",
        exchange -> {
          captured.method.set(exchange.getRequestMethod());
          captured.contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
          captured.body.set(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(status, -1);
          exchange.close();
          captured.received.countDown();
        });
    server.start();
    return captured;
  }

  private URI inboxUrl() {
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/inbox");
  }

  private static final class CapturedRequest {
    private final AtomicReference<String> method = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final CountDownLatch received = new CountDownLatch(1);
  }

  @Test
  void postsAMoveEventAsJsonToTheInbox() throws Exception {
    CapturedRequest captured = startInbox(204);

    new HttpEventPublisher(inboxUrl())
        .publish(
            Event.moved(
                "example",
                "https://data.example.org/id/organisatie/42",
                "https://data.example.org/id/organisatie/43"));

    assertThat(captured.received.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(captured.method.get()).isEqualTo("POST");
    assertThat(captured.contentType.get()).isEqualTo("application/json");
    assertThat(captured.body.get())
        .isEqualTo(
            "{\"type\":\"move\",\"resource\":\"https://data.example.org/id/organisatie/42\","
                + "\"tenant\":\"example\",\"target\":\"https://data.example.org/id/organisatie/43\"}");
  }

  @Test
  void postsARemovalEventWithItsRemovedAt() throws Exception {
    CapturedRequest captured = startInbox(204);

    new HttpEventPublisher(inboxUrl())
        .publish(
            Event.removed("example", "https://data.example.org/id/organisatie/42", "2026-12-18"));

    assertThat(captured.received.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(captured.body.get())
        .isEqualTo(
            "{\"type\":\"removal\",\"resource\":\"https://data.example.org/id/organisatie/42\","
                + "\"tenant\":\"example\",\"removedAt\":\"2026-12-18\"}");
  }

  @Test
  void omitsTheAbsentFields() {
    assertThat(
            HttpEventPublisher.toJson(
                new Event(null, "https://data.example.org/id/organisatie/42", "move", null, null)))
        .isEqualTo(
            "{\"type\":\"move\",\"resource\":\"https://data.example.org/id/organisatie/42\"}");
  }

  @Test
  void escapesQuotesBackslashesAndControlCharactersInTheJson() {
    assertThat(
            HttpEventPublisher.toJson(
                Event.moved("ex\"ample", "https://data.example.org/id/a\\b", "https://x.org/\ny")))
        .isEqualTo(
            "{\"type\":\"move\",\"resource\":\"https://data.example.org/id/a\\\\b\","
                + "\"tenant\":\"ex\\\"ample\",\"target\":\"https://x.org/\\ny\"}");
  }

  @Test
  void anInboxThatAnswersAnErrorNeverThrows() throws Exception {
    startInbox(500);

    assertThatCode(
            () ->
                new HttpEventPublisher(inboxUrl())
                    .publish(
                        Event.removed(
                            "example", "https://data.example.org/id/organisatie/42", null)))
        .doesNotThrowAnyException();
  }

  @Test
  void anUnreachableInboxNeverThrows() throws Exception {
    int freePort;
    try (ServerSocket socket = new ServerSocket(0)) {
      freePort = socket.getLocalPort();
    }
    URI unreachable = URI.create("http://127.0.0.1:" + freePort + "/inbox");

    assertThatCode(
            () ->
                new HttpEventPublisher(unreachable)
                    .publish(
                        Event.moved(
                            "example",
                            "https://data.example.org/id/organisatie/42",
                            "https://data.example.org/id/organisatie/43")))
        .doesNotThrowAnyException();
  }

  @Test
  void oneAttemptReportsThatTheInboxAcceptedTheEvent() throws Exception {
    CapturedRequest captured = startInbox(204);

    boolean accepted =
        new HttpEventPublisher(inboxUrl())
            .tryPublish(
                Event.moved(
                    "example",
                    "https://data.example.org/id/organisatie/42",
                    "https://data.example.org/id/organisatie/43"));

    assertThat(accepted).isTrue();
    assertThat(captured.received.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void oneAttemptReportsAFailureOnAnErrorAnswer() throws Exception {
    startInbox(500);

    assertThat(
            new HttpEventPublisher(inboxUrl())
                .tryPublish(
                    Event.removed("example", "https://data.example.org/id/organisatie/42", null)))
        .isFalse();
  }

  @Test
  void oneAttemptReportsAFailureOnAnUnreachableInbox() throws Exception {
    int freePort;
    try (ServerSocket socket = new ServerSocket(0)) {
      freePort = socket.getLocalPort();
    }
    URI unreachable = URI.create("http://127.0.0.1:" + freePort + "/inbox");

    assertThat(
            new HttpEventPublisher(unreachable)
                .tryPublish(
                    Event.moved(
                        "example",
                        "https://data.example.org/id/organisatie/42",
                        "https://data.example.org/id/organisatie/43")))
        .isFalse();
  }
}
