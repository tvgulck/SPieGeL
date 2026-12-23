package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlEndpointRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.jena.query.Dataset;
import org.apache.jena.query.DatasetFactory;
import org.apache.jena.query.ParameterizedSparqlString;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QuerySolutionMap;
import org.apache.jena.query.Syntax;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.ResourceFactory;
import org.junit.jupiter.api.Test;

/**
 * Verifies the shipped SPARQL templates of the profile {@code list} (ADR 0015, decisions 6 to 8).
 * The paging variables stand in the {@code LIMIT} and {@code OFFSET} clauses, where the SPARQL
 * grammar does not allow a variable, so — as {@code SparqlEndpointRepository} does — the bindings
 * are substituted into the template text before it is parsed; the templates are verified to parse
 * as ARQ and to be CONSTRUCT queries that way.
 */
class ListQueriesTest {

  private static final String PROPERTY_IRI = "https://data.example.org/ns#element";
  private static final String INVERSE_IRI = "https://data.example.org/ns#stof";

  /** The binding map that {@code SparqlEndpointRepository} builds for a list request. */
  private static QuerySolutionMap listBindings() {
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add(
        "resource", ResourceFactory.createResource("https://data.example.org/doc/stof/benzeen"));
    bindings.add("property", ResourceFactory.createResource(PROPERTY_IRI));
    bindings.add("inverse", ResourceFactory.createResource(INVERSE_IRI));
    bindings.add(
        "collection",
        ResourceFactory.createResource(
            "https://data.example.org/doc/stof/benzeen?_property=co:element"));
    bindings.add("page", ResourceFactory.createTypedLiteral(3L));
    bindings.add("pageSize", ResourceFactory.createTypedLiteral(25L));
    bindings.add("listLimit", ResourceFactory.createTypedLiteral(26L));
    bindings.add("listOffset", ResourceFactory.createTypedLiteral(50L));
    bindings.add("pageSizeLimit", ResourceFactory.createTypedLiteral(25L));
    bindings.add("hasMoreLimit", ResourceFactory.createTypedLiteral(1L));
    bindings.add("hasMoreOffset", ResourceFactory.createTypedLiteral(75L));
    bindings.add("countCeiling", ResourceFactory.createTypedLiteral(1000L));
    return bindings;
  }

  private static List<String> allTemplates() {
    return Stream.of(
            ListQueries.propertyListQueries(),
            ListQueries.inverseListQueries(),
            ListQueries.inverseOverviewQueries(),
            ListQueries.propertyListSearchQueries(),
            ListQueries.inverseListSearchQueries())
        .flatMap(List::stream)
        .toList();
  }

  /** Substitutes the bindings into the template text, the way the repository does. */
  private static String substitute(String template, QuerySolutionMap bindings) {
    return new ParameterizedSparqlString(
            SparqlEndpointRepository.substituteWindowVariables(template, bindings), bindings)
        .toString();
  }

  /** Parses a template the way the repository does: with the bindings substituted into the text. */
  private static Query parse(String template) {
    return QueryFactory.create(substitute(template, listBindings()), Syntax.syntaxARQ);
  }

  /** Parses a search template with the keyword bound as a plain literal, as the repository does. */
  private static Query parseSearch(String template, String keyword) {
    QuerySolutionMap bindings = listBindings();
    bindings.add(ListQueries.SEARCH_VARIABLE, ResourceFactory.createPlainLiteral(keyword));
    return QueryFactory.create(substitute(template, bindings), Syntax.syntaxARQ);
  }

  @Test
  void propertyListShipsAPageQueryAndAHasMoreQuery() {
    List<String> queries = ListQueries.propertyListQueries();

    assertThat(queries).hasSize(2);
    assertThat(queries.get(0)).contains("hydra:member");
    assertThat(queries.get(1)).contains("hasMore");
  }

  @Test
  void inverseListShipsAPageQueryAndAHasMoreQuery() {
    List<String> queries = ListQueries.inverseListQueries();

    assertThat(queries).hasSize(2);
    assertThat(queries.get(0)).contains("?inverse").contains("hydra:member");
    assertThat(queries.get(1)).contains("hasMore");
  }

  @Test
  void bareInverseShipsTheOverviewQuery() {
    assertThat(ListQueries.inverseOverviewQueries()).hasSize(1);
  }

