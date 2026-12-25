package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResultStream;
import be.vlaanderen.omgeving.spiegel.application.port.out.StreamingQueryPort;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Feature 081 (NFR-PERF-03, ADR 0109): the streaming path of {@link SparqlEndpointHandler}, driven
 * directly with a slow fake port. Proves that rows and triples reach the response while the port is
 * still producing them, that a failure in the middle of the stream propagates after the earlier
 * results were written, that the time-out and result ceiling are passed through, and that the
 * streamed bytes are the same the materialised path writes.
 */
class SparqlEndpointHandlerStreamingTest {

  private static final String BASE = "https://data.example.org";
  private static final SimpleRDF RDF = new SimpleRDF();

  @AfterEach
  void clearRequestContext() {
    RequestContextHolder.resetRequestAttributes();
  }

  private static TenantConfiguration tenant() {
    return new TenantConfiguration(
        "example",
        URI.create(BASE),
        "data.example.org",
        null,
        List.of(
            new EndpointConfiguration(EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of("skos", "http://www.w3.org/2004/02/skos/core#"),
        new TenantConfiguration.DatasetMetadata(
            "Example domain",
            null,
            null,
            URI.create("https://example.org/licence"),
            null,
            null,
            null,
            null),
        "store",
        Map.of(),
        List.of("nl", "en"),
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
        null);
  }

  private static SparqlEndpointHandler handler(QueryPort port) {
    TenantConfiguration tenant = tenant();
    return new SparqlEndpointHandler(
        tenant,
        tenant.endpoints().get(0),
        new DataSourceBinding(port, Duration.ofSeconds(10), 1000),
        new SpringTemplateEngine());
  }

  private static MockHttpServletRequest selectRequest(String accept) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sparql");
    request.setParameter("query", "SELECT ?s ?label WHERE { ?s ?p ?label }");
    if (accept != null) {
      request.addHeader("Accept", accept);
    }
    return request;
  }

  /** A response that records the bytes written to it, so a test can watch them arrive. */
  private static final class RecordingResponse extends MockHttpServletResponse {
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private final ServletOutputStream stream =
        new ServletOutputStream() {
          @Override
          public void write(int b) {
            body.write(b);
          }

          @Override
          public void write(byte[] b, int off, int len) {
            body.write(b, off, len);
          }

          @Override
          public boolean isReady() {
            return true;
          }

          @Override
          public void setWriteListener(WriteListener writeListener) {}
        };

    @Override
    public ServletOutputStream getOutputStream() {
      return stream;
    }

    String bodyText() {
      return body.toString(StandardCharsets.UTF_8);
    }
  }

  private static void awaitTrue(BooleanSupplier condition, String description)
      throws InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
    while (System.nanoTime() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      Thread.sleep(20);
    }
    fail("Timed out waiting for: " + description);
  }

  private static Map<String, RDFTerm> row(int number) {
    Map<String, RDFTerm> row = new LinkedHashMap<>();
    row.put("s", RDF.createIRI(BASE + "/id/organisatie/" + number));
    row.put("label", RDF.createLiteral("Organisatie " + number, "nl"));
    return row;
  }

  /**
   * A SELECT stream over three rows that blocks after the first row until the test lets it
   * continue, so the test can prove the first row reached the response in the meantime.
   */
  private static final class SlowSelectStream implements QueryResultStream {
    private final CountDownLatch firstRowProduced = new CountDownLatch(1);
    private final CountDownLatch mayProduceRest = new CountDownLatch(1);
    private final AtomicReference<Duration> timeoutSeen = new AtomicReference<>();
    private final AtomicReference<Integer> maxResultsSeen = new AtomicReference<>();
    private int produced;
    private boolean closed;

    @Override
    public QueryResult.Form form() {
      return QueryResult.Form.SELECT;
    }

    @Override
    public List<String> variables() {
      return List.of("s", "label");
    }

    @Override
    public boolean askResult() {
      return false;
    }

