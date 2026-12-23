package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.SearchHit;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.ResultSet;
import org.apache.jena.query.Syntax;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTPBuilder;

/**
 * A {@link SearchPort} that runs keyword search on a generic SPARQL 1.1 endpoint through the
 * store's own full-text index (FR-SRCH-01, feature 035). The search query is the tenant's
 * configured template with the {@code {query}} placeholder replaced by the caller's keyword,
 * escaped as a SPARQL string literal so a keyword cannot alter the query's structure; the
 * placeholder must therefore sit inside a double-quoted string literal of the template. The shipped
 * default template uses the Virtuoso full-text predicate {@code bif:contains} on labels; another
 * store configures its own template. The template's first result variable is the matching subject,
 * {@code ?label} its optional label, like the front-page blocks (FR-HTML-09). The query runs with
 * the data source's time-out and is bounded at the caller's maximum number of hits; the port never
 * fetches from the web beyond the data source itself. Failures map onto the typed exceptions of the
 * shared contract, like {@link SparqlQueryPort}.
 */
public class SparqlSearchPort implements SearchPort {

  /** The placeholder of the caller's keyword in the configured query template. */
  public static final String QUERY_PLACEHOLDER = "{query}";

  private final URI sparqlQueryEndpoint;
  private final String queryTemplate;
  private final HttpClient httpClient;
  private final Map<String, String> credentialKeysByLevel;
  private final String defaultCredentialKey;
  private final SecretStore secretStore;

  /**
   * @param sparqlQueryEndpoint the URL of the data source's SPARQL endpoint
   * @param queryTemplate the search query template, with the {@code {query}} placeholder inside a
   *     double-quoted string literal; its first result variable is the subject, {@code ?label} the
   *     optional label
   * @param httpClient the HTTP client; a default one when {@code null}
   * @param credentialKeysByLevel per-access-level credential keys (FR-AC-03), level name uppercase
   * @param defaultCredentialKey the fallback key (the data source's {@code credential-key})
   * @param secretStore resolves a key to a {@code username:password} secret
   */
  public SparqlSearchPort(
      URI sparqlQueryEndpoint,
      String queryTemplate,
      HttpClient httpClient,
      Map<String, String> credentialKeysByLevel,
      String defaultCredentialKey,
      SecretStore secretStore) {
    this.sparqlQueryEndpoint = sparqlQueryEndpoint;
    this.queryTemplate = queryTemplate;
    this.httpClient = httpClient != null ? httpClient : HttpClient.newBuilder().build();
    this.credentialKeysByLevel = credentialKeysByLevel != null ? credentialKeysByLevel : Map.of();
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
  public List<SearchHit> search(
      UserContext userContext, String keyword, Duration timeout, int maxResults) {
    Query query = QueryFactory.create(fillTemplate(keyword), Syntax.syntaxSPARQL_11);
    if (!query.isSelectType()) {
      throw new SourceException(
          "The search query template is not a SELECT query.",
          new IllegalArgumentException("Only a SELECT template can search a SPARQL store."));
    }
    QueryExecutionHTTPBuilder builder =
        QueryExecutionHTTPBuilder.service(sparqlQueryEndpoint.toString())
            .httpClient(httpClient)
            .timeout(timeout.toMillis(), TimeUnit.MILLISECONDS)
            .query(query);
    String authorization = authorizationFor(userContext.accessLevel());
    if (authorization != null) {
      builder.httpHeader("Authorization", authorization);
    }
    try (QueryExecution execution = builder.build()) {
      ResultSet resultSet = execution.execSelect();
      List<String> vars = resultSet.getResultVars();
      if (vars.isEmpty()) {
        return List.of();
      }
      String subjectVar = vars.get(0);
      // Group the rows by subject, in result order; the first label of a subject wins.
      Map<String, SearchHit> hitsByUri = new LinkedHashMap<>();
      while (resultSet.hasNext() && hitsByUri.size() < maxResults) {
        Binding binding = resultSet.nextBinding();
        org.apache.jena.graph.Node subject = binding.get(Var.alloc(subjectVar));
        if (subject == null || !subject.isURI()) {
          continue;
        }
        String uri = subject.getURI();
        if (hitsByUri.containsKey(uri)) {
          continue;
        }
        String label = null;
        org.apache.jena.graph.Node labelNode = binding.get(Var.alloc("label"));
        if (labelNode != null && labelNode.isLiteral()) {
          label = labelNode.getLiteralLexicalForm();
        }
        hitsByUri.put(uri, new SearchHit(uri, label));
      }
      return new ArrayList<>(hitsByUri.values());
    } catch (SourceException | SourceTimeoutException e) {
      throw e;
    } catch (Exception e) {
      throw translate(e);
    }
  }

  /**
   * Fills the template's {@code {query}} placeholder with the keyword, escaped as a SPARQL string
   * literal (backslash and double quote escaped, line breaks replaced by a space), so the keyword
   * stays inside the string literal that holds the placeholder and cannot inject query syntax.
   */
  private String fillTemplate(String keyword) {
    return queryTemplate.replace(QUERY_PLACEHOLDER, escape(keyword));
  }

  /** Escapes a keyword for its place inside a double-quoted SPARQL string literal. */
  private static String escape(String keyword) {
    StringBuilder escaped = new StringBuilder();
    for (int i = 0; i < keyword.length(); i++) {
      char c = keyword.charAt(i);
      switch (c) {
        case '\\' -> escaped.append("\\\\");
        case '"' -> escaped.append("\\\"");
        case '\n', '\r' -> escaped.append(' ');
        default -> escaped.append(c);
      }
    }
    return escaped.toString();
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
