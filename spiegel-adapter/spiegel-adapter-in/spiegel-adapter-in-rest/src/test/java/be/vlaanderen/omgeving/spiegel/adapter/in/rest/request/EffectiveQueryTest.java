package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Unit tests for {@link EffectiveQuery} (feature 092, ADR 0120 decision 5): the effective query is
 * the body of a direct {@code application/sparql-query} POST, otherwise the {@code query}
 * parameter; {@code null} or blank means the request is default-facing. A direct POST body is
 * cached as a request attribute on the first read, so the licence classification and the endpoint
 * handler read the same value and the body is never consumed twice.
 */
class EffectiveQueryTest {

  private static final String QUERY = "ASK { ?s ?p ?o }";

  private static MockHttpServletRequest get(String uri) {
    return new MockHttpServletRequest("GET", uri);
  }

  private static MockHttpServletRequest directPost(String body) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sparql");
    request.setContentType(EffectiveQuery.SPARQL_QUERY_MEDIA_TYPE);
    request.setContent(body.getBytes(StandardCharsets.UTF_8));
    return request;
  }

  @Test
  void getReadsTheQueryParameter() throws Exception {
    MockHttpServletRequest request = get("/sparql");
    request.setParameter("query", QUERY);
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
  }

  @Test
  void getWithoutQueryParameterHasNoEffectiveQuery() throws Exception {
    assertThat(EffectiveQuery.of(get("/sparql"))).isNull();
    assertThat(EffectiveQuery.isBlank(get("/sparql"))).isTrue();
  }

  @Test
  void aBlankQueryParameterIsBlank() throws Exception {
    MockHttpServletRequest request = get("/sparql");
    request.setParameter("query", "  ");
    assertThat(EffectiveQuery.of(request)).isEqualTo("  ");
    assertThat(EffectiveQuery.isBlank(request)).isTrue();
  }

  @Test
  void aFormEncodedPostReadsTheQueryParameter() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sparql");
    request.setContentType("application/x-www-form-urlencoded");
    request.setParameter("query", QUERY);
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    assertThat(EffectiveQuery.isBlank(request)).isFalse();
  }

  @Test
  void aDirectPostReadsTheBody() throws Exception {
    MockHttpServletRequest request = directPost(QUERY);
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    assertThat(EffectiveQuery.isBlank(request)).isFalse();
  }

  @Test
  void aDirectPostBodyTakesPrecedenceOverTheQueryParameter() throws Exception {
    MockHttpServletRequest request = directPost(QUERY);
    request.setParameter("query", "SELECT * WHERE { ?s ?p ?o }");
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
  }

  @Test
  void aDirectPostBodyIsCachedAsARequestAttribute() throws Exception {
    MockHttpServletRequest request = directPost(QUERY);
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull();

    EffectiveQuery.of(request);

    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isEqualTo(QUERY);
  }

  @Test
  void aDirectPostBodyIsNeverConsumedTwice() throws Exception {
    MockHttpServletRequest mock = directPost(QUERY);
    // A real servlet container gives a one-shot input stream; the mock does not, so wrap it with
    // one that refuses a second read. The second EffectiveQuery.of must answer from the cache.
    HttpServletRequest oneShot =
        new HttpServletRequestWrapper(mock) {
          private boolean consumed;

          @Override
          public ServletInputStream getInputStream() throws IOException {
            if (consumed) {
              throw new IllegalStateException("input stream already consumed");
            }
            consumed = true;
            return super.getInputStream();
          }
        };

    assertThat(EffectiveQuery.of(oneShot)).isEqualTo(QUERY);
    assertThat(EffectiveQuery.of(oneShot)).isEqualTo(QUERY);
    assertThat(EffectiveQuery.isBlank(oneShot)).isFalse();
  }

  @Test
  void aCachedBodyIsReadFromTheAttributeWithoutTouchingTheStream() throws Exception {
    MockHttpServletRequest request = directPost(QUERY);
    request.setAttribute(EffectiveQuery.BODY_ATTRIBUTE, "CACHED");
    assertThat(EffectiveQuery.of(request)).isEqualTo("CACHED");
  }

  @Test
  void aBlankDirectPostBodyIsBlank() throws Exception {
    assertThat(EffectiveQuery.isBlank(directPost(""))).isTrue();
    assertThat(EffectiveQuery.isBlank(directPost("  \n"))).isTrue();
  }

  @Test
  void aDirectPostWithCharsetStillReadsTheBody() throws Exception {
    MockHttpServletRequest request = directPost(QUERY);
    request.setContentType(EffectiveQuery.SPARQL_QUERY_MEDIA_TYPE + "; charset=UTF-8");
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
  }

  @Test
  void aDirectPostWithAMixedCaseContentTypeReadsTheBody() throws Exception {
    // Media types are case-insensitive (RFC 2045): the type and subtype compare without regard to
    // case, so a mixed-case header still counts as a direct POST.
    MockHttpServletRequest request = directPost(QUERY);
    request.setContentType("Application/Sparql-Query");
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    assertThat(EffectiveQuery.isBlank(request)).isFalse();
  }

  @Test
  void aDirectPostWithAMixedCaseContentTypeAndCharsetReadsTheBody() throws Exception {
    MockHttpServletRequest request = directPost(QUERY);
    request.setContentType("APPLICATION/SPARQL-QUERY; CHARSET=UTF-8");
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
  }

  @Test
  void aLookalikeContentTypeDoesNotCountAsADirectPost() throws Exception {
    // application/sparql-queryx is a different subtype, not a direct SPARQL query POST: the body
    // is never read or cached and the request falls back to the query parameter.
    MockHttpServletRequest request = directPost(QUERY);
    request.setContentType("application/sparql-queryx");
    assertThat(EffectiveQuery.of(request)).isNull();
    assertThat(EffectiveQuery.isBlank(request)).isTrue();
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull();

    request.setParameter("query", QUERY);
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull();
  }

  @Test
  void anUnparseableContentTypeReadsTheQueryParameter() throws Exception {
    // A garbage Content-Type header must not break the classification: it simply is not a direct
    // POST, so the query parameter applies.
    MockHttpServletRequest request = directPost(QUERY);
    request.setContentType("garbage");
    request.setParameter("query", QUERY);
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull();
  }

  @Test
  void aBlankDirectPostBodyStaysAuthoritativeOverTheQueryParameter() throws Exception {
    // The direct POST body takes precedence even when it is blank: the effective query stays
    // blank (the service description, default-facing) and the non-blank query parameter does not
    // replace it (ADR 0120, decision 5).
    MockHttpServletRequest request = directPost("  ");
    request.setParameter("query", QUERY);
    assertThat(EffectiveQuery.of(request)).isEqualTo("  ");
    assertThat(EffectiveQuery.isBlank(request)).isTrue();

    MockHttpServletRequest empty = directPost("");
    empty.setParameter("query", QUERY);
    assertThat(EffectiveQuery.of(empty)).isEmpty();
    assertThat(EffectiveQuery.isBlank(empty)).isTrue();
  }

  @Test
  void aPostWithAnotherContentTypeReadsTheQueryParameter() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/sparql");
    request.setContentType("text/plain");
    request.setContent(QUERY.getBytes(StandardCharsets.UTF_8));
    assertThat(EffectiveQuery.of(request)).isNull();
    request.setParameter("query", QUERY);
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
  }

  @Test
  void aNonBlankQueryIsNotBlank() throws Exception {
    MockHttpServletRequest request = get("/sparql");
    request.setParameter("query", QUERY);
    assertThat(EffectiveQuery.isBlank(request)).isFalse();
  }

  /** A direct POST whose input stream is the given one (the mock's own stream is not used). */
  private static HttpServletRequest directPostWithStream(ServletInputStream stream) {
    MockHttpServletRequest mock = new MockHttpServletRequest("POST", "/sparql");
    mock.setContentType(EffectiveQuery.SPARQL_QUERY_MEDIA_TYPE);
    return new HttpServletRequestWrapper(mock) {
      @Override
      public ServletInputStream getInputStream() {
        return stream;
      }
    };
  }

  /** Stream that serves the body and then EOF, counting every read. */
  private static ServletInputStream countingStream(byte[] body, AtomicInteger reads) {
    return new ServletInputStream() {
      private int position;

      @Override
      public int read() {
        reads.incrementAndGet();
        return position < body.length ? body[position++] & 0xFF : -1;
      }

      @Override
      public boolean isFinished() {
        return position >= body.length;
      }

      @Override
      public boolean isReady() {
        return true;
      }

      @Override
      public void setReadListener(ReadListener readListener) {}
    };
  }

  /** Stream that serves {@code okBytes} bytes and then throws, counting every read. */
  private static ServletInputStream failingStream(byte[] body, int okBytes, AtomicInteger reads) {
    return new ServletInputStream() {
      private int position;

      @Override
      public int read() throws IOException {
        reads.incrementAndGet();
        if (position >= okBytes) {
          throw new IOException("simulated terminal read failure");
        }
        return body[position++] & 0xFF;
      }

      @Override
      public boolean isFinished() {
        return false;
      }

      @Override
      public boolean isReady() {
        return true;
      }

      @Override
      public void setReadListener(ReadListener readListener) {}
    };
  }

  @Test
  void aSuccessfulDirectPostReadsTheStreamExactlyOnce() throws Exception {
    byte[] body = QUERY.getBytes(StandardCharsets.UTF_8);
    AtomicInteger reads = new AtomicInteger();
    HttpServletRequest request = directPostWithStream(countingStream(body, reads));

    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    int readsAfterFirst = reads.get();
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    assertThat(EffectiveQuery.isBlank(request)).isFalse();

    // Cached: no second pass over the one-shot stream.
    assertThat(reads.get()).isEqualTo(readsAfterFirst);
    assertThat(request.getAttribute(EffectiveQuery.FAILURE_ATTRIBUTE)).isNull();
  }

  @Test
  void aMidBodyReadFailureIsCachedAndNeverReread() throws Exception {
    byte[] body = QUERY.getBytes(StandardCharsets.UTF_8);
    AtomicInteger reads = new AtomicInteger();
    HttpServletRequest request = directPostWithStream(failingStream(body, 5, reads));

    IOException first = catchThrowableOfType(IOException.class, () -> EffectiveQuery.of(request));
    int readsAfterFirst = reads.get();
    // More than the five served bytes: at least one throwing read happened. The exact count
    // depends on the JDK's bulk-read buffering, so only the no-reread equality below is pinned.
    assertThat(readsAfterFirst).isGreaterThan(5);

    IOException second = catchThrowableOfType(IOException.class, () -> EffectiveQuery.of(request));
    assertThat(second).isSameAs(first); // the identical failure, without rereading
    assertThat(reads.get()).isEqualTo(readsAfterFirst); // exactly one pass over the one-shot stream
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull(); // no truncated cache
    assertThat(request.getAttribute(EffectiveQuery.FAILURE_ATTRIBUTE)).isSameAs(first);
  }

  @Test
  void aTerminalReadFailureIsCachedAndNeverReread() throws Exception {
    AtomicInteger reads = new AtomicInteger();
    HttpServletRequest request = directPostWithStream(failingStream(new byte[0], 0, reads));

    IOException first = catchThrowableOfType(IOException.class, () -> EffectiveQuery.of(request));
    assertThat(reads.get()).isEqualTo(1);

    IOException second = catchThrowableOfType(IOException.class, () -> EffectiveQuery.of(request));
    assertThat(second).isSameAs(first);
    assertThat(reads.get()).isEqualTo(1); // never reread
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull();
  }

  @Test
  void aFailedDirectPostNeverBecomesABlankQuery() throws Exception {
    // A failed non-blank ASK must not turn into a blank (default-facing) query on retry: the
    // cached failure is rethrown instead of rereading the consumed stream, which would answer an
    // EOF or partial suffix.
    byte[] body = QUERY.getBytes(StandardCharsets.UTF_8);
    AtomicInteger reads = new AtomicInteger();
    HttpServletRequest request = directPostWithStream(failingStream(body, 5, reads));

    IOException first = catchThrowableOfType(IOException.class, () -> EffectiveQuery.of(request));
    assertThatThrownBy(() -> EffectiveQuery.isBlank(request)).isSameAs(first);
    assertThatThrownBy(() -> EffectiveQuery.of(request)).isSameAs(first);
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull();
  }

  @Test
  void theOneShotWrapperProofFailsWithoutCaching() throws Exception {
    // Guards the guard: the one-shot wrapper of the test above really does refuse a second read.
    MockHttpServletRequest mock = directPost(QUERY);
    HttpServletRequest oneShot =
        new HttpServletRequestWrapper(mock) {
          private boolean consumed;

          @Override
          public ServletInputStream getInputStream() throws IOException {
            if (consumed) {
              throw new IllegalStateException("input stream already consumed");
            }
            consumed = true;
            return super.getInputStream();
          }
        };
    oneShot.getInputStream().readAllBytes();
    assertThatThrownBy(() -> oneShot.getInputStream()).isInstanceOf(IllegalStateException.class);
  }
}