    @Override
    public boolean hasNext() {
      if (produced == 1) {
        firstRowProduced.countDown();
        try {
          if (!mayProduceRest.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("The test did not let the stream continue");
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
      }
      return produced < 3;
    }

    @Override
    public Map<String, RDFTerm> nextRow() {
      produced++;
      return row(produced);
    }

    @Override
    public Triple nextTriple() {
      throw new IllegalStateException("A SELECT stream has no triples");
    }

    @Override
    public boolean truncated() {
      return false;
    }

    @Override
    public void close() {
      closed = true;
    }
  }

  @Test
  void selectRowsReachTheResponseWhileThePortIsStillProducing() throws Exception {
    SlowSelectStream stream = new SlowSelectStream();
    StreamingQueryPort port =
        new StreamingQueryPort() {
          @Override
          public QueryResult execute(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            throw new UnsupportedOperationException("the materialised path must not run");
          }

          @Override
          public QueryResultStream executeStreaming(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            stream.timeoutSeen.set(timeout);
            stream.maxResultsSeen.set(maxResults);
            return stream;
          }
        };
    SparqlEndpointHandler handler = handler(port);
    MockHttpServletRequest request = selectRequest(null);
    RecordingResponse response = new RecordingResponse();
    AtomicReference<Throwable> failure = new AtomicReference<>();

    Thread worker =
        new Thread(
            () -> {
              // RequestContextHolder is a ThreadLocal: bind the response on the worker thread.
              RequestContextHolder.setRequestAttributes(
                  new ServletRequestAttributes(request, response));
              try {
                handler.handle(request);
              } catch (Throwable e) {
                failure.set(e);
              }
            });
    worker.start();

    // The port has produced the first row and is now blocked before producing the second.
    assertThat(stream.firstRowProduced.await(5, TimeUnit.SECONDS)).isTrue();
    // While it is blocked, the first row must already be on the response: the result streams.
    awaitTrue(() -> response.bodyText().contains("organisatie/1"), "the first row on the response");
    assertThat(response.bodyText()).doesNotContain("organisatie/2");
    stream.mayProduceRest.countDown();
    worker.join(Duration.ofSeconds(5).toMillis());

    assertThat(failure.get()).isNull();
    assertThat(response.bodyText())
        .contains("organisatie/1")
        .contains("organisatie/2")
        .contains("organisatie/3");
    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentType()).isEqualTo("application/sparql-results+json");
    // The data source's bounds are passed through to the port.
    assertThat(stream.timeoutSeen.get()).isEqualTo(Duration.ofSeconds(10));
    assertThat(stream.maxResultsSeen.get()).isEqualTo(1000);
    assertThat(stream.closed).isTrue();
  }

  @Test
  void triplesReachTheResponseWhileThePortIsStillProducing() throws Exception {
    CountDownLatch firstTripleProduced = new CountDownLatch(1);
    CountDownLatch mayProduceRest = new CountDownLatch(1);
    QueryResultStream stream =
        new QueryResultStream() {
          private int produced;

          @Override
          public QueryResult.Form form() {
            return QueryResult.Form.CONSTRUCT;
          }

          @Override
          public List<String> variables() {
            return List.of();
          }

          @Override
          public boolean askResult() {
            return false;
          }

          @Override
          public boolean hasNext() {
            if (produced == 1) {
              firstTripleProduced.countDown();
              try {
                if (!mayProduceRest.await(5, TimeUnit.SECONDS)) {
                  throw new IllegalStateException("The test did not let the stream continue");
                }
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
              }
            }
            return produced < 2;
          }

          @Override
          public Map<String, RDFTerm> nextRow() {
            throw new IllegalStateException("A graph stream has no rows");
          }

          @Override
          public Triple nextTriple() {
            produced++;
            return RDF.createTriple(
                RDF.createIRI(BASE + "/id/organisatie/" + produced),
                RDF.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
                RDF.createIRI(BASE + "/ns/co#Organisatie"));
          }

          @Override
          public boolean truncated() {
            return false;
          }

          @Override
          public void close() {}
        };
    StreamingQueryPort port =
        new StreamingQueryPort() {
          @Override
          public QueryResult execute(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            throw new UnsupportedOperationException("the materialised path must not run");
          }

          @Override
          public QueryResultStream executeStreaming(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            return stream;
          }
        };
    SparqlEndpointHandler handler = handler(port);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sparql");
    request.setParameter("query", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }");
    request.addHeader("Accept", "text/turtle");
    RecordingResponse response = new RecordingResponse();
    AtomicReference<Throwable> failure = new AtomicReference<>();

    Thread worker =
        new Thread(
            () -> {
              // RequestContextHolder is a ThreadLocal: bind the response on the worker thread.
              RequestContextHolder.setRequestAttributes(
                  new ServletRequestAttributes(request, response));
              try {
                handler.handle(request);
              } catch (Throwable e) {
                failure.set(e);
              }
            });
    worker.start();

    assertThat(firstTripleProduced.await(5, TimeUnit.SECONDS)).isTrue();
    awaitTrue(
        () -> response.bodyText().contains("organisatie/1"), "the first triple on the response");
    assertThat(response.bodyText()).doesNotContain("organisatie/2");
    mayProduceRest.countDown();
    worker.join(Duration.ofSeconds(5).toMillis());

    assertThat(failure.get()).isNull();
    assertThat(response.getContentType()).isEqualTo("text/turtle");
    // The streamed body is valid Turtle with both triples.
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(
        model,
        new ByteArrayInputStream(response.bodyText().getBytes(StandardCharsets.UTF_8)),
        Lang.TURTLE);
    assertThat(model.size()).isEqualTo(2);
  }

