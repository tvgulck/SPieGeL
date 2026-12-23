package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.mapper.JenaModelMapper;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ListQueries;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.QueryCatalog;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.commons.rdf.api.Graph;
import org.apache.jena.query.ParameterizedSparqlString;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QuerySolutionMap;
import org.apache.jena.query.Syntax;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.ResourceFactory;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTP;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTPBuilder;

/**
 * ResourceRepository that reads resources from a generic SPARQL endpoint using the standard SPARQL
 * 1.1 Protocol
 *
 * <p>Failures of the endpoint are reported as the typed exceptions of the shared contract: {@link
 * SourceException} for HTTP errors, refused queries and unparseable results, {@link
 * SourceTimeoutException} when the endpoint does not answer within the configured time-out.
 *
 * <p>Todo: Configure this repository instance with the appropriate configuration class(es) during
 * bootstrap.
 */
public class SparqlEndpointRepository implements ResourceRepository {

  /** Time-out used by the compatibility constructor; matches the platform default (AC-5.5). */
  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

  private final URI sparqlQueryEndpoint;
  private final HttpClient httpClient;
  private final QueryCatalog sparqlQueryCatalog;
  private final Duration timeout;
  private final JenaModelMapper mapper = new JenaModelMapper();
  private final java.util.Map<String, String> credentialKeysByLevel;
  private final String defaultCredentialKey;
  private final be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore;

  public SparqlEndpointRepository(
      URI sparqlQueryEndpoint, HttpClient httpClient, QueryCatalog sparqlQueryCatalog) {
    this(sparqlQueryEndpoint, httpClient, sparqlQueryCatalog, DEFAULT_TIMEOUT);
  }

  public SparqlEndpointRepository(
      URI sparqlQueryEndpoint,
      HttpClient httpClient,
      QueryCatalog sparqlQueryCatalog,
      Duration timeout) {
    this(
        sparqlQueryEndpoint,
        httpClient,
        sparqlQueryCatalog,
        timeout,
        java.util.Map.of(),
        null,
        key -> java.util.Optional.empty());
  }

  /**
   * @param credentialKeysByLevel per-access-level credential keys (FR-AC-03), level name uppercase
   * @param defaultCredentialKey the fallback key (the data source's {@code credential-key})
   * @param secretStore resolves a key to a {@code username:password} secret
   */
  public SparqlEndpointRepository(
      URI sparqlQueryEndpoint,
      HttpClient httpClient,
      QueryCatalog sparqlQueryCatalog,
      Duration timeout,
      java.util.Map<String, String> credentialKeysByLevel,
      String defaultCredentialKey,
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore) {
    this.sparqlQueryEndpoint = sparqlQueryEndpoint;
    this.httpClient = httpClient != null ? httpClient : defaultHttpClient(timeout);
    this.sparqlQueryCatalog = sparqlQueryCatalog;
    this.timeout = timeout;
    this.credentialKeysByLevel =
        credentialKeysByLevel != null ? credentialKeysByLevel : java.util.Map.of();
    this.defaultCredentialKey = defaultCredentialKey;
    this.secretStore = secretStore;
  }

