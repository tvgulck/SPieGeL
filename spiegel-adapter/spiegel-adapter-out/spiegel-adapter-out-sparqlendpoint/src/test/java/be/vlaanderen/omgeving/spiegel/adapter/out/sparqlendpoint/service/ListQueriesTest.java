package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlEndpointRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.apache.jena.query.ParameterizedSparqlString;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QuerySolutionMap;
import org.apache.jena.query.Syntax;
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
            ListQueries.inverseOverviewQueries())
        .flatMap(List::stream)
        .toList();
  }

  /** Parses a template the way the repository does: with the bindings substituted into the text. */
  private static Query parse(String template) {
    String substituted =
        new ParameterizedSparqlString(
                SparqlEndpointRepository.substituteWindowVariables(template, listBindings()),
                listBindings())
            .toString();
    return QueryFactory.create(substituted, Syntax.syntaxARQ);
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
}
