package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ListQueries;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.QueryCatalog;
import be.vlaanderen.omgeving.spiegel.model.ListPageGraph;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.InvalidQueryBindingException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.Graph;
import org.apache.jena.datatypes.TypeMapper;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.Dataset;
import org.apache.jena.query.DatasetFactory;
import org.apache.jena.query.ParameterizedSparqlString;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.query.QuerySolutionMap;
import org.apache.jena.query.Syntax;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.ResourceFactory;
import org.apache.jena.sparql.ARQException;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.XSD;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies that {@link SparqlEndpointRepository} reports failures of the SPARQL endpoint as the
 * typed exceptions of the shared contract (FR-4, AC-4.2 and AC-4.3), and that it builds the binding
 * map of a list request from the variables of the resource (ADR 0015).
 */
class SparqlEndpointRepositoryTest {

  private static final String CONSTRUCT_QUERY = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }";
  private static final String EX = "https://data.example.org/ns#";
  private static final String COLLECTION = "https://data.example.org/collection/emissions";
  private static final String ORDERED_TURTLE_RESPONSE =
      """
      @prefix hydra: <http://www.w3.org/ns/hydra/core#> .
      @prefix ex: <https://data.example.org/ns#> .
      @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
      <https://data.example.org/collection/emissions> hydra:member ex:c .
      ex:c rdfs:label "Gamma"@nl .
      <https://data.example.org/collection/emissions> hydra:member ex:a .
      <https://data.example.org/collection/emissions> hydra:member ex:b .
      <https://data.example.org/collection/emissions> hydra:member ex:b .
      <https://data.example.org/other> hydra:member ex:b .
      <https://data.example.org/collection/emissions> hydra:member _:blank .
      <https://data.example.org/collection/emissions> hydra:member "literal" .
      <https://data.example.org/other> hydra:member ex:a .
      """;
  private static final String SECOND_TURTLE_RESPONSE =
      """
      @prefix hydra: <http://www.w3.org/ns/hydra/core#> .
      @prefix ex: <https://data.example.org/ns#> .
      <https://data.example.org/collection/emissions> hydra:member ex:d .
      <https://data.example.org/collection/emissions> hydra:member ex:c .
      """;

  private HttpServer hangingServer;
  private HttpServer emissionOrderServer;

  @AfterEach
  void stopServers() {
    if (hangingServer != null) {
      hangingServer.stop(0);
      hangingServer = null;
    }
    if (emissionOrderServer != null) {
      emissionOrderServer.stop(0);
      emissionOrderServer = null;
    }
  }

  private static QueryCatalog catalogReturningConstructQuery() {
    return (resource, profile) -> List.of(CONSTRUCT_QUERY);
  }

  private static SparqlEndpointRepository repository(URI endpoint, Duration timeout) {
    return new SparqlEndpointRepository(endpoint, null, catalogReturningConstructQuery(), timeout);
  }

  private static SparqlEndpointRepository emissionOrderRepository(
      URI endpoint, QueryCatalog catalog, boolean enabled) {
    return new SparqlEndpointRepository(
        endpoint, null, catalog, Duration.ofSeconds(5), Map.of(), null, null, enabled);
  }

  private URI startEmissionOrderServer(AtomicInteger requests, List<String> responses)
      throws IOException {
    emissionOrderServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    emissionOrderServer.createContext(
        "/sparql",
        exchange -> {
          int index = requests.getAndIncrement();
          exchange.getRequestBody().readAllBytes();
          byte[] body =
              responses.get(Math.min(index, responses.size() - 1)).getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "text/turtle; charset=utf-8");
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    emissionOrderServer.start();
    return URI.create("http://127.0.0.1:" + emissionOrderServer.getAddress().getPort() + "/sparql");
  }

  /**
   * The list-contract variables every genuine list request carries (ADR 0015, decision 3): the list
   * URI as {@code collection}, the 1-based {@code page} and the {@code pageSize}, exactly as the
   * web handlers set them. The shared bare {@code _inverse} overview carries exactly these three —
   * no {@code property} or {@code inverse} variable.
   */
  private static Map<String, String> listVariables() {
    return Map.of("collection", COLLECTION, "page", "1", "pageSize", "100");
  }

  private static Graph findGraph(
      SparqlEndpointRepository repository,
      String resourceType,
      String profile,
      Map<String, String> variables) {
    SpResource resource =
        new SpResource(
            "https://data.example.org",
            "/collection",
            "emissions",
            resourceType,
            variables,
            "example:/collection");
    return repository
        .findByResource(UserContext.of("test", Set.of()), resource, new Profile(profile))
        .orElseThrow();
  }

  private static void assertPlainSimpleRdfDelegate(ListPageGraph graph)
      throws ReflectiveOperationException {
    Field delegateField = ListPageGraph.class.getDeclaredField("delegate");
    delegateField.setAccessible(true);
    Object delegate = delegateField.get(graph);
    assertThat(delegate.getClass().getName()).isEqualTo("org.apache.commons.rdf.simple.GraphImpl");
    Field triplesField = delegate.getClass().getDeclaredField("triples");
    triplesField.setAccessible(true);
    assertThat(triplesField.get(delegate)).isInstanceOf(HashSet.class);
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

  @Test
  void datatypePrefixedKeysBindTheBareNameWithTheMatchingTerm() {
    // Feature 087 (ADR 0115): a variable key with a reserved datatype prefix binds the bare name
    // after the prefix as the matching RDF term.
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    QuerySolutionMap bindings =
        repository.bindingsOf(
            listResource(
                Map.of(
                    "integer:year", "2024",
                    "date:from", "2024-01-31",
                    "string:label", "benzeen",
                    "iri:substance", "https://data.example.org/ns#benzeen")));

    assertThat(bindings.get("year").isLiteral()).isTrue();
    assertThat(bindings.get("year").asLiteral().getLexicalForm()).isEqualTo("2024");
    assertThat(bindings.get("year").asLiteral().getDatatypeURI())
        .isEqualTo("http://www.w3.org/2001/XMLSchema#integer");
    assertThat(bindings.get("from").asLiteral().getDatatypeURI())
        .isEqualTo("http://www.w3.org/2001/XMLSchema#date");
    assertThat(bindings.get("from").asLiteral().getLexicalForm()).isEqualTo("2024-01-31");
    assertThat(bindings.get("label").asLiteral().getLexicalForm()).isEqualTo("benzeen");
    assertThat(bindings.get("label").asLiteral().getDatatypeURI())
        .isEqualTo("http://www.w3.org/2001/XMLSchema#string");
    assertThat(bindings.get("substance").isResource()).isTrue();
    assertThat(bindings.get("substance").asResource().getURI())
        .isEqualTo("https://data.example.org/ns#benzeen");
    // The prefixed keys themselves are not bound.
    assertThat(bindings.get("integer:year")).isNull();
  }

  @Test
  void keysWithoutAPrefixKeepTodaysBinding() {
    // Feature 087: the encoding cannot collide with an existing key; unprefixed keys bind as
    // before (an IRI resource for a plain variable).
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    QuerySolutionMap bindings =
        repository.bindingsOf(
            listResource(Map.of("property", "https://data.example.org/ns#element")));
    assertThat(bindings.get("property").asResource().getURI())
        .isEqualTo("https://data.example.org/ns#element");
  }

  @Test
  void theSortTokenIsSubstitutedTextuallyBeforeParsingAndNotAsATerm() {
    // Feature 087 (ADR 0115): ?sort is replaced by the clause text, never bound as a term — the
    // clause must not appear quoted as a string literal in the substituted query.
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    QuerySolutionMap bindings =
        repository.bindingsOf(
            listResource(
                Map.of(
                    "collection", "https://data.example.org/collection/emissions",
                    "page", "1",
                    "pageSize", "25",
                    "sort", "DESC(?date)")));
    String query =
        "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member }"
            + " WHERE { ?member a <http://www.w3.org/2004/02/skos/core#Concept> ;"
            + " <https://data.example.org/ns#date> ?date }"
            + " ORDER BY ?sort LIMIT ?listLimit OFFSET ?listOffset";

    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);

    assertThat(substituted).contains("ORDER BY DESC(?date)");
    assertThat(substituted).doesNotContain("\"DESC(?date)\"");
    assertThat(substituted).contains("LIMIT 26 OFFSET 0");
    assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
  }

  @Test
  void theSortSubstitutionLeavesALongerVariableNameUntouched() {
    // The word boundary keeps a tenant variable such as ?sortOrder intact.
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("sort", ResourceFactory.createPlainLiteral("DESC(?date)"));
    String substituted =
        SparqlEndpointRepository.substituteSortVariable(
            "SELECT * WHERE { ?s ?p ?sortOrder } ORDER BY ?sort", bindings);
    assertThat(substituted).contains("?sortOrder");
    assertThat(substituted).contains("ORDER BY DESC(?date)");
  }

  @Test
  void aNonClauseValueInTheSortBindingIsNeverSplicedIntoQueryText() {
    // Security regression (feature 087 review, HIGH): if a raw client value ever reaches the
    // reserved 'sort' binding — e.g. through a misconfigured filter whose variable collides with
    // the placeholder — it must not be spliced into the query text unescaped. Only a value with
    // the exact shape of a configuration-built clause is substituted; anything else is not
    // spliced (the placeholder itself remains in the text, pinned below).
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("sort", ResourceFactory.createPlainLiteral("x\" . ?s ?p ?o . #"));
    String query = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o . FILTER(?o = ?sort) }";

    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);

    assertThat(substituted).doesNotContain("x\" . ?s ?p ?o . #");
    assertThat(substituted).doesNotContain("FILTER(?o = x");
  }

  @Test
  void aShapeFailingSortValueLeavesThePlaceholderUnboundAndTheQueryParses() {
    // Honest pin of the guard's shape-failing behaviour (feature 087 review, LOW-1): a value
    // outside the clause shape is not spliced, but the ?sort placeholder is NOT removed from the
    // query text either — it remains as an unbound variable, and the query still parses and runs
    // (unsorted). An earlier javadoc/ADR/spec wording claimed such a value "stays out of the query
    // text entirely"; that overclaim is corrected there and pinned honestly here.
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("sort", ResourceFactory.createPlainLiteral("?x } DROP ALL"));
    String query = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o } ORDER BY ?sort";

    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);

    assertThat(substituted).doesNotContain("DROP ALL");
    assertThat(substituted).contains("ORDER BY ?sort");
    assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
  }

  @Test
  void aVariableShapedValueInTheSortBindingIsSpliced() {
    // Honest pin of the guard's residual (feature 087 review, LOW-1): the shape check is a regex,
    // not a comparison against the clauses the validated configuration can produce, so a
    // variable-shaped raw value (?x, ASC(?x), DESC(?x)) still matches and is spliced. The residual
    // is closed at start-up validation, not by this guard: the validator reserves the 'sort' name
    // and refuses path-template variables colliding with the reserved names or the endpoint's
    // filter/sort variables (LOW-2), so no client-controlled value can reach the binding. The
    // guard's job is keeping arbitrary syntax out of the query text.
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("sort", ResourceFactory.createPlainLiteral("?x"));
    String query = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o } ORDER BY ?sort";

    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);

    assertThat(substituted).contains("ORDER BY ?x");
    assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
  }

  @Test
  void aClauseShapedValueInTheSortBindingIsStillSubstituted() {
    // The guard must not break the feature: a clause built from validated configuration keeps its
    // exact shape and is substituted into the ORDER BY placeholder.
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("sort", ResourceFactory.createPlainLiteral("DESC(?date)"));
    String query = "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o } ORDER BY ?sort";

    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);

    assertThat(substituted).contains("ORDER BY DESC(?date)");
    assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
  }

  @Test
  void aSortPlaceholderInsideAClientStringLiteralIsNotRewritten() {
    // Correctness regression (feature 087 review, MEDIUM): a client filter value containing the
    // text '?sort' must survive substitution intact. The reserved-placeholder substitution runs
    // before the parameterized substitution introduces client literals, so it can never rewrite a
    // client string literal — only the intended ORDER BY placeholder is substituted.
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("label", ResourceFactory.createPlainLiteral("what ?sort is this"));
    bindings.add("sort", ResourceFactory.createPlainLiteral("DESC(?date)"));
    String query =
        "CONSTRUCT { ?s ?p ?o } WHERE { ?s <https://data.example.org/ns#label> ?label }"
            + " ORDER BY ?sort";

    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);

    // The client's literal keeps its '?sort' text, escaped as one literal by the parameterized
    // substitution; only the ORDER BY placeholder becomes the clause.
    assertThat(substituted).contains("\"what ?sort is this\"");
    assertThat(substituted).contains("ORDER BY DESC(?date)");
    assertThat(substituted).doesNotContain("what DESC(?date) is this");
    assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
  }

  @Test
  void aMaliciousFilterValueStaysInsideOneEscapedLiteral() {
    // Feature 087 (AC-1.5): injection-safe by construction, as ADR 0068 argues for _search — the
    // value is bound as a plain literal and the parameterized substitution escapes it.
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    String craft = "x\" . ?s ?p ?o . #";
    QuerySolutionMap bindings = repository.bindingsOf(listResource(Map.of("string:label", craft)));

    assertThat(bindings.get("label").isLiteral()).isTrue();
    assertThat(bindings.get("label").asLiteral().getLexicalForm()).isEqualTo(craft);

    String query =
        "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member }"
            + " WHERE { ?member <http://www.w3.org/2000/01/rdf-schema#label> ?label ."
            + " FILTER(CONTAINS(?label, ?label)) }";
    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);
    assertThat(substituted).contains("\"x\\\" . ?s ?p ?o . #\"");
    assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
  }

  @Test
  void aPathValueWithAnIriBreakoutCharacterIsReportedAsAnInvalidQueryBinding() {
    // Follow-up A5 of the feature 087 security review: a client path segment containing > is
    // bound as an IRI term (variableTerm -> ResourceFactory.createResource, which does not itself
    // refuse the character), and the parameterized substitution then refuses the term — Jena's
    // injection guard. That is a client error, answered 400 invalid-request, not a failure of the
    // data source, and the query is never parsed or run. Red-first: before the translation this
    // surfaced as an untranslated ARQException, which the web layer answered with a 500.
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    SpResource resource = listResource(Map.of("concept", "https://data.example.org/id/foo>bar"));

    assertThatThrownBy(
            () ->
                repository.findByResource(
                    UserContext.of("test", Set.of()), resource, new Profile("describe")))
        .isInstanceOf(InvalidQueryBindingException.class)
        .hasCauseInstanceOf(ARQException.class);
  }

  @Test
  void aMalformedServerTemplateIsNotTranslatedIntoAClientError() {
    // Preservation: a parse failure of the trusted server-side query template is a server error,
    // not a client error. The translation wraps only the binding step, so the parse failure stays
    // a QueryParseException and is never mistaken for an unbindable request value.
    QueryCatalog malformedTemplate =
        (resource, profile) -> List.of("CONSTRUCT { ?s ?p } WHERE { ??? }");
    SparqlEndpointRepository repository =
        new SparqlEndpointRepository(
            URI.create("http://127.0.0.1:1/sparql"),
            null,
            malformedTemplate,
            Duration.ofSeconds(1));

    assertThatThrownBy(
            () ->
                repository.findByResource(
                    UserContext.of("test", Set.of()),
                    listResource(Map.of()),
                    new Profile("describe")))
        .isInstanceOf(QueryParseException.class)
        .isNotInstanceOf(InvalidQueryBindingException.class);
  }

  @Test
  void aRequestValueThatBreaksTheQueryParseIsReportedAsAnInvalidQueryBinding() {
    // ADR 0115 residual, closed: a request value the injection guard does not refuse — a space
    // bound as an IRI — is substituted into the template text and breaks the parse. The template
    // re-parsed with safe placeholder bindings of the same term kinds parses, so the request
    // values necessarily caused the failure: a client error (InvalidQueryBindingException, answered
    // 400 invalid-request at the web layer), not an untranslated QueryParseException answered 500.
    // Red-first: before the parse attribution this surfaced as the raw QueryParseException.
    QueryCatalog catalog =
        (resource, profile) -> List.of("CONSTRUCT { ?concept ?p ?o } WHERE { ?concept ?p ?o }");
    SparqlEndpointRepository repository =
        new SparqlEndpointRepository(
            URI.create("http://127.0.0.1:1/sparql"), null, catalog, Duration.ofSeconds(1));
    SpResource resource = listResource(Map.of("concept", "https://data.example.org/id/foo bar"));

    assertThatThrownBy(
            () ->
                repository.findByResource(
                    UserContext.of("test", Set.of()), resource, new Profile("describe")))
        .isInstanceOf(InvalidQueryBindingException.class)
        .hasCauseInstanceOf(QueryParseException.class);
  }

  @Test
  void aMalformedServerTemplateKeepsTheServerErrorEvenWhenARequestValueIsAlsoDirty() {
    // Preservation for the parse attribution: the template does not parse even with safe
    // placeholder bindings, so the template itself is misconfigured and the original
    // QueryParseException propagates as a server error — no parse failure is blanket-mapped to a
    // client error, also not when a request value is dirty at the same time.
    QueryCatalog malformedTemplate =
        (resource, profile) -> List.of("CONSTRUCT { ?concept ?p } WHERE { ??? }");
    SparqlEndpointRepository repository =
        new SparqlEndpointRepository(
            URI.create("http://127.0.0.1:1/sparql"),
            null,
            malformedTemplate,
            Duration.ofSeconds(1));
    SpResource resource = listResource(Map.of("concept", "https://data.example.org/id/foo bar"));

    assertThatThrownBy(
            () ->
                repository.findByResource(
                    UserContext.of("test", Set.of()), resource, new Profile("describe")))
        .isInstanceOf(QueryParseException.class)
        .isNotInstanceOf(InvalidQueryBindingException.class);
  }

  /**
   * A query-collection page query (feature 087) with the filter variable, the {@code ORDER BY
   * ?sort} placeholder and the paging window, modelled on the shipped list templates: the inner
   * subquery fetches N+1 rows of the filtered, sorted set, the outer emits only the first N.
   */
  private static final String COLLECTION_PAGE_QUERY =
      """
      PREFIX hydra: <http://www.w3.org/ns/hydra/core#>
      PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
      PREFIX ex: <https://data.example.org/ns#>
      CONSTRUCT { ?collection hydra:member ?member . }
      WHERE {
        {
          SELECT ?member
          WHERE {
            {
              SELECT DISTINCT ?member ?date
              WHERE {
                ?member a skos:Concept ; ex:year ?yearValue ; ex:date ?date .
                FILTER(?yearValue = ?year)
              }
              ORDER BY ?sort
              LIMIT ?listLimit OFFSET ?listOffset
            }
          }
          ORDER BY ?sort
          LIMIT ?pageSizeLimit
        }
      }
      """;

  /** The companion has-more query over the same filtered, sorted set. */
  private static final String COLLECTION_HAS_MORE_QUERY =
      """
      PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
      PREFIX ex: <https://data.example.org/ns#>
      PREFIX spiegel: <https://w3id.org/spiegel/ns/>
      CONSTRUCT { ?collection spiegel:hasMore "true" . }
      WHERE {
        {
          SELECT ?extra
          WHERE {
            ?extra a skos:Concept ; ex:year ?yearValue ; ex:date ?date .
            FILTER(?yearValue = ?year)
          }
          ORDER BY ?sort
          LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset
        }
      }
      """;

  @Test
  void aFilteredAndSortedPageConstructsExactlyTheMatchingMembersInMemory() {
    // Feature 087 (AC-1.1/1.2/2.1): executed against an in-memory ARQ dataset, the filter binding
    // selects the matching members, the textual sort clause orders them, and the page and the
    // has-more marker page over the same filtered, sorted set.
    //
    // Contract note: whether an absent filter leaves the list unfiltered is the tenant query's
    // documented contract (the ADR 0069 stance — documented, not verified). A FILTER referencing
    // the filter variable rejects every row while the variable is unbound, and !BOUND(?variable)
    // does not survive the parameterized substitution (the bound variable is replaced by its
    // literal, and BOUND requires a variable), so the tenant writes the optionality into the
    // query's shape. That the handler omits the variable for a blank or absent filter is pinned by
    // QueryCollectionFilterSortIntegrationTest.
    Dataset dataset = DatasetFactory.createTxnMem();
    Model data = dataset.getDefaultModel();
    String ex = "https://data.example.org/ns#";
    addConcept(data, ex, "a", 2024, "2024-01-15");
    addConcept(data, ex, "b", 2024, "2024-06-15");
    addConcept(data, ex, "c", 2023, "2023-03-01");

    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));

    // Page 1 of the 2024 members sorted by descending date, one member per page: the filtered,
    // sorted set is [b, a] (c is filtered out), so page 1 emits b and the marker signals a.
    QuerySolutionMap pageOne =
        repository.bindingsOf(
            listResource(
                Map.of(
                    "collection", "https://data.example.org/collection/emissions",
                    "page", "1",
                    "pageSize", "1",
                    "integer:year", "2024",
                    "sort", "DESC(?date)")));
    Model page = runInMemory(COLLECTION_PAGE_QUERY, pageOne, dataset);
    assertThat(membersOf(page)).containsExactly(ex + "b");
    Model hasMore = runInMemory(COLLECTION_HAS_MORE_QUERY, pageOne, dataset);
    assertThat(
            hasMore.contains(
                null,
                hasMore.createProperty("https://w3id.org/spiegel/ns/hasMore"),
                (RDFNode) null))
        .isTrue();

    // Page 2 emits a and has no next page.
    QuerySolutionMap pageTwo =
        repository.bindingsOf(
            listResource(
                Map.of(
                    "collection", "https://data.example.org/collection/emissions",
                    "page", "2",
                    "pageSize", "1",
                    "integer:year", "2024",
                    "sort", "DESC(?date)")));
    assertThat(membersOf(runInMemory(COLLECTION_PAGE_QUERY, pageTwo, dataset)))
        .containsExactly(ex + "a");
    assertThat(
            runInMemory(COLLECTION_HAS_MORE_QUERY, pageTwo, dataset)
                .contains(
                    null,
                    hasMore.createProperty("https://w3id.org/spiegel/ns/hasMore"),
                    (RDFNode) null))
        .isFalse();
  }

  @Test
  void httpCapturePreservesDocumentOrderDeduplicatesAndExcludesNonNamedMembers() throws Exception {
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph = findGraph(repository, "collection", ListQueries.LIST_PROFILE, listVariables());

    assertThat(graph).isInstanceOf(ListPageGraph.class);
    ListPageGraph listPage = (ListPageGraph) graph;
    assertThat(listPage.memberOrder()).containsExactly(EX + "c", EX + "a", EX + "b");
    assertThat(listPage.size()).isEqualTo(8L);
    assertPlainSimpleRdfDelegate(listPage);
    // A normal production query collection contributes one query, executed exactly once.
    assertThat(requests).hasValue(1);
  }

  @Test
  void documentListIsCapturedWhenEmissionOrderIsEnabled() throws Exception {
    // Emission B1 (design analysis §2.1): the gate widens to resourceType "document" on the list
    // profile, so a genuine document list — one that carries the list-contract variables
    // collection, page and pageSize, here next to the property of a _property list — is captured
    // exactly like a query collection: same single drain, same deduplication at first occurrence,
    // same exclusion of blank nodes and literals.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph =
        findGraph(
            repository,
            "document",
            ListQueries.LIST_PROFILE,
            Map.of(
                "property",
                EX + "element",
                "collection",
                COLLECTION,
                "page",
                "1",
                "pageSize",
                "100"));

    assertThat(graph).isInstanceOf(ListPageGraph.class);
    ListPageGraph listPage = (ListPageGraph) graph;
    assertThat(listPage.memberOrder()).containsExactly(EX + "c", EX + "a", EX + "b");
    assertThat(listPage.size()).isEqualTo(8L);
    assertPlainSimpleRdfDelegate(listPage);
    assertThat(requests).hasValue(1);
  }

  @Test
  void bareInverseOverviewListRequestStillCaptures() throws Exception {
    // Preservation pin for the shared inverse-overview case: a bare _inverse overview is a genuine
    // list request — the document handler sets collection, page and pageSize but no property or
    // inverse variable — so it keeps capturing under the tightened gate, exactly like the property
    // list above.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph = findGraph(repository, "document", ListQueries.LIST_PROFILE, listVariables());

    assertThat(graph).isInstanceOf(ListPageGraph.class);
    ListPageGraph listPage = (ListPageGraph) graph;
    assertThat(listPage.memberOrder()).containsExactly(EX + "c", EX + "a", EX + "b");
    assertThat(requests).hasValue(1);
  }

  @Test
  void listNamedDocumentDescriptionWithoutListContractVariablesStaysOnThePlainGraphPath()
      throws IOException {
    // Emission B1 gate regression, red-first: a non-list document description negotiated or forced
    // onto the list profile carries description variables (describes, document, path variables),
    // not the list-contract variables collection/page/pageSize, so it must stay on the plain path
    // even when capture is enabled. Before the gate required the list-contract variables, the list
    // profile plus resourceType "document" was enough to capture — this test was red.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph =
        findGraph(
            repository,
            "document",
            ListQueries.LIST_PROFILE,
            Map.of(
                "describes", "resource",
                "document", "https://data.example.org/doc/stof/benzeen"));

    assertThat(graph).isNotInstanceOf(ListPageGraph.class);
    assertThat(graph.size()).isEqualTo(8L);
    assertThat(requests).hasValue(1);
  }

  @Test
  void listNamedCollectionDescriptionWithoutListContractVariablesStaysOnThePlainGraphPath()
      throws IOException {
    // Emission B1 gate regression, red-first: the same hole existed for resourceType "collection" —
    // a subject-bound collection description forced onto the list profile captured before the gate
    // required the list-contract variables.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph =
        findGraph(
            repository, "collection", ListQueries.LIST_PROFILE, Map.of("describes", "resource"));

    assertThat(graph).isNotInstanceOf(ListPageGraph.class);
    assertThat(graph.size()).isEqualTo(8L);
    assertThat(requests).hasValue(1);
  }

  @Test
  void listProfileMissingAnyOneListContractVariableStaysOnThePlainGraphPath() throws IOException {
    // Emission B1 gate regression, red-first: collection, page and pageSize are each load-bearing.
    // With any one of them absent, or the whole variables map absent, the request is not a genuine
    // list request and stays on the plain path. The old gate captured every one of these variants.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    List<Map<String, String>> incomplete =
        List.of(
            Map.of("page", "1", "pageSize", "100"),
            Map.of("collection", COLLECTION, "pageSize", "100"),
            Map.of("collection", COLLECTION, "page", "1"));
    for (Map<String, String> variables : incomplete) {
      Graph graph = findGraph(repository, "document", ListQueries.LIST_PROFILE, variables);
      assertThat(graph).isNotInstanceOf(ListPageGraph.class);
      assertThat(graph.size()).isEqualTo(8L);
    }
    Graph noVariables = findGraph(repository, "document", ListQueries.LIST_PROFILE, null);
    assertThat(noVariables).isNotInstanceOf(ListPageGraph.class);

    assertThat(requests).hasValue(incomplete.size() + 1);
  }

  @Test
  void documentDescriptionStaysOnThePlainGraphPathWhenCaptureIsEnabled() throws IOException {
    // Preservation pin: the gate still requires the list profile, so a document description (any
    // other profile) keeps the existing plain-graph path even when capture is enabled — here with
    // the list-contract variables present, so the profile is the only condition that keeps it
    // plain.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph = findGraph(repository, "document", "describe", listVariables());

    assertThat(graph).isNotInstanceOf(ListPageGraph.class);
    assertThat(graph.size()).isEqualTo(8L);
    assertThat(requests).hasValue(1);
  }

  @Test
  void documentListStaysOnThePlainGraphPathWhenEmissionOrderIsDisabled() throws IOException {
    // Preservation pin: the gate still requires the opt-in flag, so a genuine document list (list
    // profile, list-contract variables present) on a source with emission-order false (or absent)
    // keeps the existing plain-graph path — the flag is the only condition that keeps it plain.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), false);

    Graph graph = findGraph(repository, "document", ListQueries.LIST_PROFILE, listVariables());

    assertThat(graph).isNotInstanceOf(ListPageGraph.class);
    assertThat(graph.size()).isEqualTo(8L);
    assertThat(requests).hasValue(1);
  }

  @Test
  void anotherResourceTypeStaysOnThePlainGraphPathOnTheListProfile() throws IOException {
    // Negative pin: the gate names exactly the two list-carrying resource types. No other
    // production resource type exists today; a synthetic one must stay on the plain path even on
    // the list profile with capture enabled and the list-contract variables present, so the gate
    // cannot silently widen to every type — the resource type is the only condition keeping it
    // plain.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph = findGraph(repository, "dataset", ListQueries.LIST_PROFILE, listVariables());

    assertThat(graph).isNotInstanceOf(ListPageGraph.class);
    assertThat(graph.size()).isEqualTo(8L);
    assertThat(requests).hasValue(1);
  }

  @Test
  void subjectBoundCollectionStaysOnThePlainGraphPathWhenCaptureIsEnabled() throws IOException {
    // Preservation pin: a query collection on any profile other than list keeps the plain path even
    // when capture is enabled and the list-contract variables are present — the profile is the only
    // condition that keeps it plain.
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    SparqlEndpointRepository repository =
        emissionOrderRepository(endpoint, catalogReturningConstructQuery(), true);

    Graph graph = findGraph(repository, "collection", "describe", listVariables());

    assertThat(graph).isNotInstanceOf(ListPageGraph.class);
    assertThat(graph.size()).isEqualTo(8L);
    assertThat(requests).hasValue(1);
  }

  @Test
  void compatibilityConstructorsLeaveEmissionOrderDisabled() throws IOException {
    AtomicInteger requests = new AtomicInteger();
    URI endpoint = startEmissionOrderServer(requests, List.of(ORDERED_TURTLE_RESPONSE));
    QueryCatalog catalog = catalogReturningConstructQuery();
    List<SparqlEndpointRepository> repositories =
        List.of(
            new SparqlEndpointRepository(endpoint, null, catalog),
            new SparqlEndpointRepository(endpoint, null, catalog, Duration.ofSeconds(5)),
            new SparqlEndpointRepository(
                endpoint, null, catalog, Duration.ofSeconds(5), Map.of(), null, null),
            emissionOrderRepository(endpoint, catalog, false));

    for (SparqlEndpointRepository repository : repositories) {
      Graph graph = findGraph(repository, "collection", ListQueries.LIST_PROFILE, listVariables());
      assertThat(graph).isNotInstanceOf(ListPageGraph.class);
      assertThat(graph.size()).isEqualTo(8L);
    }
    assertThat(requests).hasValue(repositories.size());
  }

  @Test
  void configuredQueriesAreDrainedOnceEachInCatalogOrder() throws IOException {
    AtomicInteger requests = new AtomicInteger();
    URI endpoint =
        startEmissionOrderServer(
            requests, List.of(ORDERED_TURTLE_RESPONSE, SECOND_TURTLE_RESPONSE));
    QueryCatalog twoQueries = (resource, profile) -> List.of(CONSTRUCT_QUERY, CONSTRUCT_QUERY);
    SparqlEndpointRepository repository = emissionOrderRepository(endpoint, twoQueries, true);

    Graph graph = findGraph(repository, "collection", ListQueries.LIST_PROFILE, listVariables());

    assertThat(graph).isInstanceOf(ListPageGraph.class);
    assertThat(((ListPageGraph) graph).memberOrder())
        .containsExactly(EX + "c", EX + "a", EX + "b", EX + "d");
    assertThat(graph.size()).isEqualTo(9L);
    assertThat(requests).hasValue(2);
  }

  @Test
  void projectedSortKeyStreamsMembersInObservedProductionOrder() {
    // PIN, not a specification guarantee: Jena ARQ 6.2.0 is observed to stream this projected-sort
    // key shape in ORDER BY production order. Re-pin this observed behaviour on every Jena upgrade.
    Dataset dataset = DatasetFactory.createTxnMem();
    Model data = dataset.getDefaultModel();
    String ex = "https://data.example.org/ns#";
    addConcept(data, ex, "a", 2024, "2024-01-15");
    addConcept(data, ex, "b", 2024, "2023-06-15");
    addConcept(data, ex, "c", 2024, "2025-03-01");
    SparqlEndpointRepository repository =
        repository(URI.create("http://127.0.0.1:1/sparql"), Duration.ofSeconds(1));
    QuerySolutionMap bindings =
        repository.bindingsOf(
            listResource(
                Map.of(
                    "collection", "https://data.example.org/collection/emissions",
                    "page", "1",
                    "pageSize", "100",
                    "integer:year", "2024",
                    "sort", "DESC(?date)")));
    String projectedQuery =
        COLLECTION_PAGE_QUERY.replace("SELECT ?member\n", "SELECT ?member ?date\n");
    assertThat(projectedQuery).isNotEqualTo(COLLECTION_PAGE_QUERY);

    assertThat(streamedMembersOf(projectedQuery, bindings, dataset))
        .containsExactly(ex + "c", ex + "a", ex + "b");
  }

  private static List<String> streamedMembersOf(
      String query, QuerySolutionMap bindings, Dataset dataset) {
    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);
    Query parsed = QueryFactory.create(substituted, Syntax.syntaxARQ);
    try (QueryExecution execution = QueryExecution.create(parsed, dataset)) {
      Iterator<Triple> triples = execution.execConstructTriples();
      List<String> members = new ArrayList<>();
      while (triples.hasNext()) {
        Triple triple = triples.next();
        if (triple.getPredicate().isURI()
            && "http://www.w3.org/ns/hydra/core#member".equals(triple.getPredicate().getURI())
            && triple.getObject().isURI()) {
          members.add(triple.getObject().getURI());
        }
      }
      return members;
    }
  }

  private static void addConcept(Model data, String ns, String id, int year, String date) {
    Resource member = data.createResource(ns + id);
    data.add(member, RDF.type, data.createResource("http://www.w3.org/2004/02/skos/core#Concept"));
    data.add(member, data.createProperty(ns + "year"), data.createTypedLiteral(year));
    data.add(
        member,
        data.createProperty(ns + "date"),
        data.createTypedLiteral(
            date, TypeMapper.getInstance().getSafeTypeByName(XSD.date.getURI())));
  }

  /** Runs the substitution chain of the repository and executes the query in memory. */
  private static Model runInMemory(String query, QuerySolutionMap bindings, Dataset dataset) {
    String substituted = SparqlEndpointRepository.substituteBindings(query, bindings);
    Query parsed = QueryFactory.create(substituted, Syntax.syntaxARQ);
    try (QueryExecution execution = QueryExecution.create(parsed, dataset)) {
      return execution.execConstruct();
    }
  }

  private static List<String> membersOf(Model model) {
    return model
        .listStatements(
            null, model.createProperty("http://www.w3.org/ns/hydra/core#member"), (RDFNode) null)
        .mapWith(statement -> statement.getObject().asResource().getURI())
        .toList();
  }
}