  @Test
  void everyTemplateParsesAsArqAndIsAConstructQuery() {
    assertThat(allTemplates())
        .allSatisfy(
            template -> {
              Query query = parse(template);
              assertThat(query.isConstructType()).isTrue();
            });
  }

  @Test
  void pageQueriesBindTheResourceTheCollectionAndThePagingWindow() {
    List<String> propertyPage = ListQueries.propertyListQueries();

    assertThat(propertyPage.get(0))
        .contains("?resource")
        .contains("?property")
        .contains("?collection")
        .contains("LIMIT ?listLimit OFFSET ?listOffset")
        .contains("LIMIT ?pageSizeLimit")
        .contains("ORDER BY ?member");
    assertThat(ListQueries.inverseListQueries().get(0))
        .contains("?member ?inverse ?resource")
        .contains("LIMIT ?listLimit OFFSET ?listOffset")
        .contains("LIMIT ?pageSizeLimit");
  }

  @Test
  void hasMoreQueriesSelectTheExtraRowAndEmitTheHasMoreTriple() {
    assertThat(ListQueries.propertyListQueries().get(1))
        .contains("LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset")
        .contains("?collection spiegel:hasMore \"true\"");
    assertThat(ListQueries.inverseListQueries().get(1))
        .contains("LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset")
        .contains("?collection spiegel:hasMore \"true\"");
  }

  @Test
  void hasMoreQueriesSelectTheExtraRowWithASubSelect() {
    assertThat(ListQueries.propertyListQueries().get(1)).contains("SELECT ?extra");
    assertThat(ListQueries.inverseListQueries().get(1)).contains("SELECT ?extra");
  }

  @Test
  void overviewReportsExactCountsOnlyBelowTheCeiling() {
    String overview = ListQueries.inverseOverviewQueries().get(0);

    assertThat(overview)
        .contains("?s ?predicate ?resource")
        .contains("COUNT(?s)")
        .contains("GROUP BY ?predicate")
        .contains("HAVING (COUNT(?s) <= ?countCeiling)")
        .contains("HAVING (COUNT(?s) > ?countCeiling)")
        .contains("UNION")
        .contains("?collection hydra:member ?predicate")
        .contains("?predicate hydra:totalItems ?count")
        .contains("?predicate spiegel:hasMore ?more");
  }

  @Test
  void membersCarryOneLabelWithThePredicateAndLanguagePriority() {
    String page = ListQueries.propertyListQueries().get(0);

    assertThat(page)
        .contains("?member ?labelPredicate ?label")
        .contains("rdfs:label")
        .contains("skos:prefLabel")
        .contains("dct:title")
        .contains("\"nl\"")
        .contains("\"en\"")
        .contains("MIN(?candidateKey)")
        .contains("GROUP BY ?member")
        .contains("FILTER(?labelKey = ?bestKey)");
  }

  @Test
  void queriesForChoosesTheTemplatesFromTheVariables() {
    assertThat(
            ListQueries.queriesFor(
                Map.of(
                    "property", PROPERTY_IRI,
                    "page", "1",
                    "pageSize", "100")))
        .isEqualTo(ListQueries.propertyListQueries());
    assertThat(
            ListQueries.queriesFor(
                Map.of(
                    "inverse", INVERSE_IRI,
                    "page", "2",
                    "pageSize", "50")))
        .isEqualTo(ListQueries.inverseListQueries());
    assertThat(ListQueries.queriesFor(Map.of("inverse", "")))
        .isEqualTo(ListQueries.inverseOverviewQueries());
    assertThat(ListQueries.queriesFor(Map.of())).isEqualTo(ListQueries.inverseOverviewQueries());
  }

  @Test
  void aPropertyVariableTakesPrecedenceOverAnInverseVariable() {
    assertThat(
            ListQueries.queriesFor(
                Map.of("property", PROPERTY_IRI, "inverse", INVERSE_IRI, "page", "1")))
        .isEqualTo(ListQueries.propertyListQueries());
  }

