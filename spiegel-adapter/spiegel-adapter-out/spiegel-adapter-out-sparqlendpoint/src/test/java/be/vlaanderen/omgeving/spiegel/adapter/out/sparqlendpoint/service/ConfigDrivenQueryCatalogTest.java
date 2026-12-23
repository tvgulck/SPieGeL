package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfigDrivenQueryCatalogTest {

  private static final String ENDPOINT_KEY = "example:/doc/{concept}/{id}";

  private static SpResource resource(String configid) {
    return new SpResource(
        "https://data.example.org", "/doc/organisatie", "42", "organisation", Map.of(), configid);
  }

  private static SpResource listResource(Map<String, String> variables) {
    return new SpResource(
        "https://data.example.org", "/doc/stof", "benzeen", "stof", variables, ENDPOINT_KEY);
  }

  @Test
  void configuredQueriesAreReturnedForEndpointKeyAndProfile() {
    List<String> fullQueries = List.of("CONSTRUCT { ?resource ?p ?o } WHERE { ?resource ?p ?o }");
    List<String> summaryQueries =
        List.of("CONSTRUCT { ?resource ?p ?o } WHERE { ?resource ?p ?o } LIMIT 1");
    ConfigDrivenQueryCatalog catalog =
        new ConfigDrivenQueryCatalog(
            Map.of(ENDPOINT_KEY, Map.of("full", fullQueries, "summary", summaryQueries)));

    assertThat(catalog.lookupQueries(resource(ENDPOINT_KEY), new Profile("full")))
        .isEqualTo(fullQueries);
    assertThat(catalog.lookupQueries(resource(ENDPOINT_KEY), new Profile("summary")))
        .isEqualTo(summaryQueries);
  }

  @Test
  void documentAndFragmentsAddsTheFragmentQuery() {
    // FR-URI-12 (phase 2, ADR 0089): a document that describes its hash URIs too gets the fragment
    // query (open question 47: fragments are found by the start of their URI — the document URI
    // plus '#', bound as ?document next to ?resource).
    ConfigDrivenQueryCatalog catalog = new ConfigDrivenQueryCatalog(Map.of());
    SpResource ns =
        new SpResource(
            "https://data.example.org",
            "/ns/co",
            "co",
            "vocabulary",
            Map.of(
                "describes", "document-and-fragments",
                "document", "https://data.example.org/ns/co"),
            ENDPOINT_KEY);

    List<String> queries = catalog.lookupQueries(ns, new Profile("default"));

    assertThat(queries).isEqualTo(DefaultQueries.DEFAULT_QUERIES_WITH_FRAGMENTS);
    assertThat(queries)
        .anyMatch(q -> q.contains("STRSTARTS(STR(?fragment), CONCAT(STR(?document), \"#\"))"));
    // A plain document gets no fragment query.
    assertThat(catalog.lookupQueries(resource(ENDPOINT_KEY), new Profile("default")))
        .isEqualTo(DefaultQueries.DEFAULT_QUERIES);
  }

  @Test
  void unknownEndpointKeyFallsBackToTheDefaultQueries() {
    ConfigDrivenQueryCatalog catalog =
        new ConfigDrivenQueryCatalog(Map.of(ENDPOINT_KEY, Map.of("full", List.of("query"))));

    assertThat(catalog.lookupQueries(resource("other:/doc/{id}"), new Profile("full")))
        .isEqualTo(DefaultQueries.DEFAULT_QUERIES);
  }

  @Test
  void unknownProfileFallsBackToTheDefaultQueries() {
    ConfigDrivenQueryCatalog catalog =
        new ConfigDrivenQueryCatalog(Map.of(ENDPOINT_KEY, Map.of("full", List.of("query"))));

    assertThat(catalog.lookupQueries(resource(ENDPOINT_KEY), new Profile("default")))
        .isEqualTo(DefaultQueries.DEFAULT_QUERIES);
  }

  @Test
  void emptyCatalogFallsBackToTheDefaultQueries() {
    ConfigDrivenQueryCatalog catalog = new ConfigDrivenQueryCatalog(Map.of());

    assertThat(catalog.lookupQueries(resource(ENDPOINT_KEY), new Profile("default")))
        .isEqualTo(DefaultQueries.DEFAULT_QUERIES);
  }

  @Test
  void listProfileReturnsThePropertyListQueriesForAPropertyVariable() {
    ConfigDrivenQueryCatalog catalog = new ConfigDrivenQueryCatalog(Map.of());
    SpResource resource =
        listResource(
            Map.of(
                "property", "https://data.example.org/ns#element",
                "collection", "https://data.example.org/doc/stof/benzeen?_property=co:element",
                "page", "1",
                "pageSize", "100"));

    assertThat(catalog.lookupQueries(resource, new Profile("list")))
        .isEqualTo(ListQueries.propertyListQueries());
  }

  @Test
  void listProfileReturnsTheInverseListQueriesForAnInverseVariable() {
    ConfigDrivenQueryCatalog catalog = new ConfigDrivenQueryCatalog(Map.of());
    SpResource resource =
        listResource(
            Map.of(
                "inverse", "https://data.example.org/ns#stof",
                "page", "2",
                "pageSize", "50"));

    assertThat(catalog.lookupQueries(resource, new Profile("list")))
        .isEqualTo(ListQueries.inverseListQueries());
  }

  @Test
  void listProfileReturnsTheOverviewForABareInverseVariable() {
    ConfigDrivenQueryCatalog catalog = new ConfigDrivenQueryCatalog(Map.of());
    SpResource resource = listResource(Map.of("inverse", "", "page", "1", "pageSize", "100"));

    assertThat(catalog.lookupQueries(resource, new Profile("list")))
        .isEqualTo(ListQueries.inverseOverviewQueries());
  }

  @Test
  void configuredQueriesForTheListProfileTakePrecedenceOverTheShippedListQueries() {
    List<String> configured = List.of("CONSTRUCT { ?resource ?p ?o } WHERE { ?resource ?p ?o }");
    ConfigDrivenQueryCatalog catalog =
        new ConfigDrivenQueryCatalog(Map.of(ENDPOINT_KEY, Map.of("list", configured)));
    SpResource resource = listResource(Map.of("property", "https://data.example.org/ns#element"));

    assertThat(catalog.lookupQueries(resource, new Profile("list"))).isEqualTo(configured);
  }
}
