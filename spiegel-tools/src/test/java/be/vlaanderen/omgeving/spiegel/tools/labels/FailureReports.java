package be.vlaanderen.omgeving.spiegel.tools.labels;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Test helper for the credential-leak evidence (review turn 1, finding 1/4c): independent markers —
 * the secret, its raw base64 without the {@code Basic} prefix, the full header value, the username
 * only, the password only and caller-supplied body markers — and assertions that none of them
 * reaches an exception message, a cause chain, a stack trace or a stdout/stderr report.
 */
final class FailureReports {

  private FailureReports() {}

  /** The independent leak markers of a secret, plus any extra markers (e.g. body markers). */
  static List<String> markers(String secret, String... extra) {
    List<String> markers = new ArrayList<>();
    markers.add(secret);
    String encoded = Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
    markers.add(encoded);
    markers.add("Basic " + encoded);
    int colon = secret.indexOf(':');
    if (colon > 0) {
      markers.add(secret.substring(0, colon));
      markers.add(secret.substring(colon + 1));
    }
    markers.addAll(List.of(extra));
    return markers;
  }

  /**
   * Asserts that no marker appears in the throwable's message, anywhere in its cause chain, or in
   * its printed stack trace.
   */
  static void assertSanitized(Throwable failure, String secret, String... extra) {
    StringBuilder everything = new StringBuilder();
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      everything
          .append(cause.getClass().getName())
          .append(": ")
          .append(cause.getMessage())
          .append('\n');
      if (cause.getCause() == cause) {
        break;
      }
    }
    StringWriter stack = new StringWriter();
    failure.printStackTrace(new PrintWriter(stack));
    everything.append(stack);
    assertSanitizedReport(everything.toString(), secret, extra);
  }

  /** Asserts that no marker appears in a report text (stdout, stderr or a combined report). */
  static void assertSanitizedReport(String report, String secret, String... extra) {
    for (String marker : markers(secret, extra)) {
      assertThat(report).as("report must not contain marker %s", marker).doesNotContain(marker);
    }
  }
}