  @Test
  void searchVariantsFilterTheMembersByLabelBeforeThePagingWindow() {
    // Feature 041 (FR-HTML-05): the page query keeps only the members whose label contains the
    // keyword (case-insensitive CONTAINS over LCASE), inside the member-selection subquery, so
    // before LIMIT/OFFSET; the has-more marker pages over the same filtered set.
    for (List<String> queries :
        List.of(ListQueries.propertyListSearchQueries(), ListQueries.inverseListSearchQueries())) {
      assertThat(queries).hasSize(2);
      String page = queries.get(0);
      assertThat(page)
          .contains("FILTER(CONTAINS(LCASE(?label), ?search))")
          .contains("LIMIT ?listLimit OFFSET ?listOffset")
          .contains("LIMIT ?pageSizeLimit");
      assertThat(page.indexOf("FILTER(CONTAINS(LCASE(?label), ?search))"))
          .isLessThan(page.indexOf("LIMIT ?listLimit OFFSET ?listOffset"));
      assertThat(queries.get(1))
          .contains("FILTER(CONTAINS(LCASE(?label), ?search))")
          .contains("LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset");
      // Both parse as ARQ once the bindings — the keyword as a plain literal — are substituted.
      assertThat(parseSearch(page, "benzeen").isConstructType()).isTrue();
      assertThat(parseSearch(queries.get(1), "benzeen").isConstructType()).isTrue();
    }
  }

  @Test
  void queriesForChoosesTheSearchVariantsWhenTheSearchVariableIsPresent() {
    assertThat(
            ListQueries.queriesFor(
                Map.of(
                    "property", PROPERTY_IRI,
                    "page", "1",
                    "pageSize", "100",
                    "search", "benzeen")))
        .isEqualTo(ListQueries.propertyListSearchQueries());
    assertThat(
            ListQueries.queriesFor(
                Map.of(
                    "inverse", INVERSE_IRI,
                    "page", "2",
                    "pageSize", "50",
                    "search", "benzeen")))
        .isEqualTo(ListQueries.inverseListSearchQueries());
    // A blank keyword is no search, and the bare overview lists predicates, not labelled members,
    // so it has no search variant.
    assertThat(ListQueries.queriesFor(Map.of("property", PROPERTY_IRI, "search", " ")))
        .isEqualTo(ListQueries.propertyListQueries());
    assertThat(ListQueries.queriesFor(Map.of("inverse", "", "search", "benzeen")))
        .isEqualTo(ListQueries.inverseOverviewQueries());
  }

  @Test
  void aSearchKeywordStaysInsideItsStringLiteralAndCannotInjectQuerySyntax() {
    // The repository binds the keyword as a plain literal and the parameterized substitution
    // escapes it, so a keyword that would alter the query's structure unescaped stays one string
    // literal (feature 041, FR-HTML-05).
    String keyword = "x\" . ?s ?p ?o . #";
    QuerySolutionMap bindings = listBindings();
    bindings.add(ListQueries.SEARCH_VARIABLE, ResourceFactory.createPlainLiteral(keyword));

    for (String template :
        List.of(
            ListQueries.propertyListSearchQueries().get(0),
            ListQueries.propertyListSearchQueries().get(1),
            ListQueries.inverseListSearchQueries().get(0),
            ListQueries.inverseListSearchQueries().get(1))) {
      String substituted = substitute(template, bindings);
      assertThat(substituted).contains("\"x\\\" . ?s ?p ?o . #\"");
      assertThat(QueryFactory.create(substituted, Syntax.syntaxARQ).isConstructType()).isTrue();
    }
  }

  /** The bindings of a first page of 25, with the given keyword, as the repository builds them. */
  private static QuerySolutionMap firstPageBindings(String keyword, long hasMoreOffset) {
    QuerySolutionMap bindings = new QuerySolutionMap();
    bindings.add(
        "resource", ResourceFactory.createResource("https://data.example.org/doc/stof/benzeen"));
    bindings.add("property", ResourceFactory.createResource(PROPERTY_IRI));
    bindings.add(
        "collection",
        ResourceFactory.createResource(
            "https://data.example.org/doc/stof/benzeen?_property=co:element&_search=benzeen"));
    bindings.add("page", ResourceFactory.createTypedLiteral(1L));
    bindings.add("pageSize", ResourceFactory.createTypedLiteral(25L));
    bindings.add("listLimit", ResourceFactory.createTypedLiteral(26L));
    bindings.add("listOffset", ResourceFactory.createTypedLiteral(0L));
    bindings.add("pageSizeLimit", ResourceFactory.createTypedLiteral(25L));
    bindings.add("hasMoreLimit", ResourceFactory.createTypedLiteral(1L));
    bindings.add("hasMoreOffset", ResourceFactory.createTypedLiteral(hasMoreOffset));
    bindings.add("countCeiling", ResourceFactory.createTypedLiteral(1000L));
    bindings.add(ListQueries.SEARCH_VARIABLE, ResourceFactory.createPlainLiteral(keyword));
    return bindings;
  }

