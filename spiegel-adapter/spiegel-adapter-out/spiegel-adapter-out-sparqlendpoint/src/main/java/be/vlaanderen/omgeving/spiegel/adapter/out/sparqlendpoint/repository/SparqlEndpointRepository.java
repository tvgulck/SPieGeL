package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.mapper.JenaModelMapper;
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

  public SparqlEndpointRepository(
      URI sparqlQueryEndpoint, HttpClient httpClient, QueryCatalog sparqlQueryCatalog) {
    this(sparqlQueryEndpoint, httpClient, sparqlQueryCatalog, DEFAULT_TIMEOUT);
  }

  public SparqlEndpointRepository(
      URI sparqlQueryEndpoint,
      HttpClient httpClient,
      QueryCatalog sparqlQueryCatalog,
      Duration timeout) {
    this.sparqlQueryEndpoint = sparqlQueryEndpoint;
    this.httpClient = httpClient != null ? httpClient : defaultHttpClient(timeout);
    this.sparqlQueryCatalog = sparqlQueryCatalog;
    this.timeout = timeout;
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
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add("resource", ResourceFactory.createResource(toUri(spResource)));

    Model model = executeConstructQueries(queries, bindings);
    Graph graph = mapper.toRdfGraph(model);
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  private Model executeConstructQueries(List<String> queries, QuerySolutionMap bindings) {
    Model result = ModelFactory.createDefaultModel();
    queries.forEach(query -> result.add(executeConstructQuery(query, bindings)));
    return result;
  }

  private Model executeConstructQuery(String query, QuerySolutionMap bindings) {
    Query parsedQuery = QueryFactory.create(query, Syntax.syntaxARQ);
    return executeConstructQuery(parsedQuery, bindings);
  }

  public Model executeConstructQuery(Query query, QuerySolutionMap bindings) {

    query = buildQuery(query, bindings);
    String sparqlEndpointUrl = sparqlQueryEndpoint.toString();

    QueryExecutionHTTPBuilder service = QueryExecutionHTTP.service(sparqlEndpointUrl);
    service.httpClient(httpClient);
    // Applies the configured time-out to every request sent to the endpoint.
    service.timeout(timeout.toMillis(), TimeUnit.MILLISECONDS);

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
