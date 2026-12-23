package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.mapper.JenaModelMapper;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResultStream;
import be.vlaanderen.omgeving.spiegel.application.port.out.StreamingQueryPort;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.TimeUnit;
import org.apache.commons.rdf.api.BlankNodeOrIRI;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.ResultSet;
import org.apache.jena.query.Syntax;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTPBuilder;

/**
 * A {@link QueryPort} that runs caller's queries on a generic SPARQL 1.1 endpoint (FR-SPARQL-01).
 * The query text has passed the policy check in the web adapter; this port parses it again
 * strictly, runs it with the data source's time-out, and truncates SELECT rows and
 * CONSTRUCT/DESCRIBE graphs at the maximum number of results (ADR 0011, decision 9) — it never
 * rewrites the query (decision 8). Failures map onto the typed exceptions of the shared contract,
 * like {@link SparqlEndpointRepository}.
 *
 * <p>Next to the materialising {@link #execute} this port implements {@link StreamingQueryPort}
 * (feature 081, NFR-PERF-03): {@link #executeStreaming} reads the rows of a SELECT and the triples
 * of a CONSTRUCT/DESCRIBE from the endpoint as they arrive, so a caller can pass them on
 * incrementally while the same time-out and result ceiling keep holding.
 */
public class SparqlQueryPort implements StreamingQueryPort {

  private final URI sparqlQueryEndpoint;
  private final HttpClient httpClient;
  private final JenaModelMapper mapper = new JenaModelMapper();
  private final SimpleRDF rdf = new SimpleRDF();
  private final java.util.Map<String, String> credentialKeysByLevel;
  private final String defaultCredentialKey;
  private final be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore;

  public SparqlQueryPort(URI sparqlQueryEndpoint, HttpClient httpClient) {
    this(
        sparqlQueryEndpoint,
        httpClient,
        java.util.Map.of(),
        null,
        key -> java.util.Optional.empty());
  }

  /**
   * @param credentialKeysByLevel per-access-level credential keys (FR-AC-03), level name uppercase
   * @param defaultCredentialKey the fallback key (the data source's {@code credential-key})
   * @param secretStore resolves a key to a {@code username:password} secret
   */
  public SparqlQueryPort(
      URI sparqlQueryEndpoint,
      HttpClient httpClient,
      java.util.Map<String, String> credentialKeysByLevel,
      String defaultCredentialKey,
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore) {
    this.sparqlQueryEndpoint = sparqlQueryEndpoint;
    this.httpClient = httpClient != null ? httpClient : HttpClient.newBuilder().build();
    this.credentialKeysByLevel =
        credentialKeysByLevel != null ? credentialKeysByLevel : java.util.Map.of();
    this.defaultCredentialKey = defaultCredentialKey;
    this.secretStore = secretStore;
  }

  /**
   * The {@code Authorization} header value for a caller at the given access level (FR-AC-03): the
   * level's own credential key when configured, else the data source's default key; {@code null}
   * when no key resolves to a secret.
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

  @Override
  public QueryResult execute(
      UserContext userContext, String queryText, Duration timeout, int maxResults) {
    Query query = QueryFactory.create(queryText, Syntax.syntaxSPARQL_11);
    try (QueryExecution execution = newExecution(query, timeout, userContext)) {
      if (query.isAskType()) {
        return QueryResult.ask(execution.execAsk());
      }
      if (query.isSelectType()) {
        ResultSet resultSet = execution.execSelect();
        List<Map<String, RDFTerm>> rows = new ArrayList<>();
        List<String> vars = resultSet.getResultVars();
        while (resultSet.hasNext() && rows.size() < maxResults) {
          rows.add(rowOf(resultSet.nextBinding(), vars));
        }
        return QueryResult.select(rows);
      }
      // CONSTRUCT and DESCRIBE both return a model.
      Model model = query.isConstructType() ? execution.execConstruct() : execution.execDescribe();
      org.apache.commons.rdf.api.Graph graph = mapper.toRdfGraph(model);
      if (graph.size() > maxResults) {
        // Truncate at the ceiling: keep the first maxResults triples of the iteration order.
        org.apache.commons.rdf.api.Graph truncated = rdf.createGraph();
        graph.stream().limit(maxResults).forEach(truncated::add);
        graph = truncated;
      }
      return QueryResult.graph(
          query.isConstructType() ? QueryResult.Form.CONSTRUCT : QueryResult.Form.DESCRIBE, graph);
    } catch (SourceException | SourceTimeoutException e) {
      throw e;
    } catch (Exception e) {
      throw translate(e);
    }
  }

  /**
   * Opens the query execution on the endpoint: the same strict parse, time-out and credentials for
   * the materialising and the streaming path.
   */
  private QueryExecution newExecution(Query query, Duration timeout, UserContext userContext) {
    QueryExecutionHTTPBuilder builder =
        QueryExecutionHTTPBuilder.service(sparqlQueryEndpoint.toString())
            .httpClient(httpClient)
            .timeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
            .query(query);
    String authorization = authorizationFor(userContext.accessLevel());
    if (authorization != null) {
      builder.httpHeader("Authorization", authorization);
    }
    return builder.build();
  }