  /** A store with three labelled members and one unlabelled member of the listed property. */
  private static Dataset storeWithMembers() {
    Dataset dataset = DatasetFactory.createTxnMem();
    Model store = dataset.getDefaultModel();
    Resource resource = store.createResource("https://data.example.org/doc/stof/benzeen");
    Property element = store.createProperty(PROPERTY_IRI);
    addMember(store, resource, element, "https://data.example.org/id/1", "Benzeen");
    addMember(store, resource, element, "https://data.example.org/id/2", "Toluueen");
    addMember(store, resource, element, "https://data.example.org/id/3", "Benzeen derivative");
    store.add(resource, element, store.createResource("https://data.example.org/id/4"));
    return dataset;
  }

  private static void addMember(
      Model store, Resource resource, Property element, String uri, String label) {
    Resource member = store.createResource(uri);
    store.add(resource, element, member);
    store.add(member, store.createProperty(RDFS_LABEL), label);
  }

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String HYDRA_MEMBER = "http://www.w3.org/ns/hydra/core#member";

  @Test
  void theSearchPageQueryKeepsOnlyTheMembersWhoseLabelContainsTheKeyword() {
    // Feature 041 (FR-HTML-05), executed against an in-memory store: the page query constructs
    // only the members whose label contains the keyword, case-insensitively; a member without a
    // label never matches.
    Dataset dataset = storeWithMembers();
    Query page =
        QueryFactory.create(
            substitute(
                ListQueries.propertyListSearchQueries().get(0), firstPageBindings("benzeen", 25)),
            Syntax.syntaxARQ);

    Model result;
    try (QueryExecution execution = QueryExecution.create(page, dataset)) {
      result = execution.execConstruct();
    }

    Resource collection =
        result.createResource(
            "https://data.example.org/doc/stof/benzeen?_property=co:element&_search=benzeen");
    assertThat(
            result
                .listObjectsOfProperty(collection, result.createProperty(HYDRA_MEMBER))
                .mapWith(RDFNode::asResource)
                .mapWith(Resource::getURI)
                .toList())
        .containsExactlyInAnyOrder(
            "https://data.example.org/id/1", "https://data.example.org/id/3");
    // The emitted members carry their chosen label.
    assertThat(
            result
                .listObjectsOfProperty(
                    result.createResource("https://data.example.org/id/1"),
                    result.createProperty(RDFS_LABEL))
                .next()
                .asLiteral()
                .getString())
        .isEqualTo("Benzeen");
  }

  @Test
  void theSearchHasMoreQueryPagesOverTheFilteredSet() {
    // Feature 041: the has-more marker looks for the N+1th row of the same filtered ordering —
    // present when a second matching member exists beyond the page, absent when the filtered set
    // is exhausted.
    Dataset dataset = storeWithMembers();
    String hasMore = "https://w3id.org/spiegel/ns/hasMore";

    Query secondRowExists =
        QueryFactory.create(
            substitute(
                ListQueries.propertyListSearchQueries().get(1), firstPageBindings("benzeen", 1)),
            Syntax.syntaxARQ);
    try (QueryExecution execution = QueryExecution.create(secondRowExists, dataset)) {
      Model result = execution.execConstruct();
      assertThat(
              result.contains(null, result.createProperty(hasMore), result.createLiteral("true")))
          .isTrue();
    }

    Query noSecondRow =
        QueryFactory.create(
            substitute(
                ListQueries.propertyListSearchQueries().get(1), firstPageBindings("benzeen", 2)),
            Syntax.syntaxARQ);
    try (QueryExecution execution = QueryExecution.create(noSecondRow, dataset)) {
      Model result = execution.execConstruct();
      assertThat(result.contains(null, result.createProperty(hasMore), (RDFNode) null)).isFalse();
    }
  }
}
