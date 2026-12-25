package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
