package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResultStream;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Feature 081 (NFR-PERF-03, ADR 0109): {@link SparqlQueryPort#executeStreaming} reads the rows of a
 * SELECT and the triples of a CONSTRUCT/DESCRIBE from the endpoint as they arrive, while the
 * time-out and the maximum number of results keep holding and failures surface as the typed
 * exceptions of the shared contract, also in the middle of a stream. The materialising {@code
 * execute} is verified next to it, because both paths share the execution setup.
 */
class SparqlQueryPortStreamingTest {

  private static final UserContext CALLER = UserContext.of("anonymous", Set.of());
  private static final String SELECT = "SELECT ?s ?label WHERE { ?s ?p ?label }";
  private static final String CONSTRUCT = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }";
  private static final String DESCRIBE = "DESCRIBE <https://ex.org/s1>";
  private static final String ASK = "ASK { ?s ?p ?o }";

  private static final SimpleRDF RDF = new SimpleRDF();

  private HttpServer server;

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop(0);
      server = null;
    }
  }

  private URI startServer(com.sun.net.httpserver.HttpHandler handler) throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/sparql", handler);
    server.start();
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/sparql");
  }

  /**
   * A handler that answers with the given content type and writes the chunks with a gap between.
   */
  private com.sun.net.httpserver.HttpHandler drip(
      String contentType, List<String> chunks, long gapMillis, AtomicLong lastSendNanos) {
    return exchange -> drip(exchange, contentType, chunks, gapMillis, lastSendNanos);
  }

  private static void drip(
      HttpExchange exchange,
      String contentType,
      List<String> chunks,
      long gapMillis,
      AtomicLong lastSendNanos)
      throws IOException {
    try {
      exchange.getResponseHeaders().set("Content-Type", contentType);
      exchange.sendResponseHeaders(200, 0);
      OutputStream out = exchange.getResponseBody();
      for (String chunk : chunks) {
        out.write(chunk.getBytes(StandardCharsets.UTF_8));
        out.flush();
        Thread.sleep(gapMillis);
      }
      lastSendNanos.set(System.nanoTime());
      exchange.close();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      // The client stopped reading early (the result ceiling); that is the expected way out.
    }
  }

  private static List<String> tsvRows(int count) {
    List<String> chunks = new ArrayList<>();
    chunks.add("?s\t?label\n");
    for (int i = 1; i <= count; i++) {
      chunks.add("<https://ex.org/s" + i + ">\t\"label " + i + "\"\n");
    }
    return chunks;
  }

  private static List<String> ntriples(int count) {
    List<String> chunks = new ArrayList<>();
    for (int i = 1; i <= count; i++) {
      chunks.add("<https://ex.org/s" + i + "> <https://ex.org/p> <https://ex.org/o" + i + "> .\n");
    }
    return chunks;
  }

  @Test
  void selectRowsArriveAsTheEndpointSendsThem() throws Exception {
    AtomicLong lastSendNanos = new AtomicLong();
    URI endpoint = startServer(drip("text/tab-separated-values", tsvRows(4), 300, lastSendNanos));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    List<Map<String, RDFTerm>> rows = new ArrayList<>();
    long firstRowNanos = -1;
    try (QueryResultStream stream =
        port.executeStreaming(CALLER, SELECT, Duration.ofSeconds(10), 100)) {
      assertThat(stream.form()).isEqualTo(QueryResult.Form.SELECT);
      assertThat(stream.variables()).containsExactly("s", "label");
      while (stream.hasNext()) {
        Map<String, RDFTerm> row = stream.nextRow();
        if (firstRowNanos < 0) {
          firstRowNanos = System.nanoTime();
        }
        rows.add(row);
      }
      assertThat(stream.truncated()).isFalse();
    }

    assertThat(rows).hasSize(4);
    assertThat(rows.get(0).get("s")).isEqualTo(RDF.createIRI("https://ex.org/s1"));
    assertThat(rows.get(0).get("label")).isEqualTo(RDF.createLiteral("label 1"));
    assertThat(rows.get(3).get("s")).isEqualTo(RDF.createIRI("https://ex.org/s4"));
    // The first row was read while the endpoint was still sending the later ones: the result was
    // streamed, not materialised first. A materialising read could only start after lastSendNanos.
    assertThat(lastSendNanos.get()).isPositive();
    assertThat(firstRowNanos).isPositive().isLessThan(lastSendNanos.get());
  }

  @Test
  void selectRowsFromSparqlJsonAreMappedCorrectly() throws Exception {
    String json =
        "{\"head\":{\"vars\":[\"s\",\"label\"]},\"results\":{\"bindings\":["
            + "{\"s\":{\"type\":\"uri\",\"value\":\"https://ex.org/s1\"},"
            + "\"label\":{\"type\":\"literal\",\"value\":\"Organisatie 42\",\"xml:lang\":\"nl\"}},"
            + "{\"s\":{\"type\":\"uri\",\"value\":\"https://ex.org/s2\"},"
            + "\"label\":{\"type\":\"literal\",\"value\":\"42\",\"datatype\":\"http://www.w3.org/2001/XMLSchema#integer\"}}"
            + "]}}";
    URI endpoint =
        startServer(
            exchange -> {
              byte[] body = json.getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
              exchange.sendResponseHeaders(200, body.length);
              exchange.getResponseBody().write(body);
              exchange.close();
            });
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    List<Map<String, RDFTerm>> rows = new ArrayList<>();
    try (QueryResultStream stream =
        port.executeStreaming(CALLER, SELECT, Duration.ofSeconds(10), 100)) {
      assertThat(stream.variables()).containsExactly("s", "label");
      while (stream.hasNext()) {
        rows.add(stream.nextRow());
      }
    }

    assertThat(rows).hasSize(2);
    assertThat(rows.get(0).get("s")).isEqualTo(RDF.createIRI("https://ex.org/s1"));
    assertThat(rows.get(0).get("label")).isEqualTo(RDF.createLiteral("Organisatie 42", "nl"));
    assertThat(rows.get(1).get("label"))
        .isEqualTo(
            RDF.createLiteral("42", RDF.createIRI("http://www.w3.org/2001/XMLSchema#integer")));
  }

  @Test
  void constructTriplesArriveAsTheEndpointSendsThem() throws Exception {
    AtomicLong lastSendNanos = new AtomicLong();
    URI endpoint = startServer(drip("application/n-triples", ntriples(4), 300, lastSendNanos));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    List<Triple> triples = new ArrayList<>();
    long firstTripleNanos = -1;
    try (QueryResultStream stream =
        port.executeStreaming(CALLER, CONSTRUCT, Duration.ofSeconds(10), 100)) {
      assertThat(stream.form()).isEqualTo(QueryResult.Form.CONSTRUCT);
      assertThat(stream.variables()).isEmpty();
      while (stream.hasNext()) {
        Triple triple = stream.nextTriple();
        if (firstTripleNanos < 0) {
          firstTripleNanos = System.nanoTime();
        }
        triples.add(triple);
      }
      assertThat(stream.truncated()).isFalse();
    }

    assertThat(triples).hasSize(4);
    assertThat(triples.get(0).getSubject()).isEqualTo(RDF.createIRI("https://ex.org/s1"));
    assertThat(triples.get(0).getPredicate()).isEqualTo(RDF.createIRI("https://ex.org/p"));
    assertThat(triples.get(0).getObject()).isEqualTo(RDF.createIRI("https://ex.org/o1"));
    assertThat(firstTripleNanos).isPositive().isLessThan(lastSendNanos.get());
  }

  @Test
  void describeStreamsTriplesAsWell() throws Exception {
    URI endpoint = startServer(drip("application/n-triples", ntriples(2), 10, new AtomicLong()));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    List<Triple> triples = new ArrayList<>();
    try (QueryResultStream stream =
        port.executeStreaming(CALLER, DESCRIBE, Duration.ofSeconds(10), 100)) {
      assertThat(stream.form()).isEqualTo(QueryResult.Form.DESCRIBE);
      while (stream.hasNext()) {
        triples.add(stream.nextTriple());
      }
    }
    assertThat(triples).hasSize(2);
  }

  @Test
  void theResultCeilingTruncatesASelectStream() throws Exception {
    URI endpoint = startServer(drip("text/tab-separated-values", tsvRows(5), 10, new AtomicLong()));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    try (QueryResultStream stream =
        port.executeStreaming(CALLER, SELECT, Duration.ofSeconds(10), 2)) {
      List<Map<String, RDFTerm>> rows = new ArrayList<>();
      while (stream.hasNext()) {
        rows.add(stream.nextRow());
      }
      assertThat(rows).hasSize(2);
      assertThat(rows.get(1).get("s")).isEqualTo(RDF.createIRI("https://ex.org/s2"));
      assertThat(stream.hasNext()).isFalse();
      assertThat(stream.truncated()).isTrue();
      assertThatThrownBy(stream::nextRow).isInstanceOf(java.util.NoSuchElementException.class);
    }
  }

  @Test
  void aResultThatEndsAtTheCeilingIsNotReportedAsTruncated() throws Exception {
    URI endpoint = startServer(drip("text/tab-separated-values", tsvRows(2), 10, new AtomicLong()));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    try (QueryResultStream stream =
        port.executeStreaming(CALLER, SELECT, Duration.ofSeconds(10), 2)) {
      int rows = 0;
      while (stream.hasNext()) {
        stream.nextRow();
        rows++;
      }
      assertThat(rows).isEqualTo(2);
      assertThat(stream.truncated()).isFalse();
    }
  }

  @Test
  void theResultCeilingTruncatesAGraphStream() throws Exception {
    URI endpoint = startServer(drip("application/n-triples", ntriples(4), 10, new AtomicLong()));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    try (QueryResultStream stream =
        port.executeStreaming(CALLER, CONSTRUCT, Duration.ofSeconds(10), 2)) {
      List<Triple> triples = new ArrayList<>();
      while (stream.hasNext()) {
        triples.add(stream.nextTriple());
      }
      assertThat(triples).hasSize(2);
      assertThat(stream.truncated()).isTrue();
      assertThatThrownBy(stream::nextTriple).isInstanceOf(java.util.NoSuchElementException.class);
    }
  }

  @Test
  void anEndpointThatDoesNotAnswerWithinTheTimeoutIsReportedAsSourceTimeoutException()
      throws Exception {
    URI endpoint =
        startServer(
            exchange -> {
              try {
                // Answers far too late for the configured time-out of 200 ms.
                Thread.sleep(Duration.ofSeconds(5).toMillis());
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              exchange.sendResponseHeaders(200, -1);
              exchange.close();
            });
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    assertThatThrownBy(() -> port.executeStreaming(CALLER, SELECT, Duration.ofMillis(200), 100))
        .isInstanceOf(SourceTimeoutException.class)
        .hasMessage("The SPARQL endpoint did not answer within the configured time-out.");
  }

  @Test
  void aFailureInTheMiddleOfTheStreamSurfacesAfterTheEarlierRows() throws Exception {
    URI endpoint =
        startServer(
            exchange -> {
              try {
                exchange.getResponseHeaders().set("Content-Type", "text/tab-separated-values");
                exchange.sendResponseHeaders(200, 0);
                OutputStream out = exchange.getResponseBody();
                out.write(
                    "?s\t?label\n<https://ex.org/s1>\t\"label 1\"\n"
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
                Thread.sleep(200);
                // A broken row: an IRI that is never closed. The parser fails on it, after row 1.
                out.write("<https://ex.org/broken\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                exchange.close();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
            });
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    try (QueryResultStream stream =
        port.executeStreaming(CALLER, SELECT, Duration.ofSeconds(10), 100)) {
      assertThat(stream.hasNext()).isTrue();
      Map<String, RDFTerm> first = stream.nextRow();
      assertThat(first.get("s")).isEqualTo(RDF.createIRI("https://ex.org/s1"));
      // The failure surfaces as the typed exception of the shared contract, not as a silent end.
      assertThatThrownBy(stream::hasNext)
          .isInstanceOf(SourceException.class)
          .isNotInstanceOf(SourceTimeoutException.class)
          .hasMessage("The SPARQL endpoint could not be queried.");
    }
  }

  @Test
  void anAskIsAnsweredEagerly() throws Exception {
    URI endpoint =
        startServer(
            exchange -> {
              byte[] body = "{\"head\":{},\"boolean\":true}".getBytes(StandardCharsets.UTF_8);
              exchange.getResponseHeaders().set("Content-Type", "application/sparql-results+json");
              exchange.sendResponseHeaders(200, body.length);
              exchange.getResponseBody().write(body);
              exchange.close();
            });
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    try (QueryResultStream stream =
        port.executeStreaming(CALLER, ASK, Duration.ofSeconds(10), 100)) {
      assertThat(stream.form()).isEqualTo(QueryResult.Form.ASK);
      assertThat(stream.askResult()).isTrue();
      assertThat(stream.variables()).isEmpty();
      assertThat(stream.hasNext()).isFalse();
      assertThat(stream.truncated()).isFalse();
      assertThatThrownBy(stream::nextRow).isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(stream::nextTriple).isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void closingAStreamTwiceIsHarmless() throws Exception {
    URI endpoint = startServer(drip("text/tab-separated-values", tsvRows(1), 10, new AtomicLong()));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    QueryResultStream stream = port.executeStreaming(CALLER, SELECT, Duration.ofSeconds(10), 100);
    stream.close();
    stream.close();
  }

  @Test
  void theMaterialisingExecuteStillAnswersTheSameResults() throws Exception {
    URI endpoint = startServer(drip("text/tab-separated-values", tsvRows(2), 10, new AtomicLong()));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    QueryResult result = port.execute(CALLER, SELECT, Duration.ofSeconds(10), 100);

    assertThat(result.form()).isEqualTo(QueryResult.Form.SELECT);
    assertThat(result.rows()).hasSize(2);
    assertThat(result.rows().get(0).get("s")).isEqualTo(RDF.createIRI("https://ex.org/s1"));
    assertThat(result.rows().get(1).get("label")).isEqualTo(RDF.createLiteral("label 2"));
  }

  @Test
  void theMaterialisingExecuteStillAnswersAGraph() throws Exception {
    URI endpoint = startServer(drip("application/n-triples", ntriples(2), 10, new AtomicLong()));
    SparqlQueryPort port = new SparqlQueryPort(endpoint, null);

    QueryResult result = port.execute(CALLER, CONSTRUCT, Duration.ofSeconds(10), 100);

    assertThat(result.form()).isEqualTo(QueryResult.Form.CONSTRUCT);
    assertThat(result.graph().size()).isEqualTo(2);
  }
}