  /** Maps one result binding to a row of commons-rdf terms; unbound variables are absent. */
  private Map<String, RDFTerm> rowOf(Binding binding, List<String> vars) {
    Map<String, RDFTerm> row = new LinkedHashMap<>();
    for (String var : vars) {
      org.apache.jena.graph.Node node = binding.get(Var.alloc(var));
      if (node != null) {
        row.put(var, termOf(node));
      }
    }
    return row;
  }

  @Override
  public QueryResultStream executeStreaming(
      UserContext userContext, String queryText, Duration timeout, int maxResults) {
    Query query = QueryFactory.create(queryText, Syntax.syntaxSPARQL_11);
    QueryExecution execution = newExecution(query, timeout, userContext);
    try {
      if (query.isAskType()) {
        // ASK is a single boolean: answer it eagerly, there is nothing to stream.
        boolean answer = execution.execAsk();
        execution.close();
        return new AskStream(answer);
      }
      if (query.isSelectType()) {
        // The result set reads the rows from the endpoint as they are pulled.
        return new SelectStream(execution, execution.execSelect(), maxResults);
      }
      // CONSTRUCT and DESCRIBE both stream their triples from the endpoint.
      Iterator<org.apache.jena.graph.Triple> triples =
          query.isConstructType()
              ? execution.execConstructTriples()
              : execution.execDescribeTriples();
      return new TripleStream(
          execution,
          triples,
          query.isConstructType() ? QueryResult.Form.CONSTRUCT : QueryResult.Form.DESCRIBE,
          maxResults);
    } catch (SourceException | SourceTimeoutException e) {
      execution.close();
      throw e;
    } catch (Exception e) {
      execution.close();
      throw translate(e);
    }
  }

  /** Maps a Jena triple to a commons-rdf triple. */
  private Triple tripleOf(org.apache.jena.graph.Triple triple) {
    return rdf.createTriple(
        (BlankNodeOrIRI) termOf(triple.getSubject()),
        (IRI) termOf(triple.getPredicate()),
        termOf(triple.getObject()));
  }

  /** The stream of an ASK, answered eagerly: a single boolean and no results to pull. */
  private static final class AskStream implements QueryResultStream {
    private final boolean answer;

    private AskStream(boolean answer) {
      this.answer = answer;
    }

    @Override
    public QueryResult.Form form() {
      return QueryResult.Form.ASK;
    }

    @Override
    public List<String> variables() {
      return List.of();
    }

    @Override
    public boolean askResult() {
      return answer;
    }

    @Override
    public boolean hasNext() {
      return false;
    }

    @Override
    public Map<String, RDFTerm> nextRow() {
      throw new IllegalStateException("An ASK stream has no rows");
    }

    @Override
    public Triple nextTriple() {
      throw new IllegalStateException("An ASK stream has no triples");
    }

    @Override
    public boolean truncated() {
      return false;
    }

    @Override
    public void close() {}
  }

  /**
   * The stream of a SELECT: each row is mapped from the result set as it is pulled, and reading
   * stops at the maximum number of results.
   */
  private final class SelectStream implements QueryResultStream {
    private final QueryExecution execution;
    private final ResultSet resultSet;
    private final List<String> vars;
    private final int maxResults;
    private int read;
    private boolean truncated;
    private boolean closed;

    private SelectStream(QueryExecution execution, ResultSet resultSet, int maxResults) {
      this.execution = execution;
      this.resultSet = resultSet;
      this.vars = List.copyOf(resultSet.getResultVars());
      this.maxResults = maxResults;
    }

    @Override
    public QueryResult.Form form() {
      return QueryResult.Form.SELECT;
    }

    @Override
    public List<String> variables() {
      return vars;
    }

