package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.ListQueries;
import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service.QueryCatalog;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.EndpointProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests for the query-catalog mapping of a query collection (FR-EP-06, feature 042): the bootstrap
 * registers a {@code collection} endpoint's configured {@code query} as the queries of the
 * endpoint's profile {@code list}, so the paged listing runs that query instead of the shipped list
 * templates; an endpoint without a query contributes nothing.
 */
class QueryCollectionCatalogTest {

  private static final String QUERY =
      "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member } WHERE { ?member"
          + " a <http://www.w3.org/2004/02/skos/core#Concept> }";

  private static final DataSourceProperties SPARQL_STORE =
      new DataSourceProperties(
          "sparql",
          URI.create("https://example.org/sparql"),
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null);

  @Test
  void theConfiguredQueryIsServedAsTheListProfileOfTheEndpoint() {
    QueryCatalog catalog = catalogOf(Map.of("c", queryCollection()));
    List<String> queries =
        catalog.lookupQueries(resource("example:/collection/all"), new Profile("list"));
    assertThat(queries).containsExactly(QUERY);
  }

  @Test
  void aCollectionWithoutQueryKeepsTheShippedListTemplates() {
    QueryCatalog catalog =
        catalogOf(
            Map.of(
                "c",
                new EndpointProperties(
                    EndpointProperties.Kind.COLLECTION,
                    "/collection/{concept}/{id}",
                    null,
                    null,
                    "{base}/id/{concept}/{id}",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null)));
    // No configured queries for the endpoint: the catalog falls back to the shipped list
    // templates, chosen from the variables of the resource (ADR 0015).
    List<String> queries =
        catalog.lookupQueries(resource("example:/collection/{concept}/{id}"), new Profile("list"));
    assertThat(queries).isEqualTo(ListQueries.queriesFor(Map.of()));
  }

  private static EndpointProperties queryCollection() {
    return new EndpointProperties(
        EndpointProperties.Kind.COLLECTION,
        "/collection/all",
        null,
        null,
        null,
        null,
        null,
        null,
        QUERY,
        null,
        null,
        null,
        null);
  }

  private static QueryCatalog catalogOf(Map<String, EndpointProperties> endpoints) {
    TenantProperties tenant =
        new TenantProperties(
            URI.create("https://data.example.org"),
            null,
            "store",
            endpoints,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", SPARQL_STORE), Map.of("example", tenant), List.of(), null, null);
    return new ApplicationConfig(properties).queryCatalog();
  }

  private static SpResource resource(String configid) {
    return new SpResource(
        "https://data.example.org", "/collection", "all", "collection", Map.of(), configid);
  }
}