  /**
   * The {@code Authorization} header value for a caller at the given access level (FR-AC-03);
   * {@code null} when no key resolves to a secret.
   */
  String authorizationFor(String accessLevel) {
    String key =
        credentialKeysByLevel.getOrDefault(
            accessLevel == null ? "PUBLIC" : accessLevel.trim().toUpperCase(java.util.Locale.ROOT),
            defaultCredentialKey);
    if (key == null || secretStore == null) {
      return null;
    }
    return secretStore
        .secret(key)
        .map(
            secret ->
                "Basic "
                    + java.util.Base64.getEncoder()
                        .encodeToString(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
        .orElse(null);
  }

  /** Builds the HTTP client used when none is supplied, with the configured connect time-out. */
  private static HttpClient defaultHttpClient(Duration timeout) {
    return HttpClient.newBuilder().connectTimeout(timeout).build();
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // todo decide about the used template mechanism and where and how they are resolved to actual
    // queries. This is a temporary solution:
    List<String> queries = sparqlQueryCatalog.lookupQueries(spResource, profile);
    QuerySolutionMap bindings = bindingsOf(spResource);

    Model model = executeConstructQueries(queries, bindings, userContext.accessLevel());
    Graph graph = mapper.toRdfGraph(model);
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /**
   * Builds the binding map for the query templates of a resource: the resource IRI as {@code
   * ?resource}, and every variable of the resource as an RDF term. The variables {@code property},
   * {@code inverse} and {@code collection} of a list request hold full IRIs — the web side resolves
   * the tenant's prefixed names against its configuration before it builds the resource — the
   * variables {@code page} and {@code pageSize} hold integers (ADR 0015, decision 3), and the
   * {@code search} variable of feature 041 holds the {@code _search} keyword as a plain string
   * literal.
   *
   * <p>The paging window of the list templates (ADR 0015, decision 7) is derived from {@code page}
   * and {@code pageSize} and bound as {@code ?listLimit} ({@code pageSize + 1}, the rows the page
   * query fetches), {@code ?listOffset} ({@code (page - 1) * pageSize}), {@code ?pageSizeLimit}
   * ({@code pageSize}, the members the page query emits — the extra row is dropped and serves only
   * as the has-more marker), {@code ?hasMoreLimit} (1), {@code ?hasMoreOffset} ({@code page *
   * pageSize}) and the count ceiling of the inverse overview as {@code ?countCeiling}. The SPARQL
   * grammar does not allow a variable in a {@code LIMIT} or {@code OFFSET} clause, so the templates
   * use these derived variables there and the bindings are substituted into the template text
   * before the query is parsed.
   */
  QuerySolutionMap bindingsOf(SpResource spResource) {
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("resource", ResourceFactory.createResource(toUri(spResource)));
    Map<String, String> variables =
        spResource.variables() != null ? spResource.variables() : Map.of();
    variables.forEach((name, value) -> bindings.add(name, variableTerm(name, value)));
    if (bindings.get(ListQueries.COLLECTION_VARIABLE) == null) {
      // A list request that carries no collection variable: the document URI stands in, and the
      // web side re-roots the page's triples at the list URI (doc URI plus query string).
      bindings.add(
          ListQueries.COLLECTION_VARIABLE, ResourceFactory.createResource(toUri(spResource)));
    }
    int page = intVariable(variables, ListQueries.PAGE_VARIABLE, ListQueries.DEFAULT_PAGE);
    int pageSize =
        intVariable(variables, ListQueries.PAGE_SIZE_VARIABLE, ListQueries.DEFAULT_PAGE_SIZE);
    bindings.add("listLimit", ResourceFactory.createTypedLiteral(pageSize + 1L));
    bindings.add("listOffset", ResourceFactory.createTypedLiteral((long) (page - 1) * pageSize));
    bindings.add("pageSizeLimit", ResourceFactory.createTypedLiteral((long) pageSize));
    bindings.add("hasMoreLimit", ResourceFactory.createTypedLiteral(1L));
    bindings.add("hasMoreOffset", ResourceFactory.createTypedLiteral((long) page * pageSize));
    bindings.add(
        "countCeiling", ResourceFactory.createTypedLiteral((long) ListQueries.COUNT_CEILING));
    return bindings;
  }

  /**
   * Turns a variable of the resource into an RDF term: an integer typed literal for {@code page}
   * and {@code pageSize}, a plain string literal for the {@code search} keyword of feature 041
   * (FR-HTML-05) — so the parameterized substitution below escapes it as a SPARQL string literal
   * and a keyword cannot inject query syntax — and an IRI resource for every other variable (a
   * plain literal when the value is not a number, so that a malformed request fails as a refused
   * query instead of silently binding the wrong term).
   */
  private static RDFNode variableTerm(String name, String value) {
    if (ListQueries.PAGE_VARIABLE.equals(name) || ListQueries.PAGE_SIZE_VARIABLE.equals(name)) {
      try {
        return ResourceFactory.createTypedLiteral(Long.parseLong(value.trim()));
      } catch (NumberFormatException e) {
        return ResourceFactory.createPlainLiteral(value);
      }
    }
    if (ListQueries.SEARCH_VARIABLE.equals(name)) {
      return ResourceFactory.createPlainLiteral(value);
    }
    return ResourceFactory.createResource(value);
  }

  /**
   * Reads an integer variable of the resource, or the given default when it is absent or malformed.
   */
  private static int intVariable(Map<String, String> variables, String name, int defaultValue) {
    String value = variables.get(name);
    if (value == null) {
      return defaultValue;
    }
    try {
      return Integer.parseInt(value.trim());
    } catch (NumberFormatException e) {
      return defaultValue;
    }
  }

  private Model executeConstructQueries(
      List<String> queries, QuerySolutionMap bindings, String accessLevel) {
    Model result = ModelFactory.createDefaultModel();
    queries.forEach(query -> result.add(executeConstructQuery(query, bindings, accessLevel)));
    return result;
  }

  private Model executeConstructQuery(String query, QuerySolutionMap bindings) {
    return executeConstructQuery(query, bindings, "public");
  }

  private Model executeConstructQuery(String query, QuerySolutionMap bindings, String accessLevel) {
    // The bindings are substituted into the template text before it is parsed, so that a bound
    // variable may also stand where the SPARQL grammar does not allow a variable, such as the
    // LIMIT and OFFSET of the list templates (ADR 0015, decision 7). The numeric window variables
    // are substituted as bare integers, because the grammar requires an INTEGER token there, not
    // a literal.
    String substituted = substituteWindowVariables(query, bindings);
    substituted = new ParameterizedSparqlString(substituted, bindings).toString();
    Query parsedQuery = QueryFactory.create(substituted, Syntax.syntaxARQ);
    return executeConstructQuery(parsedQuery, new QuerySolutionMap(), accessLevel);
  }

  public Model executeConstructQuery(Query query, QuerySolutionMap bindings) {
    return executeConstructQuery(query, bindings, "public");
  }

  public Model executeConstructQuery(Query query, QuerySolutionMap bindings, String accessLevel) {

    query = buildQuery(query, bindings);
    String sparqlEndpointUrl = sparqlQueryEndpoint.toString();

    QueryExecutionHTTPBuilder service = QueryExecutionHTTP.service(sparqlEndpointUrl);
    service.httpClient(httpClient);
    // Applies the configured time-out to every request sent to the endpoint.
    service.timeout(timeout.toMillis(), TimeUnit.MILLISECONDS);
    // FR-AC-03: the caller's access level picks the data source's read-only credentials.
    String authorization = authorizationFor(accessLevel);
    if (authorization != null) {
      service.httpHeader("Authorization", authorization);
    }

    try (QueryExecution queryExecution = service.query(query).build()) {
      //   TODO   if (modelContentType != null)
      // queryExecution.setModelContentType(modelContentType);
      return queryExecution.execConstruct();
    } catch (SourceException | SourceTimeoutException e) {
      throw e;
    } catch (Exception e) {
      throw translate(e);
    }
  }

  /**
   * Maps a failure of the SPARQL endpoint onto the typed exceptions of the shared contract. The
   * data source's own message is kept only as the cause; the propagated message stays generic so
   * the store's raw message never reaches the logs at the web layer (FR-4, AC-4.2).
   */
  private static RuntimeException translate(Exception e) {
    if (hasTimeoutCause(e)) {
      return new SourceTimeoutException(
          "The SPARQL endpoint did not answer within the configured time-out.", e);
    }
    return new SourceException("The SPARQL endpoint could not be queried.", e);
  }

  private static boolean hasTimeoutCause(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof TimeoutException || cause instanceof HttpTimeoutException) {
        return true;
      }
      if (cause.getCause() == cause) {
        break;
      }
    }
    return false;
  }

  private static final java.util.Set<String> WINDOW_VARIABLES =
      java.util.Set.of(
          "listLimit",
          "listOffset",
          "pageSizeLimit",
          "hasMoreLimit",
          "hasMoreOffset",
          "countCeiling");

  /** Replaces the numeric window variables in the template text by bare integers. */
  public static String substituteWindowVariables(String query, QuerySolutionMap bindings) {
    String result = query;
    for (String name : WINDOW_VARIABLES) {
      org.apache.jena.rdf.model.RDFNode value = bindings.get(name);
      if (value != null && value.isLiteral()) {
        result = result.replace("?" + name, value.asLiteral().getLexicalForm());
      }
    }
    return result;
  }

  private Query buildQuery(Query query, QuerySolutionMap bindings) {
    ParameterizedSparqlString string = new ParameterizedSparqlString(query.toString(), bindings);
    query = string.asQuery();
    return query;
  }

  // todo
  private String toUri(SpResource spResource) {
    return spResource.namespace() + spResource.pad() + "/" + spResource.localid();
  }

  //    protected HttpClient initJavaHttpClient(String user, String password) {
  //        java.net.http.HttpClient.Builder builder = java.net.http.HttpClient.newBuilder();
  ////        Authenticator authenticator = AuthLib.authenticator(user, password); JENA does also
  // have supporting libs! see
  // https://github.com/apache/jena/blob/main/jena-examples/src/main/java/arq/examples/auth/ExAuth02_QueryExecutionPW.java
  //        Authenticator authenticator = new Authenticator() {
  //            @Override
  //            protected PasswordAuthentication getPasswordAuthentication() {
  //                PasswordAuthentication passwordAuthentication = new PasswordAuthentication(user,
  // password.toCharArray());
  //                return passwordAuthentication;
  //            }
  //        };
  //        builder.authenticator(authenticator);
  //        return builder.build();
  //    }

}