    @Override
    public boolean askResult() {
      return false;
    }

    @Override
    public boolean hasNext() {
      try {
        if (read >= maxResults) {
          // At the ceiling: look ahead once whether the store had more, then stop reading.
          truncated = resultSet.hasNext();
          return false;
        }
        return resultSet.hasNext();
      } catch (SourceException | SourceTimeoutException e) {
        throw e;
      } catch (Exception e) {
        throw translate(e);
      }
    }

    @Override
    public Map<String, RDFTerm> nextRow() {
      if (!hasNext()) {
        throw new NoSuchElementException("The SELECT stream has no next row");
      }
      read++;
      try {
        return rowOf(resultSet.nextBinding(), vars);
      } catch (SourceException | SourceTimeoutException e) {
        throw e;
      } catch (Exception e) {
        throw translate(e);
      }
    }

    @Override
    public Triple nextTriple() {
      throw new IllegalStateException("A SELECT stream has no triples");
    }

    @Override
    public boolean truncated() {
      return truncated;
    }

    @Override
    public void close() {
      if (!closed) {
        closed = true;
        execution.close();
      }
    }
  }

  /**
   * The stream of a CONSTRUCT or DESCRIBE: each triple is mapped from the endpoint's triple
   * iterator as it is pulled, and reading stops at the maximum number of results.
   */
  private final class TripleStream implements QueryResultStream {
    private final QueryExecution execution;
    private final Iterator<org.apache.jena.graph.Triple> triples;
    private final QueryResult.Form form;
    private final int maxResults;
    private int read;
    private boolean truncated;
    private boolean closed;

    private TripleStream(
        QueryExecution execution,
        Iterator<org.apache.jena.graph.Triple> triples,
        QueryResult.Form form,
        int maxResults) {
      this.execution = execution;
      this.triples = triples;
      this.form = form;
      this.maxResults = maxResults;
    }

    @Override
    public QueryResult.Form form() {
      return form;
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
      try {
        if (read >= maxResults) {
          // At the ceiling: look ahead once whether the store had more, then stop reading.
          truncated = triples.hasNext();
          return false;
        }
        return triples.hasNext();
      } catch (SourceException | SourceTimeoutException e) {
        throw e;
      } catch (Exception e) {
        throw translate(e);
      }
    }

    @Override
    public Map<String, RDFTerm> nextRow() {
      throw new IllegalStateException("A graph stream has no rows");
    }

    @Override
    public Triple nextTriple() {
      if (!hasNext()) {
        throw new NoSuchElementException("The graph stream has no next triple");
      }
      read++;
      try {
        return tripleOf(triples.next());
      } catch (SourceException | SourceTimeoutException e) {
        throw e;
      } catch (Exception e) {
        throw translate(e);
      }
    }

    @Override
    public boolean truncated() {
      return truncated;
    }

    @Override
    public void close() {
      if (!closed) {
        closed = true;
        execution.close();
      }
    }
  }

  /** Maps a Jena graph node to a commons-rdf term. */
  private RDFTerm termOf(org.apache.jena.graph.Node node) {
    if (node.isURI()) {
      return rdf.createIRI(node.getURI());
    }
    if (node.isBlank()) {
      return rdf.createBlankNode(node.getBlankNodeLabel());
    }
    if (node.isLiteral()) {
      String language = node.getLiteralLanguage();
      if (language != null && !language.isEmpty()) {
        return rdf.createLiteral(node.getLiteralLexicalForm(), language);
      }
      String datatype = node.getLiteralDatatypeURI();
      if (datatype != null && !datatype.equals(org.apache.jena.vocabulary.XSD.xstring.getURI())) {
        return rdf.createLiteral(node.getLiteralLexicalForm(), rdf.createIRI(datatype));
      }
      return rdf.createLiteral(node.getLiteralLexicalForm());
    }
    throw new SourceException(
        "The SPARQL endpoint could not be queried.",
        new IllegalArgumentException(
            "The result holds a term that is no IRI, blank node or literal."));
  }

  private static RuntimeException translate(Exception e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof java.util.concurrent.TimeoutException
          || cause instanceof java.net.http.HttpTimeoutException) {
        return new SourceTimeoutException(
            "The SPARQL endpoint did not answer within the configured time-out.", e);
      }
      if (cause.getCause() == cause) {
        break;
      }
    }
    return new SourceException("The SPARQL endpoint could not be queried.", e);
  }
}
