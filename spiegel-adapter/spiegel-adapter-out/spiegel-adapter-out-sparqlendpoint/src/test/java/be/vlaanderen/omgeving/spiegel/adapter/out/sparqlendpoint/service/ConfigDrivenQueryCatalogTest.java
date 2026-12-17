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
}
