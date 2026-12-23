package be.vlaanderen.omgeving.spiegel.events;

import be.vlaanderen.omgeving.spiegel.application.port.out.EventPublisher;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * An {@link EventPublisher} that POSTs every detected move or removal to a configured inbox URL as
 * a small JSON document (FR-ES-01, feature 044, phase 1 write side), using only the JDK's {@link
 * HttpClient} — no new dependencies. The bootstrap wires one per tenant whose {@code
 * event-publishing} is enabled with an {@code inbox-url}.
 *
 * <p>The JSON document carries the event type ({@code "move"} or {@code "removal"}, the same
 * literals as the {@code ?type} of the event stream query of feature 038), the resource URI, the
 * tenant id and the type's own field ({@code target} for a move, {@code removedAt} for a removal):
 *
 * <pre>{@code
 * {"type":"move","resource":"https://data.example.org/id/organisatie/42",
 *  "tenant":"example","target":"https://data.example.org/id/organisatie/43"}
 * }</pre>
 *
 * <p>Publishing is best-effort and never throws: a failing or slow inbox never breaks the {@code
 * 301}/{@code 410} answer that detected the event. The request is bounded by a connect and a
 * request time-out so a hung inbox only delays the answer briefly. Since phase 2 (feature 062, ADR
 * 0090) one delivery attempt reports its outcome through {@link #tryPublish(Event)} — a 2xx answer
 * counts as accepted, anything else as failed — so an asynchronous publisher can retry a failed
 * delivery; the synchronous {@link #publish(Event)} of phase 1 still ignores the outcome and makes
 * a single best-effort attempt on the calling thread.
 */
public class HttpEventPublisher implements EventPublisher {

  /** The time-out of one post to the inbox, in seconds. */
  private static final Duration TIMEOUT = Duration.ofSeconds(5);

  private final URI inboxUrl;
  private final HttpClient client;

  /** Creates the publisher that POSTs every event to {@code inboxUrl}. */
  public HttpEventPublisher(URI inboxUrl) {
    this(inboxUrl, HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
  }

  /** Creates the publisher with a given client, for tests. */
  HttpEventPublisher(URI inboxUrl, HttpClient client) {
    this.inboxUrl = inboxUrl;
    this.client = client;
  }

  @Override
  public void publish(Event event) {
    // Best-effort and synchronous (feature 044, phase 1): one attempt on the calling thread, the
    // inbox's answer ignored; a failing inbox never breaks the answer that detected the event.
    tryPublish(event);
  }

  /**
   * One delivery attempt of {@code event} to the inbox (feature 062, phase 2): POSTs the event as a
   * small JSON document and reports whether the inbox accepted it. Returns {@code true} on a 2xx
   * answer and {@code false} on any other answer, on an unreachable inbox or when the attempt was
   * interrupted; never throws, so a failing inbox can never break the answer that detected the
   * event. The synchronous {@link #publish(Event)} ignores the outcome; the asynchronous publisher
   * of feature 062 retries on {@code false}.
   */
  boolean tryPublish(Event event) {
    try {
      HttpRequest request =
          HttpRequest.newBuilder(inboxUrl)
              .timeout(TIMEOUT)
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(toJson(event)))
              .build();
      HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
      return response.statusCode() / 100 == 2;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return false;
    } catch (RuntimeException | java.io.IOException failed) {
      // Best-effort: a failing inbox never breaks the answer that detected the event.
      return false;
    }
  }

  /**
   * The event as a small JSON document: {@code type}, {@code resource} and {@code tenant}, plus
   * {@code target} for a move or {@code removedAt} for a removal; absent fields are omitted.
   */
  static String toJson(Event event) {
    StringBuilder json = new StringBuilder("{");
    appendField(json, "type", event.type());
    appendField(json, "resource", event.resourceUri());
    appendField(json, "tenant", event.tenantId());
    appendField(json, "target", event.targetUri());
    appendField(json, "removedAt", event.removedAt());
    return json.append('}').toString();
  }

  private static void appendField(StringBuilder json, String name, String value) {
    if (value == null) {
      return;
    }
    if (json.length() > 1) {
      json.append(',');
    }
    json.append('"').append(name).append("\":\"").append(escape(value)).append('"');
  }

  /** Escapes a string for a JSON string literal: quote, backslash and the control characters. */
  private static String escape(String value) {
    StringBuilder escaped = new StringBuilder(value.length() + 8);
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"' -> escaped.append("\\\"");
        case '\\' -> escaped.append("\\\\");
        case '\n' -> escaped.append("\\n");
        case '\r' -> escaped.append("\\r");
        case '\t' -> escaped.append("\\t");
        default -> {
          if (c < 0x20) {
            escaped.append(String.format("\\u%04x", (int) c));
          } else {
            escaped.append(c);
          }
        }
      }
    }
    return escaped.toString();
  }
}
