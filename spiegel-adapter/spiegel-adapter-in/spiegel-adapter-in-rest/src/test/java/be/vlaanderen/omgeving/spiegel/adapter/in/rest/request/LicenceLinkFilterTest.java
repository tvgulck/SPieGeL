package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DocumentEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.PageEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.RedirectEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.SparqlEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Focused tests for the idempotent, response-aware licence normalization of {@link
 * LicenceLinkFilter} (feature 092, ADR 0120 decisions 4, 5 and 9). The chain of each test plays the
 * dispatcher: it selects the handler through {@link
 * HandlerMapping#BEST_MATCHING_HANDLER_ATTRIBUTE}, sets the status and writes the body, so every
 * commitment point of the wrapper is exercised — each body write, flush and close, {@code
 * flushBuffer}, {@code sendError}, {@code sendRedirect} and the pass after the chain while the
 * response is still uncommitted. The early default licence Link header that {@code TenantFilter}
 * adds before authentication is simulated by the header every response starts with. Because the
 * normalization recomputes the required licence at every commitment point and holds no one-shot
 * state, late status changes, resets, resetBuffers and late handler Link composition are all
 * covered.
 */
class LicenceLinkFilterTest {

  private static final URI DEFAULT = URI.create("https://example.org/licence-default");
  private static final URI INTERNAL = URI.create("https://example.org/licence-internal");
  private static final String DEFAULT_LINK = "<" + DEFAULT + ">; rel=\"license\"";
  private static final String INTERNAL_LINK = "<" + INTERNAL + ">; rel=\"license\"";
  private static final String STALE_LINK = "<https://example.org/stale>; rel=\"license\"";
  private static final String DESCRIBEDBY = "<https://example.org/meta>; rel=\"describedby\"";
  private static final String ALTERNATE = "<https://example.org/alt>; rel=\"alternate\"";
  private static final String QUERY = "ASK { ?s ?p ?o }";
  private static final String BODY_MARKER = "SECRET-BODY-MARKER";
  private static final String REQUEST_ID = "req-123";

  private final LicenceLinkFilter filter = new LicenceLinkFilter();

  private final TenantConfiguration tenant = tenant(DEFAULT);

  private final PageEndpointHandler page =
      new PageEndpointHandler(tenant, endpoint(EndpointConfiguration.Kind.PAGE, "/"), null, null);
  private final SparqlEndpointHandler sparql =
      new SparqlEndpointHandler(
          tenant, endpoint(EndpointConfiguration.Kind.SPARQL, "/sparql"), null, null);
  private final DatasetDescriptionHandler description = new DatasetDescriptionHandler(tenant, null);
  private final DocumentEndpointHandler document =
      new DocumentEndpointHandler(
          tenant,
          endpoint(EndpointConfiguration.Kind.DOCUMENT, "/doc/{concept}/{id}"),
          null,
          null,
          null,
          null,
          null,
          null);
  private final RedirectEndpointHandler redirect =
      new RedirectEndpointHandler(
          tenant, endpoint(EndpointConfiguration.Kind.REDIRECT, "/id/{concept}/{id}"));

  private static EndpointConfiguration endpoint(EndpointConfiguration.Kind kind, String path) {
    return new EndpointConfiguration(kind, path, null, 0, null);
  }

  /** One tenant with the given default licence and an override for the INTERNAL level. */
  private static TenantConfiguration tenant(URI defaultLicence) {
    Map<String, URI> licencePerLevel = Map.of("INTERNAL", INTERNAL);
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        null,
        null,
        List.of(
            new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
            new EndpointConfiguration(
                EndpointConfiguration.Kind.DOCUMENT,
                "/doc/{concept}/{id}",
                null,
                0,
                "{base}/id/{concept}/{id}")),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of(),
        new TenantConfiguration.DatasetMetadata(
            "Example domain", null, null, defaultLicence, null, null, null, null),
        "store",
        Map.of(),
        List.of("nl"),
        List.of(),
        List.of(),
        List.of(),
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        licencePerLevel);
  }

  private MockHttpServletRequest request(String method, String uri) {
    MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant);
    request.setAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE, REQUEST_ID);
    return request;
  }

  private MockHttpServletRequest internalRequest(String method, String uri) {
    MockHttpServletRequest request = request(method, uri);
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    return request;
  }

  /** The response as {@code TenantFilter} left it: the default licence link already present. */
  private static MockHttpServletResponse response() {
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", DEFAULT_LINK);
    return response;
  }

  /**
   * Selects the handler the way the DispatcherServlet does, through the best-matching attribute.
   */
  private static MockHttpServletRequest selected(MockHttpServletRequest request, Object handler)
      throws Exception {
    Method method =
        switch (handler) {
          case PageEndpointHandler h ->
              PageEndpointHandler.class.getMethod("serve", HttpServletRequest.class);
          case SparqlEndpointHandler h ->
              SparqlEndpointHandler.class.getMethod("handle", HttpServletRequest.class);
          case DatasetDescriptionHandler h ->
              DatasetDescriptionHandler.class.getMethod("describe", HttpServletRequest.class);
          case DocumentEndpointHandler h ->
              DocumentEndpointHandler.class.getMethod(
                  "describe", Map.class, HttpServletRequest.class);
          case RedirectEndpointHandler h ->
              RedirectEndpointHandler.class.getMethod(
                  "redirect", Map.class, HttpServletRequest.class);
          default -> throw new IllegalArgumentException("unsupported handler " + handler);
        };
    request.setAttribute(
        HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, new HandlerMethod(handler, method));
    return request;
  }

  private static List<String> licenceLinks(MockHttpServletResponse response) {
    return response.getHeaders("Link").stream()
        .filter(value -> value.contains("rel=\"license\""))
        .toList();
  }

  /** A direct SPARQL POST whose body stream is the given one, with a known request id. */
  private static MockHttpServletRequest postRequestWithStream(
      TenantConfiguration tenant, ServletInputStream stream) {
    MockHttpServletRequest request =
        new MockHttpServletRequest("POST", "/sparql") {
          @Override
          public ServletInputStream getInputStream() {
            return stream;
          }
        };
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant);
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    request.setAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE, REQUEST_ID);
    request.setContentType("application/sparql-query");
    return request;
  }

  /**
   * Input stream that throws on the first {@code failures} reads, then serves the body, counting
   * every read so tests can prove the one-shot stream is never read twice.
   */
  private static ServletInputStream failingStream(byte[] body, int failures, AtomicInteger reads) {
    return new ServletInputStream() {
      private int position;
      private int remaining = failures;

      @Override
      public int read() throws IOException {
        reads.incrementAndGet();
        if (remaining > 0) {
          remaining--;
          throw new IOException("simulated read failure");
        }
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
  private static ServletInputStream midBodyFailingStream(
      byte[] body, int okBytes, AtomicInteger reads) {
    return new ServletInputStream() {
      private int position;

      @Override
      public int read() throws IOException {
        reads.incrementAndGet();
        if (position >= okBytes) {
          throw new IOException("simulated mid-body read failure");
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

  private static ListAppender<ILoggingEvent> attachLogCapture() {
    Logger logger = (Logger) LoggerFactory.getLogger(LicenceLinkFilter.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    return appender;
  }

  private static void detachLogCapture(ListAppender<ILoggingEvent> appender) {
    Logger logger = (Logger) LoggerFactory.getLogger(LicenceLinkFilter.class);
    logger.detachAppender(appender);
    appender.stop();
  }

  @Test
  void noTenantPassesThroughUntouched() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/doc/x/y");
    MockHttpServletResponse response = response();
    HttpServletResponse[] seen = new HttpServletResponse[1];
    FilterChain chain =
        (req, res) -> {
          seen[0] = (HttpServletResponse) res;
          res.getWriter().write("body");
        };
    filter.doFilter(request, response, chain);
    assertThat(seen[0]).isSameAs(response);
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
    assertThat(response.getContentAsString()).isEqualTo("body");
  }

  @Test
  void noOverridePassesThroughUnwrapped() throws Exception {
    // Level public has no override: the resolved licence equals the default, so the response is
    // not wrapped and stays byte-identical (ADR 0120, decision 9).
    MockHttpServletRequest request = request("GET", "/doc/x/y");
    MockHttpServletResponse response = response();
    HttpServletResponse[] seen = new HttpServletResponse[1];
    FilterChain chain =
        (req, res) -> {
          seen[0] = (HttpServletResponse) res;
          res.getWriter().write("body");
        };
    filter.doFilter(request, response, chain);
    assertThat(seen[0]).isSameAs(response);
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void errorDispatchPassesThroughUnwrapped() throws Exception {
    // Error dispatches are skipped, as before: OncePerRequestFilter detects them through the
    // standard error attributes, so the container's error page keeps the header the request
    // dispatch already normalized at sendError time.
    MockHttpServletRequest request = internalRequest("GET", "/doc/x/y");
    request.setDispatcherType(DispatcherType.ERROR);
    request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/doc/x/y");
    MockHttpServletResponse response = response();
    HttpServletResponse[] seen = new HttpServletResponse[1];
    FilterChain chain = (req, res) -> seen[0] = (HttpServletResponse) res;
    filter.doFilter(request, response, chain);
    assertThat(seen[0]).isSameAs(response);
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void asyncDispatchPassesThroughUnwrapped() throws Exception {
    // Async dispatches are skipped, as before.
    MockHttpServletRequest request = internalRequest("GET", "/doc/x/y");
    request.setDispatcherType(DispatcherType.ASYNC);
    MockHttpServletResponse response = response();
    HttpServletResponse[] seen = new HttpServletResponse[1];
    FilterChain chain = (req, res) -> seen[0] = (HttpServletResponse) res;
    filter.doFilter(request, response, chain);
    assertThat(seen[0]).isSameAs(response);
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void defaultFacingPageSuccessKeepsEarlyDefault() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    HttpServletResponse[] seen = new HttpServletResponse[1];
    FilterChain chain =
        (req, res) -> {
          seen[0] = (HttpServletResponse) res;
          res.getWriter().write("front page");
        };
    filter.doFilter(request, response, chain);
    assertThat(seen[0]).isNotSameAs(response);
    // The early default already matches the required licence exactly: nothing is touched.
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
    assertThat(response.getContentAsString()).isEqualTo("front page");
  }

  @Test
  void handlerComposedLinkOnPageSuccessIsPreserved() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          // Spring writes ResponseEntity headers with put: the composed values replace the early
          // header, and a default-facing success keeps them as they are.
          http.setHeader("Link", DESCRIBEDBY);
          http.addHeader("Link", DEFAULT_LINK);
          http.getWriter().write("front page");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).contains(DESCRIBEDBY, DEFAULT_LINK);
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void pageErrorIsCorrectedToResolved() throws Exception {
    // HIGH1: the front page was selected, but it failed with a 406 — error pages carry the
    // resolved licence (ADR 0120, decision 5), not the default the early header preserved.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.setStatus(406);
          http.getWriter().write("not acceptable");
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void pageErrorViaSendErrorIsCorrectedToResolved() throws Exception {
    // sendError sets the status and commits in one call; the classification must see the error
    // status, not the 200 the response had before.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain = (req, res) -> ((HttpServletResponse) res).sendError(406);
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(406);
    assertThat(response.isCommitted()).isTrue();
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void sparqlNoQueryErrorIsCorrectedToResolved() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/sparql"), sparql);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.setStatus(406);
          http.getWriter().write("not acceptable");
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void voidErrorIsCorrectedToResolved() throws Exception {
    MockHttpServletRequest request =
        selected(internalRequest("GET", DatasetDescriptionHandler.PATH), description);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.setStatus(406);
          http.getWriter().write("not acceptable");
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void handlerComposedDefaultBeforeErrorIsCorrected() throws Exception {
    // A handler that composed the default licence link before failing must not keep it: the
    // normalization replaces whatever licence link is present when the error is committed.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.setHeader("Link", DEFAULT_LINK);
          http.setStatus(406);
          http.getWriter().write("not acceptable");
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void sparqlQueryResultIsCorrected() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/sparql"), sparql);
    request.setParameter("query", QUERY);
    MockHttpServletResponse response = response();
    FilterChain chain = (req, res) -> res.getWriter().write("ask result");
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void sparqlServiceDescriptionSuccessKeepsDefault() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/sparql"), sparql);
    MockHttpServletResponse response = response();
    FilterChain chain = (req, res) -> res.getWriter().write("service description");
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void handlerComposedResolvedLinkIsDeduplicated() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.setHeader("Link", ALTERNATE);
          http.addHeader("Link", INTERNAL_LINK);
          http.addHeader("Link", INTERNAL_LINK);
          http.getWriter().write("document");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).contains(ALTERNATE);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void documentSuccessIsCorrected() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = response();
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void headRequestWithoutBodyIsCorrectedAfterChain() throws Exception {
    // No write and no flush: the normalization happens after the chain, while still uncommitted.
    MockHttpServletRequest request = selected(internalRequest("HEAD", "/doc/x/y"), document);
    MockHttpServletResponse response = response();
    FilterChain chain = (req, res) -> {};
    filter.doFilter(request, response, chain);
    assertThat(response.isCommitted()).isFalse();
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void redirectIsCorrectedAfterChain() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/id/x/y"), redirect);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.setStatus(303);
          http.setHeader("Location", "https://data.example.org/doc/x/y");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(303);
    assertThat(response.getHeader("Location")).isEqualTo("https://data.example.org/doc/x/y");
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void sendRedirectFromDefaultFacingPageIsCorrected() throws Exception {
    // sendRedirect sets the 302 status and commits in one call. The classification must see the
    // redirect — ADR 0120, decision 5 lists redirects among the level-resolved responses — not the
    // 200 the response had before, so a redirect issued by the front page carries the resolved
    // licence, not the default the early header preserved.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> ((HttpServletResponse) res).sendRedirect("https://data.example.org/");
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(302);
    assertThat(response.getHeader("Location")).isEqualTo("https://data.example.org/");
    assertThat(response.isCommitted()).isTrue();
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void sendRedirectFromSparqlServiceDescriptionIsCorrected() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/sparql"), sparql);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> ((HttpServletResponse) res).sendRedirect("https://data.example.org/sparql");
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(302);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void lateErrorStatusAfterDefaultFacingWriteIsReclassified() throws Exception {
    // The front page started writing a success — the early default already matched, so nothing was
    // touched and the response is still uncommitted — and then failed: the flush recomputes the
    // required licence from the final status.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.getWriter().write("partial");
          assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
          http.setStatus(406);
          http.flushBuffer();
        };
    filter.doFilter(request, response, chain);
    assertThat(response.isCommitted()).isTrue();
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void writerFlushAfterLateErrorStatusCorrects() throws Exception {
    // HIGH1: the first write on a default-facing 200 touches nothing, a late 406 while still
    // buffered must be reclassified at the writer flush — no one-shot state may skip it.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          PrintWriter writer = http.getWriter();
          writer.write("partial");
          assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
          http.setStatus(406);
          writer.flush();
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void writerCloseAfterLateErrorStatusCorrects() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          PrintWriter writer = http.getWriter();
          writer.write("partial");
          http.setStatus(406);
          writer.close();
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void outputStreamFlushAfterLateErrorStatusCorrects() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          ServletOutputStream out = http.getOutputStream();
          out.write("partial".getBytes(StandardCharsets.UTF_8));
          assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
          http.setStatus(406);
          out.flush();
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void outputStreamCloseAfterLateErrorStatusCorrects() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          ServletOutputStream out = http.getOutputStream();
          out.write("partial".getBytes(StandardCharsets.UTF_8));
          http.setStatus(406);
          out.close();
        };
    filter.doFilter(request, response, chain);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void resetBufferThenLateErrorCorrectsOnNextWrite() throws Exception {
    // HIGH1: a resetBuffer clears the body but not the headers; the next write on the same writer
    // must still re-evaluate — the old one-shot started flag skipped exactly this.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          PrintWriter writer = http.getWriter();
          writer.write("partial");
          assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
          http.resetBuffer();
          http.setStatus(406);
          writer.write("more");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getContentAsString()).isEqualTo("more");
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void lateErrorAfterCorrectedSuccessKeepsResolvedLicence() throws Exception {
    // A document was normalized to the resolved licence at its first write; a later error status
    // requires the same resolved licence, so the re-evaluation at the flush is a no-op — neither
    // duplicated nor reverted.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.getWriter().write("document");
          assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
          http.setStatus(406);
          http.flushBuffer();
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(406);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void flushBufferCorrectsBeforeCommitting() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = response();
    FilterChain chain = (req, res) -> res.flushBuffer();
    filter.doFilter(request, response, chain);
    assertThat(response.isCommitted()).isTrue();
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void largeBodyIsCorrectedAtFirstWriteBeforeCommit() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    StrictResponse response = new StrictResponse();
    response.addHeader("Link", DEFAULT_LINK);
    byte[] body = new byte[8192]; // larger than the mock's buffer, so a write can commit mid-body
    FilterChain chain =
        (req, res) -> {
          ServletOutputStream out = res.getOutputStream();
          out.write(body);
          // The normalization must already be in place at the first write, before any commit.
          assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
          res.flushBuffer();
        };
    filter.doFilter(request, response, chain);
    assertThat(response.isCommitted()).isTrue();
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
    // No header was mutated after the response was committed.
    assertThat(response.lateMutations).isEmpty();
  }

  @Test
  void noMutationAfterCommitOnDefaultFacingResponse() throws Exception {
    // MEDIUM3: once the response is committed, no commitment point may mutate anything — not even
    // on a default-facing response whose required licence is the default.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    StrictResponse response = new StrictResponse();
    response.addHeader("Link", DEFAULT_LINK);
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.getWriter().write("front page");
          http.flushBuffer(); // commits
          http.getWriter().write(" more");
          http.getWriter().flush();
          res.flushBuffer();
        };
    filter.doFilter(request, response, chain);
    assertThat(response.isCommitted()).isTrue();
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
    assertThat(response.lateMutations).isEmpty();
  }

  @Test
  void resetOnDefaultFacingSuccessRestoresDefaultLicence() throws Exception {
    // MEDIUM2: reset() clears the early default header; a default-facing success must get the
    // default licence back — the wrapper knows both licences, not only the resolved one.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.reset();
          http.getWriter().write("front page");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentAsString()).isEqualTo("front page");
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void resetThenErrorNormalizesToResolved() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.getWriter().write("one");
          assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
          http.reset();
          http.setStatus(406);
          http.getWriter().write("two");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(406);
    assertThat(response.getContentAsString()).isEqualTo("two");
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void resetBufferErrorToSuccessRestoresDefault() throws Exception {
    // MEDIUM2: an error normalized to the resolved licence, then resetBuffer and a success status
    // on a default-facing handler must restore the default — no stale resolved licence may survive.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.setStatus(406);
          http.getWriter().write("error");
          assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
          http.resetBuffer();
          http.setStatus(200);
          http.getWriter().write("ok");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentAsString()).isEqualTo("ok");
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void lateHandlerLinkCompositionIsRenormalized() throws Exception {
    // MEDIUM2: a handler that composes its Link headers only after the first body write, with a
    // stale default licence link, is re-normalized at the next write.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = response();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.getWriter().write("part1");
          assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
          http.setHeader("Link", DESCRIBEDBY);
          http.addHeader("Link", DEFAULT_LINK);
          http.getWriter().write("part2");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getContentAsString()).isEqualTo("part1part2");
    assertThat(response.getHeaders("Link")).contains(DESCRIBEDBY);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void requiredNullRemovesLicenceLinks() throws Exception {
    // MEDIUM2: a tenant without a default licence but with an INTERNAL override — a default-facing
    // success requires no licence link at all, so a composed one is removed.
    TenantConfiguration noDefault = tenant(null);
    PageEndpointHandler noDefaultPage =
        new PageEndpointHandler(
            noDefault, endpoint(EndpointConfiguration.Kind.PAGE, "/"), null, null);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, noDefault);
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    selected(request, noDefaultPage);
    MockHttpServletResponse response = new MockHttpServletResponse();
    FilterChain chain =
        (req, res) -> {
          HttpServletResponse http = (HttpServletResponse) res;
          http.addHeader("Link", STALE_LINK);
          http.getWriter().write("front page");
        };
    filter.doFilter(request, response, chain);
    assertThat(response.getContentAsString()).isEqualTo("front page");
    assertThat(response.getHeaders("Link")).doesNotContain(STALE_LINK);
    assertThat(licenceLinks(response)).isEmpty();
  }

  @Test
  void midBodyReadFailureIsLoggedAndNeverReread() throws Exception {
    // A mid-body failure of a non-blank ASK: the outcome is cached, so every later commitment
    // point gets the same failure without rereading the consumed stream — never an EOF or partial
    // suffix that could turn the failed query into a blank, default-facing one.
    byte[] body = ("ASK { ?s ?p ?o } # " + BODY_MARKER).getBytes(StandardCharsets.UTF_8);
    AtomicInteger reads = new AtomicInteger();
    MockHttpServletRequest request =
        postRequestWithStream(tenant, midBodyFailingStream(body, 5, reads));
    selected(request, sparql);
    MockHttpServletResponse response = response();
    ListAppender<ILoggingEvent> logs = attachLogCapture();
    try {
      FilterChain chain =
          (req, res) -> {
            PrintWriter writer = res.getWriter();
            writer.write("x");
            writer.write("y");
          };
      filter.doFilter(request, response, chain);
    } finally {
      detachLogCapture(logs);
    }
    assertThat(response.getContentAsString()).isEqualTo("xy");
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
    // One pass only: more than the five served bytes (the throwing read), and the retries below
    // add no reads because they throw the cached failure.
    assertThat(reads.get()).isGreaterThan(5);
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull(); // no truncated cache
    assertThat(logs.list.size()).isGreaterThanOrEqualTo(2); // retried, logged again
    assertThat(logs.list)
        .allSatisfy(
            event -> {
              String message = event.getFormattedMessage();
              assertThat(message)
                  .contains(REQUEST_ID)
                  .contains("IOException")
                  .contains("left unchanged");
              assertThat(message).doesNotContain(BODY_MARKER);
            });
  }

  @Test
  void permanentClassificationFailureKeepsHeadersAndIsLoggedAndRetried() throws Exception {
    // MEDIUM3: a permanently failing body read never fails the client response, never logs query
    // or body content, and is retried at every subsequent commitment point.
    byte[] body = ("ASK { ?s ?p ?o } # " + BODY_MARKER).getBytes(StandardCharsets.UTF_8);
    AtomicInteger reads = new AtomicInteger();
    MockHttpServletRequest request =
        postRequestWithStream(tenant, failingStream(body, Integer.MAX_VALUE, reads));
    selected(request, sparql);
    MockHttpServletResponse response = response();
    ListAppender<ILoggingEvent> logs = attachLogCapture();
    try {
      FilterChain chain =
          (req, res) -> {
            PrintWriter writer = res.getWriter();
            writer.write("x");
            writer.write("y");
          };
      filter.doFilter(request, response, chain);
    } finally {
      detachLogCapture(logs);
    }
    assertThat(response.getContentAsString()).isEqualTo("xy");
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
    // Exactly one pass over the one-shot stream: the retries throw the cached failure.
    assertThat(reads.get()).isEqualTo(1);
    assertThat(request.getAttribute(EffectiveQuery.BODY_ATTRIBUTE)).isNull();
    // Retried at the second write and again after the chain.
    assertThat(logs.list.size()).isGreaterThanOrEqualTo(2);
    assertThat(logs.list)
        .allSatisfy(
            event -> {
              String message = event.getFormattedMessage();
              assertThat(message)
                  .contains(REQUEST_ID)
                  .contains("IOException")
                  .contains("left unchanged");
              assertThat(message).doesNotContain(BODY_MARKER);
            });
  }

  @Test
  void asyncStartedSkipsPostChainCorrection() throws Exception {
    // Pins the isAsyncStarted guard only: once async handling has started, the initial dispatch
    // must not mutate the response after the chain. Async no-body completion (startAsync + status
    // + complete() without write/flush/close or further dispatch) is a documented residual — see
    // the LicenceLinkFilter javadoc — not verified correct here.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    request.setAsyncSupported(true);
    MockHttpServletResponse response = response();
    FilterChain chain = (req, res) -> ((HttpServletRequest) req).startAsync(req, res);
    filter.doFilter(request, response, chain);
    assertThat(request.isAsyncStarted()).isTrue();
    assertThat(licenceLinks(response)).containsExactly(DEFAULT_LINK);
  }

  @Test
  void combinedHeaderKeepsOtherRelations() throws Exception {
    // A valid combined Link header (several link-values in one line) must not lose relations: the
    // licence link-value is replaced, the describedby link-value survives.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", DESCRIBEDBY + ", " + DEFAULT_LINK);
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).hasSize(2);
    assertThat(response.getHeaders("Link").stream().anyMatch(v -> v.contains("describedby")))
        .isTrue();
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void commaInsideUriAndQuotesDoesNotSplit() throws Exception {
    // Commas inside a URI reference or a quoted string are not separators (RFC 8288).
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    String describedby = "<https://example.org/a,b>; rel=\"describedby\"; title=\"x,y\"";
    response.addHeader("Link", describedby + ", " + DEFAULT_LINK);
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).contains(describedby);
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void multiRelValueKeepsOtherRelations() throws Exception {
    // A link-value whose rel parameter lists several space-separated relations loses only the
    // licence relation; the other relations of the same link-value survive.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", "<https://example.org/meta>; rel=\"describedby license\"");
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link"))
        .contains("<https://example.org/meta>; rel=\"describedby\"");
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void unquotedAndWhitespaceRelFormsAreRecognized() throws Exception {
    // rel=license unquoted, whitespace around '=', and case-insensitive relation names all count.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", "<https://example.org/meta>; rel=describedby");
    response.addHeader("Link", "<https://example.org/licence-default>; rel = License");
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).contains("<https://example.org/meta>; rel=describedby");
    assertThat(licenceLinks(response)).containsExactly(INTERNAL_LINK);
  }

  @Test
  void combinedInputAlreadyMatchingIsPreservedByteIdentical() throws Exception {
    // No-op normalization preserves a combined header exactly as it arrived.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = new MockHttpServletResponse();
    String combined = DEFAULT_LINK + ", " + DESCRIBEDBY;
    response.addHeader("Link", combined);
    FilterChain chain = (req, res) -> res.getWriter().write("front page");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).containsExactly(combined);
  }

  @Test
  void normalizationFailureRollsBackAndLogsRestored() throws Exception {
    // A header mutation failure mid-normalization rolls the headers back to their original values
    // and says so in the log.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    FaultResponse response = new FaultResponse();
    response.addHeader("Link", DESCRIBEDBY);
    response.addHeader("Link", DEFAULT_LINK);
    response.failOnMutation(2); // the addHeader of the normalization fails, once
    ListAppender<ILoggingEvent> logs = attachLogCapture();
    try {
      FilterChain chain = (req, res) -> {};
      filter.doFilter(request, response, chain);
    } finally {
      detachLogCapture(logs);
    }
    assertThat(response.getHeaders("Link")).containsExactly(DESCRIBEDBY, DEFAULT_LINK);
    assertThat(logs.list).hasSize(1);
    assertThat(logs.list.get(0).getFormattedMessage()).contains(REQUEST_ID).contains("restored");
  }

  @Test
  void normalizationFailureWithFailingRollbackLogsPartial() throws Exception {
    // When the rollback itself fails, the log says the headers may be partial — it never claims
    // they are unchanged.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    FaultResponse response = new FaultResponse();
    response.addHeader("Link", DESCRIBEDBY);
    response.addHeader("Link", DEFAULT_LINK);
    response.failOnEveryAddHeader();
    ListAppender<ILoggingEvent> logs = attachLogCapture();
    try {
      FilterChain chain = (req, res) -> {};
      filter.doFilter(request, response, chain);
    } finally {
      detachLogCapture(logs);
    }
    assertThat(logs.list).hasSize(1);
    assertThat(logs.list.get(0).getFormattedMessage())
        .contains(REQUEST_ID)
        .contains("MAY BE PARTIAL");
  }

  @Test
  void blankFallbackHeaderIsDroppedOnSubsequentNormalization() throws Exception {
    // An empty header value left by a container that rejected a null value is treated as missing,
    // not preserved as a no-op.
    MockHttpServletRequest request = selected(internalRequest("GET", "/"), page);
    MockHttpServletResponse response = response();
    response.addHeader("Link", ""); // the fallback value a null-rejecting container left behind
    FilterChain chain = (req, res) -> res.getWriter().write("front page");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).containsExactly(DEFAULT_LINK);
  }

  @Test
  void malformedGarbageBetweenUriAndParamIsPreservedWithRequiredLicence() throws Exception {
    // Counterexample 1: garbage between '>' and ';' makes the link-value malformed. It is preserved
    // untouched (not dropped as licence-only) and the required licence is normalized separately.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    String malformed = "<https://example.org/a> garbage; rel=\"license\"";
    response.addHeader("Link", malformed);
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).contains(malformed, INTERNAL_LINK);
    assertThat(response.getHeaders("Link").stream().filter(INTERNAL_LINK::equals).count())
        .isEqualTo(1);
  }

  @Test
  void malformedValueIsLeftUntouchedWithRequiredNull() throws Exception {
    // With required null the malformed original is left untouched rather than guessed at, while a
    // well-formed licence link-value next to it is still removed.
    TenantConfiguration noDefault = tenant(null);
    PageEndpointHandler noDefaultPage =
        new PageEndpointHandler(
            noDefault, endpoint(EndpointConfiguration.Kind.PAGE, "/"), null, null);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, noDefault);
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    selected(request, noDefaultPage);
    MockHttpServletResponse response = new MockHttpServletResponse();
    String malformed = "<https://example.org/a> garbage; rel=\"license\"";
    response.addHeader("Link", malformed);
    response.addHeader("Link", STALE_LINK);
    FilterChain chain = (req, res) -> res.getWriter().write("front page");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).containsExactly(malformed);
  }

  @Test
  void repeatedRelAlternateThenLicenseKeepsAlternateWithRequiredLicence() throws Exception {
    // Counterexample 2: repeated rel parameters — relations accumulate across every rel parameter.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", "<https://example.org/a>; rel=\"alternate\"; rel=\"license\"");
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link"))
        .contains("<https://example.org/a>; rel=\"alternate\"", INTERNAL_LINK);
    assertThat(response.getHeaders("Link").stream().filter(INTERNAL_LINK::equals).count())
        .isEqualTo(1);
  }

  @Test
  void repeatedRelAlternateThenLicenseKeepsAlternateWithRequiredNull() throws Exception {
    TenantConfiguration noDefault = tenant(null);
    PageEndpointHandler noDefaultPage =
        new PageEndpointHandler(
            noDefault, endpoint(EndpointConfiguration.Kind.PAGE, "/"), null, null);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, noDefault);
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    selected(request, noDefaultPage);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", "<https://example.org/a>; rel=\"alternate\"; rel=\"license\"");
    FilterChain chain = (req, res) -> res.getWriter().write("front page");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link"))
        .containsExactly("<https://example.org/a>; rel=\"alternate\"");
  }

  @Test
  void repeatedRelLicenseThenAlternateKeepsAlternateWithRequiredLicence() throws Exception {
    // Counterexample 3: same accumulation with the licence parameter first.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", "<https://example.org/a>; rel=\"license\"; rel=\"alternate\"");
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link"))
        .contains("<https://example.org/a>; rel=\"alternate\"", INTERNAL_LINK);
    assertThat(response.getHeaders("Link").stream().filter(INTERNAL_LINK::equals).count())
        .isEqualTo(1);
  }

  @Test
  void repeatedRelLicenseThenAlternateKeepsAlternateWithRequiredNull() throws Exception {
    TenantConfiguration noDefault = tenant(null);
    PageEndpointHandler noDefaultPage =
        new PageEndpointHandler(
            noDefault, endpoint(EndpointConfiguration.Kind.PAGE, "/"), null, null);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, noDefault);
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    selected(request, noDefaultPage);
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.addHeader("Link", "<https://example.org/a>; rel=\"license\"; rel=\"alternate\"");
    FilterChain chain = (req, res) -> res.getWriter().write("front page");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link"))
        .containsExactly("<https://example.org/a>; rel=\"alternate\"");
  }

  @Test
  void grammarFailureAfterValidParamAppliesNoPartialEdit() throws Exception {
    // All-or-nothing: a valid rel="license" parameter followed by a structural-check failure must
    // not be partially edited — this no-outer-whitespace fixture is preserved and the required
    // licence added separately.
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    String malformed = "<https://example.org/a>; rel=\"license\"; =oops";
    response.addHeader("Link", malformed);
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).contains(malformed, INTERNAL_LINK);
    assertThat(response.getHeaders("Link").stream().filter(INTERNAL_LINK::equals).count())
        .isEqualTo(1);
  }

  @Test
  void unterminatedQuoteIsPreservedUntouched() throws Exception {
    MockHttpServletRequest request = selected(internalRequest("GET", "/doc/x/y"), document);
    MockHttpServletResponse response = new MockHttpServletResponse();
    String malformed = "<https://example.org/a>; rel=\"license";
    response.addHeader("Link", malformed);
    FilterChain chain = (req, res) -> res.getWriter().write("document");
    filter.doFilter(request, response, chain);
    assertThat(response.getHeaders("Link")).contains(malformed, INTERNAL_LINK);
    assertThat(response.getHeaders("Link").stream().filter(INTERNAL_LINK::equals).count())
        .isEqualTo(1);
  }

  /** Response that injects header-mutation failures to exercise rollback and logging. */
  private static final class FaultResponse extends MockHttpServletResponse {

    private int failAt = -1;
    private boolean failAddHeaderAlways;
    private int mutations;

    void failOnMutation(int n) {
      failAt = n;
      mutations = 0;
    }

    void failOnEveryAddHeader() {
      failAddHeaderAlways = true;
      mutations = 0;
    }

    private void count(boolean add) {
      mutations++;
      if (mutations == failAt || (failAddHeaderAlways && add)) {
        throw new IllegalStateException("injected header mutation failure");
      }
    }

    @Override
    public void setHeader(String name, String value) {
      count(false);
      super.setHeader(name, value);
    }

    @Override
    public void addHeader(String name, String value) {
      count(true);
      super.addHeader(name, value);
    }
  }

  /** Response that records every mutation attempted after the response was committed. */
  private static final class StrictResponse extends MockHttpServletResponse {

    private final List<String> lateMutations = new ArrayList<>();

    @Override
    public void setHeader(String name, String value) {
      if (isCommitted()) {
        lateMutations.add(name);
      }
      super.setHeader(name, value);
    }

    @Override
    public void addHeader(String name, String value) {
      if (isCommitted()) {
        lateMutations.add(name);
      }
      super.addHeader(name, value);
    }

    @Override
    public void setStatus(int sc) {
      if (isCommitted()) {
        lateMutations.add("status");
      }
      super.setStatus(sc);
    }
  }
}
