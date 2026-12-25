package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.mapper.JenaModelMapper;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ListQueries;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.QueryCatalog;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.model.ListPageGraph;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.InvalidQueryBindingException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.commons.rdf.api.Graph;
import org.apache.jena.datatypes.TypeMapper;
import org.apache.jena.graph.Triple;
import org.apache.jena.query.ParameterizedSparqlString;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.query.QuerySolutionMap;
import org.apache.jena.query.Syntax;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.ResourceFactory;
import org.apache.jena.sparql.ARQException;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTP;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTPBuilder;
import org.apache.jena.vocabulary.XSD;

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

  private static final String HYDRA_MEMBER = "http://www.w3.org/ns/hydra/core#member";

  private final URI sparqlQueryEndpoint;
  private final HttpClient httpClient;
  private final QueryCatalog sparqlQueryCatalog;
  private final Duration timeout;
  private final JenaModelMapper mapper = new JenaModelMapper();
  private final java.util.Map<String, String> credentialKeysByLevel;
  private final String defaultCredentialKey;
  private final be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore;
  private final boolean emissionOrderEnabled;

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
   * Compatibility constructor with emission-order capture disabled.
   *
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
    this(
        sparqlQueryEndpoint,
        httpClient,
        sparqlQueryCatalog,
        timeout,
        credentialKeysByLevel,
        defaultCredentialKey,
        secretStore,
        false);
  }

  /**
   * @param credentialKeysByLevel per-access-level credential keys (FR-AC-03), level name uppercase
   * @param defaultCredentialKey the fallback key (the data source's {@code credential-key})
   * @param secretStore resolves a key to a {@code username:password} secret
   * @param emissionOrderEnabled whether this verified data source may capture explicit list-page
   *     member order; every compatibility constructor defaults this to {@code false}
   */
  public SparqlEndpointRepository(
      URI sparqlQueryEndpoint,
      HttpClient httpClient,
      QueryCatalog sparqlQueryCatalog,
      Duration timeout,
      java.util.Map<String, String> credentialKeysByLevel,
      String defaultCredentialKey,
      be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore secretStore,
      boolean emissionOrderEnabled) {
    this.sparqlQueryEndpoint = sparqlQueryEndpoint;
    this.httpClient = httpClient != null ? httpClient : defaultHttpClient(timeout);
    this.sparqlQueryCatalog = sparqlQueryCatalog;
    this.timeout = timeout;
    this.credentialKeysByLevel =
        credentialKeysByLevel != null ? credentialKeysByLevel : java.util.Map.of();
    this.defaultCredentialKey = defaultCredentialKey;
    this.secretStore = secretStore;
    this.emissionOrderEnabled = emissionOrderEnabled;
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

    // Feature 099 (ADR 0127), extended by emission B1 (design analysis "Emission order beyond
    // query collections", §2.1): capture is gated on the opt-in flag, the list profile, the two
    // list-carrying resource types — query collections and document lists, whose shipped list page
    // queries emit one hydra:member triple per member — and the actual list-contract variables:
    // collection, page and pageSize must all be present, as the web handlers set them for a genuine
    // list request and the start-up validator reserves them against path-variable collisions. A
    // non-list description negotiated or forced onto the list profile carries none of them and
    // keeps the plain path, as does every other profile and resource type.
    boolean capture =
        emissionOrderEnabled
            && ListQueries.LIST_PROFILE.equals(profile.name())
            && ("collection".equals(spResource.resourceType())
                || "document".equals(spResource.resourceType()))
            && carriesListContract(spResource);
    Graph graph;
    if (capture) {
      ConstructionCapture captured =
          executeConstructQueriesCapturing(queries, bindings, userContext.accessLevel());
      graph = new ListPageGraph(mapper.toRdfGraph(captured.model()), captured.memberOrder());
    } else {
      // Every ungated source and every out-of-scope profile/resource type keeps the existing path.
      Model model = executeConstructQueries(queries, bindings, userContext.accessLevel());
      graph = mapper.toRdfGraph(model);
    }
    return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
  }

  /**
   * Whether the resource carries the actual list-contract variables — {@code collection}, {@code
   * page} and {@code pageSize} (ADR 0015, decision 3) — all three of them. The web handlers set
   * them for every genuine list request, including the shared bare {@code _inverse} overview, and
   * the start-up validator reserves the names against path-variable collisions, so their presence
   * separates a real list request from a non-list description negotiated or forced onto the list
   * profile.
   */
  private static boolean carriesListContract(SpResource spResource) {
    Map<String, String> variables =
        spResource.variables() != null ? spResource.variables() : Map.of();
    return variables.containsKey(ListQueries.COLLECTION_VARIABLE)
        && variables.containsKey(ListQueries.PAGE_VARIABLE)
        && variables.containsKey(ListQueries.PAGE_SIZE_VARIABLE);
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
   * <p>Feature 087 (ADR 0115) adds two kinds of variable keys for a query collection's configured
   * filter-sort group. A key that starts with a reserved datatype prefix — {@code string:}, {@code
   * integer:}, {@code date:} or {@code iri:} — binds the bare name after the prefix with the
   * matching term: a plain literal, an {@code xsd:integer} or {@code xsd:date} typed literal, or an
   * IRI resource. The prefix is written by the web adapter from the validated configuration, never
   * from raw client input, and the validator's conservative variable-name pattern keeps configured
   * names free of {@code :}, so the encoding cannot collide with an existing key. The reserved
   * {@code sort} key holds the sort clause text ({@code ?date}, {@code DESC(?date)}), which {@link
   * #executeConstructQuery} substitutes textually into the query's {@code ORDER BY ?sort}
   * placeholder; it is never bound as a term.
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
    variables.forEach(
        (key, value) -> {
          if (SORT_VARIABLE.equals(key)) {
            // Feature 087: the sort clause travels as a plain literal holding the clause text and
            // is substituted textually into the query text, never bound as a term.
            bindings.add(key, ResourceFactory.createPlainLiteral(value));
            return;
          }
          String name = key;
          String datatype = null;
          int colon = key.indexOf(':');
          if (colon > 0 && DATATYPE_PREFIXES.contains(key.substring(0, colon))) {
            datatype = key.substring(0, colon);
            name = key.substring(colon + 1);
          }
          bindings.add(name, variableTerm(name, value, datatype));
        });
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

  /** The reserved variable holding the sort clause text of a query collection (feature 087). */
  static final String SORT_VARIABLE = "sort";

  /**
   * The reserved datatype prefixes of a filter variable key (feature 087, ADR 0115); the bare
   * variable name follows the prefix after a {@code :}.
   */
  private static final java.util.Set<String> DATATYPE_PREFIXES =
      java.util.Set.of("string", "integer", "date", "iri");

  /**
   * Turns a variable of the resource into an RDF term: an integer typed literal for {@code page}
   * and {@code pageSize}, a plain string literal for the {@code search} keyword of feature 041
   * (FR-HTML-05) — so the parameterized substitution below escapes it as a SPARQL string literal
   * and a keyword cannot inject query syntax — and an IRI resource for every other variable (a
   * plain literal when the value is not a number, so that a malformed request fails as a refused
   * query instead of silently binding the wrong term).
   *
   * <p>Feature 087: when the variable key carried a reserved datatype prefix, the value binds as
   * the matching term instead — a plain literal ({@code string}), an {@code xsd:integer} or {@code
   * xsd:date} typed literal, or an IRI resource ({@code iri}). The value was lexically validated
   * against the datatype at request time; the typed literals are still built defensively, so a
   * malformed value fails as a plain literal rather than corrupting the query.
   */
  private static RDFNode variableTerm(String name, String value, String datatype) {
    if (datatype != null) {
      switch (datatype) {
        case "string":
          return ResourceFactory.createPlainLiteral(value);
        case "integer":
          try {
            return ResourceFactory.createTypedLiteral(
                value, TypeMapper.getInstance().getSafeTypeByName(XSD.integer.getURI()));
          } catch (RuntimeException e) {
            return ResourceFactory.createPlainLiteral(value);
          }
        case "date":
          try {
            return ResourceFactory.createTypedLiteral(
                value, TypeMapper.getInstance().getSafeTypeByName(XSD.date.getURI()));
          } catch (RuntimeException e) {
            return ResourceFactory.createPlainLiteral(value);
          }
        case "iri":
          return ResourceFactory.createResource(value);
        default:
          break;
      }
    }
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

  /**
   * Drains every configured query once, sequentially in catalogue order. A normal production query
   * collection contributes one query; multiple queries arise only from a configured profile list.
   */
  private ConstructionCapture executeConstructQueriesCapturing(
      List<String> queries, QuerySolutionMap bindings, String accessLevel) {
    ConstructionCapture capture = new ConstructionCapture();
    for (String query : queries) {
      executeConstructQueryCapturing(query, bindings, accessLevel, capture);
    }
    return capture;
  }

  private void executeConstructQueryCapturing(
      String query, QuerySolutionMap bindings, String accessLevel, ConstructionCapture capture) {
    String substituted;
    try {
      substituted = substituteBindings(query, bindings);
    } catch (ARQException e) {
      throw new InvalidQueryBindingException(
          "A value of the request could not be bound into the query.", e);
    }
    Query parsedQuery = parseAttributed(query, bindings, substituted);
    executeConstructTriplesQuery(parsedQuery, new QuerySolutionMap(), accessLevel, capture);
  }

  /** Executes one HTTP query and drains its triple iterator once into the capture. */
  private void executeConstructTriplesQuery(
      Query query, QuerySolutionMap bindings, String accessLevel, ConstructionCapture capture) {
    query = buildQuery(query, bindings);
    String sparqlEndpointUrl = sparqlQueryEndpoint.toString();

    QueryExecutionHTTPBuilder service = QueryExecutionHTTP.service(sparqlEndpointUrl);
    service.httpClient(httpClient);
    service.timeout(timeout.toMillis(), TimeUnit.MILLISECONDS);
    String authorization = authorizationFor(accessLevel);
    if (authorization != null) {
      service.httpHeader("Authorization", authorization);
    }

    try (QueryExecution queryExecution = service.query(query).build()) {
      Iterator<Triple> triples = queryExecution.execConstructTriples();
      while (triples.hasNext()) {
        capture.add(triples.next());
      }
    } catch (SourceException | SourceTimeoutException e) {
      throw e;
    } catch (Exception e) {
      throw translate(e);
    }
  }

  /**
   * The single-drain capture: triples enter a fresh default Jena model in arrival order, just as
   * {@code execConstruct()} drains them, while named {@code hydra:member} objects are recorded
   * separately, deduplicated keeping first occurrence. The remote response order remains
   * data-source-dependent and must be verified before this capability is enabled.
   */
  private static final class ConstructionCapture {
    private final Model model = ModelFactory.createDefaultModel();
    private final List<String> memberOrder = new ArrayList<>();
    private final Set<String> seenMembers = new HashSet<>();

    private void add(Triple triple) {
      model.getGraph().add(triple);
      if (triple.getPredicate().isURI()
          && HYDRA_MEMBER.equals(triple.getPredicate().getURI())
          && triple.getObject().isURI()) {
        String member = triple.getObject().getURI();
        if (seenMembers.add(member)) {
          memberOrder.add(member);
        }
      }
    }

    private Model model() {
      return model;
    }

    private List<String> memberOrder() {
      return List.copyOf(memberOrder);
    }
  }

  private Model executeConstructQuery(String query, QuerySolutionMap bindings) {
    return executeConstructQuery(query, bindings, "public");
  }

  private Model executeConstructQuery(String query, QuerySolutionMap bindings, String accessLevel) {
    // The bindings are substituted into the template text before it is parsed, so that a bound
    // variable may also stand where the SPARQL grammar does not allow a variable, such as the
    // LIMIT and OFFSET of the list templates (ADR 0015, decision 7).
    String substituted;
    try {
      substituted = substituteBindings(query, bindings);
    } catch (ARQException e) {
      // The parameterized substitution refused a bound request value — Jena's injection guard,
      // for example a > in a client path segment that is bound as an IRI term. The query is
      // neither parsed nor run; the request cannot be honoured as sent, so this is a client error
      // (400 invalid-request), not a failure of the data source (feature 087 review, follow-up
      // A5). Only the binding step is wrapped: a malformed server-side template still fails at
      // the parsing below as a QueryParseException (a server error), and a failure of the
      // endpoint itself is still translated to a SourceException by the execute step.
      throw new InvalidQueryBindingException(
          "A value of the request could not be bound into the query.", e);
    }
    Query parsedQuery = parseAttributed(query, bindings, substituted);
    return executeConstructQuery(parsedQuery, new QuerySolutionMap(), accessLevel);
  }

  /**
   * Substitutes the bindings into the query text, in three steps. The numeric window variables are
   * substituted as bare integers, because the grammar requires an INTEGER token in {@code LIMIT}
   * and {@code OFFSET} (ADR 0015, decision 7). The reserved {@code ?sort} placeholder of a query
   * collection (feature 087, ADR 0115) is substituted textually with the clause text built from the
   * validated configuration — in the same before-parsing step as the window variables, so that no
   * client term is in the text yet and the substitution can never rewrite a client string literal
   * (feature 087 correctness review). Only then does the parameterized substitution run, which
   * escapes every literal — so untrusted input such as the {@code _search} keyword or a filter
   * value cannot inject query syntax. A filter or sort variable may not reuse the reserved names,
   * and no path-template variable may reuse a reserved name or share one with the endpoint's
   * filter/sort variables (the validator refuses all of these, feature 087 review LOW-2), so the
   * introduced clause's variable is never re-substituted with a client-controlled value.
   */
  static String substituteBindings(String query, QuerySolutionMap bindings) {
    String substituted = substituteWindowVariables(query, bindings);
    substituted = substituteSortVariable(substituted, bindings);
    return new ParameterizedSparqlString(substituted, termBindingsOf(bindings)).toString();
  }

  /**
   * Parses the substituted query template, attributing a parse failure to its cause (ADR 0115
   * residual): the bindings are substituted into the template text before parsing, so a request
   * value the injection guard does not refuse — a space bound as an IRI, for example — can still
   * break the parse and previously surfaced as an untranslated {@link QueryParseException} answered
   * with a 500. The attribution mirrors the handler-side URI guards of feature 087 follow-up A5:
   * when the template re-parsed with safe placeholder bindings of the same term kinds parses, the
   * template is well-formed and the request values necessarily caused the failure — a client error,
   * translated to {@link InvalidQueryBindingException} (400 invalid-request), and the query is
   * never run. When the skeleton itself does not parse, the server-side template is misconfigured
   * and the original {@link QueryParseException} propagates as a server error (500); no parse
   * failure is blanket-mapped to a client error.
   */
  private static Query parseAttributed(
      String template, QuerySolutionMap bindings, String substituted) {
    try {
      return QueryFactory.create(substituted, Syntax.syntaxARQ);
    } catch (QueryParseException e) {
      if (parsesWithSafeBindings(template, bindings)) {
        throw new InvalidQueryBindingException(
            "A value of the request could not be bound into the query.", e);
      }
      throw e;
    }
  }

  /** Whether the template parses once every binding is replaced by a safe placeholder term. */
  private static boolean parsesWithSafeBindings(String template, QuerySolutionMap bindings) {
    try {
      QueryFactory.create(substituteBindings(template, safeBindingsOf(bindings)), Syntax.syntaxARQ);
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }

  /**
   * The safe placeholder bindings of the attribution skeleton: every binding replaced by a term of
   * the same kind that cannot break query parsing — an IRI by a placeholder IRI, a literal by a
   * literal with the same datatype, the numeric window variables by the integer 1 (they are
   * substituted into the text as bare integers) and the reserved {@code sort} clause by a
   * shape-matching clause text.
   */
  private static QuerySolutionMap safeBindingsOf(QuerySolutionMap bindings) {
    QuerySolutionMap safe = new QuerySolutionMap();
    Iterator<String> names = bindings.varNames();
    while (names.hasNext()) {
      String name = names.next();
      RDFNode node = bindings.get(name);
      if (node == null) {
        continue;
      }
      if (node.isLiteral()) {
        Literal literal = node.asLiteral();
        if (SORT_VARIABLE.equals(name)) {
          safe.add(name, ResourceFactory.createPlainLiteral("?x"));
        } else if (WINDOW_VARIABLES.contains(name)) {
          safe.add(name, ResourceFactory.createTypedLiteral(1L));
        } else {
          safe.add(name, ResourceFactory.createTypedLiteral("placeholder", literal.getDatatype()));
        }
      } else {
        safe.add(name, ResourceFactory.createResource("https://example.org/placeholder"));
      }
    }
    return safe;
  }

  /**
   * The bindings for the parameterized substitution: every binding except the reserved {@code sort}
   * clause of feature 087, which is substituted textually instead of as a term.
   */
  private static QuerySolutionMap termBindingsOf(QuerySolutionMap bindings) {
    QuerySolutionMap terms = new QuerySolutionMap();
    java.util.Iterator<String> names = bindings.varNames();
    while (names.hasNext()) {
      String name = names.next();
      if (!SORT_VARIABLE.equals(name)) {
        terms.add(name, bindings.get(name));
      }
    }
    return terms;
  }

  /**
   * The exact shape of a sort clause built from validated configuration: a bare variable ({@code
   * ?date}) or a direction call ({@code ASC(?date)} / {@code DESC(?date)}). Only a value with this
   * shape is ever spliced into the query text.
   */
  private static final java.util.regex.Pattern SORT_CLAUSE_SHAPE =
      java.util.regex.Pattern.compile(
          "^(\\?[A-Za-z_][A-Za-z0-9_]*|(ASC|DESC)\\(\\?[A-Za-z_][A-Za-z0-9_]*\\))$");

  /**
   * Replaces the reserved {@code ?sort} placeholder in the query text by the sort clause text
   * (feature 087, ADR 0115) — the same textual mechanism as the bare-integer paging window, applied
   * before the parameterized substitution so that no client term is in the text yet. The word
   * boundary keeps a longer variable name such as {@code ?sortOrder} untouched.
   *
   * <p>Security (feature 087 review, HIGH, LOW-1, LOW-2): only a value matching the clause shape is
   * spliced; a value outside the shape is not spliced, and the {@code ?sort} placeholder then
   * <em>remains</em> in the query text as an unbound variable — the query still parses and runs
   * unsorted. The shape check is a regex, not a comparison against the clauses the validated
   * configuration can actually produce, so a variable-shaped value ({@code ?x}, {@code ASC(?x)},
   * {@code DESC(?x)}) still matches and is spliced. That residual is closed at start-up validation,
   * not by this guard: the validator reserves the {@code sort} name and refuses path-template
   * variables that collide with the reserved names or the endpoint's filter/sort variables, so no
   * client-controlled value can reach this binding. This guard is defense in depth for a
   * configuration mapped without the validator; its job is keeping arbitrary syntax out of the
   * query text.
   */
  static String substituteSortVariable(String query, QuerySolutionMap bindings) {
    RDFNode sort = bindings.get(SORT_VARIABLE);
    if (sort == null || !sort.isLiteral()) {
      return query;
    }
    String clause = sort.asLiteral().getLexicalForm();
    if (!SORT_CLAUSE_SHAPE.matcher(clause).matches()) {
      return query;
    }
    return query.replaceAll(
        "\\?" + SORT_VARIABLE + "\\b", java.util.regex.Matcher.quoteReplacement(clause));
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
