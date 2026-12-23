package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ListQueries;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.QueryCatalog;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.jena.query.ParameterizedSparqlString;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QuerySolutionMap;
import org.apache.jena.query.Syntax;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies that {@link SparqlEndpointRepository} reports failures of the SPARQL endpoint as the
 * typed exceptions of the shared contract (FR-4, AC-4.2 and AC-4.3), and that it builds the binding
 * map of a list request from the variables of the resource (ADR 0015).
 */
class SparqlEndpointRepositoryTest {

  private static final String CONSTRUCT_QUERY = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }";

  private HttpServer hangingServer;

  @AfterEach
  void stopHangingServer() {
    if (hangingServer != null) {
      hangingServer.stop(0);
      hangingServer = null;
    }
  }

  private static QueryCatalog catalogReturningConstructQuery() {
    return (resource, profile) -> List.of(CONSTRUCT_QUERY);
  }

  private static SparqlEndpointRepository repository(URI endpoint, Duration timeout) {
    return new SparqlEndpointRepository(endpoint, null, catalogReturningConstructQuery(), timeout);
  }

  private static Query constructQuery() {
    return QueryFactory.create(CONSTRUCT_QUERY, Syntax.syntaxARQ);
  }

  @Test
  void refusedConnectionIsReportedAsSourceException() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      closedPort = socket.getLocalPort();
    }
    // The socket is closed again, so connecting to this port on 127.0.0.1 is refused.
    SparqlEndpointRepository repository =
        repository(
            URI.create("http://127.0.0.1:" + closedPort + "/sparql"), Duration.ofSeconds(10));

    assertThatThrownBy(
            () -> repository.executeConstructQuery(constructQuery(), new QuerySolutionMap()))
        .isInstanceOf(SourceException.class)
        .isNotInstanceOf(SourceTimeoutException.class)
        .hasMessage("The SPARQL endpoint could not be queried.")
        .hasCauseInstanceOf(Exception.class);
  }

  @Test
  void endpointThatDoesNotAnswerWithinTheTimeoutIsReportedAsSourceTimeoutException()
      throws IOException {
    hangingServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    hangingServer.createContext(
        "/sparql",
        exchange -> {
          try {
            // Answers far too late for the configured time-out of 100 ms.
            Thread.sleep(Duration.ofSeconds(5).toMillis());
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    hangingServer.start();
    URI endpoint =
        URI.create("http://127.0.0.1:" + hangingServer.getAddress().getPort() + "/sparql");
    SparqlEndpointRepository repository = repository(endpoint, Duration.ofMillis(100));

    assertThatThrownBy(
            () -> repository.executeConstructQuery(constructQuery(), new QuerySolutionMap()))
        .isInstanceOf(SourceTimeoutException.class)
        .hasMessage("The SPARQL endpoint did not answer within the configured time-out.");
  }

  private static SpResource listResource(Map<String, String> variables) {
    return new SpResource(
        "https://data.example.org", "/doc/stof", "benzeen", "stof", variables, "example:/doc/{id}");
  }

  @Test
  void listVariablesAreBoundAsRdfTermsAndThePagingWindowIsDerived() {
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    SpResource resource =
        listResource(
            Map.of(
                "property", "https://data.example.org/ns#element",
                "collection", "https://data.example.org/doc/stof/benzeen?_property=co:element",
                "page", "2",
                "pageSize", "100"));

    QuerySolutionMap bindings = repository.bindingsOf(resource);

    assertThat(bindings.get("resource").asResource().getURI())
        .isEqualTo("https://data.example.org/doc/stof/benzeen");
    assertThat(bindings.get("property").asResource().getURI())
        .isEqualTo("https://data.example.org/ns#element");
    assertThat(bindings.get("collection").asResource().getURI())
        .isEqualTo("https://data.example.org/doc/stof/benzeen?_property=co:element");
    assertThat(bindings.get("page").asLiteral().getInt()).isEqualTo(2);
    assertThat(bindings.get("pageSize").asLiteral().getInt()).isEqualTo(100);
    assertThat(bindings.get("listLimit").asLiteral().getInt()).isEqualTo(101);
    assertThat(bindings.get("listOffset").asLiteral().getInt()).isEqualTo(100);
    assertThat(bindings.get("pageSizeLimit").asLiteral().getInt()).isEqualTo(100);
    assertThat(bindings.get("hasMoreLimit").asLiteral().getInt()).isEqualTo(1);
    assertThat(bindings.get("hasMoreOffset").asLiteral().getInt()).isEqualTo(200);
    assertThat(bindings.get("countCeiling").asLiteral().getInt())
        .isEqualTo(ListQueries.COUNT_CEILING);
  }

  @Test
  void thePagingWindowDefaultsToTheFirstHundredMembers() {
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));

    QuerySolutionMap bindings = repository.bindingsOf(listResource(Map.of()));

    assertThat(bindings.get("listLimit").asLiteral().getInt()).isEqualTo(101);
    assertThat(bindings.get("listOffset").asLiteral().getInt()).isEqualTo(0);
    assertThat(bindings.get("pageSizeLimit").asLiteral().getInt()).isEqualTo(100);
    assertThat(bindings.get("hasMoreOffset").asLiteral().getInt()).isEqualTo(100);
    // Without a collection variable, the document URI is bound as the collection: the web side
    // re-roots the page's triples at the list URI (doc URI plus query string).
    assertThat(bindings.get("collection").asResource().getURI())
        .isEqualTo("https://data.example.org/doc/stof/benzeen");
  }

  @Test
  void theSearchKeywordIsBoundAsAPlainLiteralAndStaysInsideItsStringLiteral() {
    // Feature 041 (FR-HTML-05): the _search keyword is untrusted input; it is bound as a plain
    // literal, so the parameterized substitution escapes it and it cannot inject query syntax.
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    String keyword = "x\" . ?s ?p ?o . #";
    QuerySolutionMap bindings =
        repository.bindingsOf(
            listResource(
                Map.of(
                    "property", "https://data.example.org/ns#element",
                    "collection", "https://data.example.org/doc/stof/benzeen?_property=co:element",
                    "page", "1",
                    "pageSize", "25",
                    "search", keyword)));

    assertThat(bindings.get("search").isLiteral()).isTrue();
    assertThat(bindings.get("search").asLiteral().getLexicalForm()).isEqualTo(keyword);

    for (String template :
        List.of(
            ListQueries.propertyListSearchQueries().get(0),
            ListQueries.propertyListSearchQueries().get(1),
            ListQueries.inverseListSearchQueries().get(0),
            ListQueries.inverseListSearchQueries().get(1))) {
      String substituted =
          new ParameterizedSparqlString(
                  SparqlEndpointRepository.substituteWindowVariables(template, bindings), bindings)
              .toString();
      assertThat(substituted).contains("\"x\\\" . ?s ?p ?o . #\"");
      assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
    }
  }

  @Test
  void listTemplatesStillParseOnceTheBindingsAreSubstitutedIntoThem() {
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    QuerySolutionMap bindings =
        repository.bindingsOf(
            listResource(
                Map.of(
                    "property", "https://data.example.org/ns#element",
                    "collection", "https://data.example.org/doc/stof/benzeen?_property=co:element",
                    "page", "3",
                    "pageSize", "25")));

    List<String> templates =
        List.of(
                ListQueries.propertyListQueries(),
                ListQueries.inverseListQueries(),
                ListQueries.inverseOverviewQueries())
            .stream()
            .flatMap(List::stream)
            .toList();

    assertThat(templates)
        .allSatisfy(
            template -> {
              // The repository substitutes the bindings into the template text before parsing,
              // so that the paging variables may stand in the LIMIT and OFFSET clauses.
              String substituted =
                  new ParameterizedSparqlString(
                          SparqlEndpointRepository.substituteWindowVariables(template, bindings),
                          bindings)
                      .toString();
              Query query = QueryFactory.create(substituted, Syntax.syntaxARQ);
              assertThat(query.isConstructType()).isTrue();
            });

    String page =
        new ParameterizedSparqlString(
                SparqlEndpointRepository.substituteWindowVariables(
                    ListQueries.propertyListQueries().get(0), bindings),
                bindings)
            .toString();
    Query pageQuery = QueryFactory.create(page, Syntax.syntaxARQ);
    assertThat(pageQuery.isConstructType()).isTrue();
    // The paging window of the page query is a literal in the substituted template, so that any
    // SPARQL 1.1 endpoint can run it: the fetch takes N+1 rows, the emission only the first N.
    assertThat(page.replaceAll("\\s+", " ")).contains("LIMIT 26 OFFSET 50");
    assertThat(page.replaceAll("\\s+", " ")).contains("LIMIT 25");
    assertThat(
            new ParameterizedSparqlString(
                    SparqlEndpointRepository.substituteWindowVariables(
                        ListQueries.propertyListQueries().get(1), bindings),
                    bindings)
                .toString()
                .replaceAll("\\s+", " "))
        .contains("LIMIT 1 OFFSET 75");
  }
}