  @Test
  void aFailureInTheMiddleOfTheStreamPropagatesAfterTheEarlierRows() {
    QueryResultStream stream =
        new QueryResultStream() {
          private int produced;
          private boolean closed;

          @Override
          public QueryResult.Form form() {
            return QueryResult.Form.SELECT;
          }

          @Override
          public List<String> variables() {
            return List.of("s", "label");
          }

          @Override
          public boolean askResult() {
            return false;
          }

          @Override
          public boolean hasNext() {
            if (produced == 1) {
              // The data source fails after the first row, for example on its time-out.
              throw new SourceTimeoutException(
                  "The SPARQL endpoint did not answer within the configured time-out.",
                  new RuntimeException("simulated mid-stream failure"));
            }
            return produced < 2;
          }

          @Override
          public Map<String, RDFTerm> nextRow() {
            produced++;
            return row(produced);
          }

          @Override
          public Triple nextTriple() {
            throw new IllegalStateException("A SELECT stream has no triples");
          }

          @Override
          public boolean truncated() {
            return false;
          }

          @Override
          public void close() {
            closed = true;
          }
        };
    StreamingQueryPort port =
        new StreamingQueryPort() {
          @Override
          public QueryResult execute(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            throw new UnsupportedOperationException("the materialised path must not run");
          }

          @Override
          public QueryResultStream executeStreaming(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            return stream;
          }
        };
    SparqlEndpointHandler handler = handler(port);
    MockHttpServletRequest request = selectRequest(null);
    RecordingResponse response = new RecordingResponse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));

    // The failure propagates: the response is already committed, so the connection is aborted
    // rather than ended cleanly — a partial result is never mistaken for a complete one.
    assertThatThrownBy(() -> handler.handle(request)).isInstanceOf(SourceTimeoutException.class);
    // The bytes written before the failure are exactly the complete first row.
    assertThat(response.bodyText()).contains("organisatie/1").doesNotContain("organisatie/2");
  }

  @Test
  void theStreamedBytesAreTheSameTheMaterialisedPathWrites() throws Exception {
    List<Map<String, RDFTerm>> rows = List.of(row(1), row(2));
    QueryPort materialised = (userContext, query, timeout, maxResults) -> QueryResult.select(rows);
    StreamingQueryPort streaming =
        new StreamingQueryPort() {
          @Override
          public QueryResult execute(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            return QueryResult.select(rows);
          }

          @Override
          public QueryResultStream executeStreaming(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            return new QueryResultStream() {
              private int read;

              @Override
              public QueryResult.Form form() {
                return QueryResult.Form.SELECT;
              }

              @Override
              public List<String> variables() {
                return List.of("s", "label");
              }

              @Override
              public boolean askResult() {
                return false;
              }

              @Override
              public boolean hasNext() {
                return read < rows.size();
              }

              @Override
              public Map<String, RDFTerm> nextRow() {
                return rows.get(read++);
              }

              @Override
              public Triple nextTriple() {
                throw new IllegalStateException("A SELECT stream has no triples");
              }

              @Override
              public boolean truncated() {
                return false;
              }

              @Override
              public void close() {}
            };
          }
        };

    for (String accept :
        new String[] {
          null,
          "application/sparql-results+json",
          "text/csv",
          "text/tab-separated-values",
          "application/sparql-results+xml"
        }) {
      String materialisedBody = materialisedBody(handler(materialised), accept);
      String streamedBody = streamedBody(handler(streaming), accept);
      assertThat(streamedBody)
          .as("the streamed body for Accept %s", accept)
          .isEqualTo(materialisedBody);
    }
  }

  private static String materialisedBody(SparqlEndpointHandler handler, String accept)
      throws Exception {
    MockHttpServletRequest request = selectRequest(accept);
    RequestContextHolder.setRequestAttributes(
        new ServletRequestAttributes(request, new RecordingResponse()));
    ResponseEntity<?> entity = handler.handle(request);
    assertThat(entity).isNotNull();
    assertThat(entity.getBody()).isInstanceOf(byte[].class);
    return new String((byte[]) entity.getBody(), StandardCharsets.UTF_8);
  }

  private static String streamedBody(SparqlEndpointHandler handler, String accept)
      throws Exception {
    MockHttpServletRequest request = selectRequest(accept);
    RecordingResponse response = new RecordingResponse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
    ResponseEntity<?> entity = handler.handle(request);
    assertThat(entity).isNull();
    return response.bodyText();
  }

  @Test
  void aPortThatCannotStreamKeepsTheMaterialisedPath() throws Exception {
    QueryPort port =
        (userContext, query, timeout, maxResults) -> QueryResult.select(List.of(row(1)));
    SparqlEndpointHandler handler = handler(port);
    MockHttpServletRequest request = selectRequest(null);
    RecordingResponse response = new RecordingResponse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));

    ResponseEntity<?> entity = handler.handle(request);

    assertThat(entity).isNotNull();
    assertThat(entity.getHeaders().getFirst("Content-Length")).isNotNull();
    assertThat(new String((byte[]) entity.getBody(), StandardCharsets.UTF_8))
        .contains("organisatie/1");
    assertThat(response.bodyText()).isEmpty();
  }

  @Test
  void aHeadRequestKeepsTheMaterialisedPathWithItsContentLength() throws Exception {
    AtomicReference<Boolean> streamingCalled = new AtomicReference<>(false);
    StreamingQueryPort port =
        new StreamingQueryPort() {
          @Override
          public QueryResult execute(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            return QueryResult.select(List.of(row(1)));
          }

          @Override
          public QueryResultStream executeStreaming(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            streamingCalled.set(true);
            throw new UnsupportedOperationException("a HEAD must not stream");
          }
        };
    SparqlEndpointHandler handler = handler(port);
    MockHttpServletRequest request = new MockHttpServletRequest("HEAD", "/sparql");
    request.setParameter("query", "SELECT ?s ?label WHERE { ?s ?p ?label }");
    RecordingResponse response = new RecordingResponse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));

    ResponseEntity<?> entity = handler.handle(request);

    assertThat(entity).isNotNull();
    assertThat(streamingCalled.get()).isFalse();
    assertThat(entity.getHeaders().getFirst("Content-Length")).isNotNull();
    assertThat(entity.getBody()).isNull();
  }

  @Test
  void aGraphInJsonLdKeepsTheMaterialisedPath() throws Exception {
    AtomicReference<Boolean> streamingCalled = new AtomicReference<>(false);
    SimpleRDF rdf = new SimpleRDF();
    org.apache.commons.rdf.api.Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI(BASE + "/id/organisatie/42"),
        rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
        rdf.createIRI(BASE + "/ns/co#Organisatie"));
    StreamingQueryPort port =
        new StreamingQueryPort() {
          @Override
          public QueryResult execute(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            return QueryResult.graph(QueryResult.Form.CONSTRUCT, graph);
          }

          @Override
          public QueryResultStream executeStreaming(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            streamingCalled.set(true);
            throw new UnsupportedOperationException("JSON-LD needs the whole graph");
          }
        };
    SparqlEndpointHandler handler = handler(port);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sparql");
    request.setParameter("query", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }");
    request.addHeader("Accept", "application/ld+json");
    RecordingResponse response = new RecordingResponse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));

    ResponseEntity<?> entity = handler.handle(request);

    assertThat(entity).isNotNull();
    assertThat(streamingCalled.get()).isFalse();
    assertThat(entity.getHeaders().getFirst("Content-Length")).isNotNull();
  }

  @Test
  void anAskKeepsTheMaterialisedPath() throws Exception {
    AtomicReference<Boolean> streamingCalled = new AtomicReference<>(false);
    StreamingQueryPort port =
        new StreamingQueryPort() {
          @Override
          public QueryResult execute(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            return QueryResult.ask(true);
          }

          @Override
          public QueryResultStream executeStreaming(
              UserContext userContext, String query, Duration timeout, int maxResults) {
            streamingCalled.set(true);
            throw new UnsupportedOperationException("an ASK must not stream");
          }
        };
    SparqlEndpointHandler handler = handler(port);
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/sparql");
    request.setParameter("query", "ASK { ?s ?p ?o }");
    RecordingResponse response = new RecordingResponse();
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));

    ResponseEntity<?> entity = handler.handle(request);

    assertThat(entity).isNotNull();
    assertThat(streamingCalled.get()).isFalse();
    assertThat(new String((byte[]) entity.getBody(), StandardCharsets.UTF_8))
        .contains("\"boolean\":true");
  }
}
