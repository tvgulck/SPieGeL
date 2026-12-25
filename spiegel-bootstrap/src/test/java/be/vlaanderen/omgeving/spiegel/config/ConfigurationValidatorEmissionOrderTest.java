package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.config.EndpointProperties.Kind;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Disjoint tests of the emission-order configuration and its structural scope guard. */
class ConfigurationValidatorEmissionOrderTest {

  private static final String QUERY =
      "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member }"
          + " WHERE { ?member a <http://www.w3.org/2004/02/skos/core#Concept> }";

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
  void subjectBoundCollectionRefusesAListProfile() {
    // RED first: the pre-feature validator accepts this configuration even though the query
    // catalog can fall back to the shipped list queries for the reserved profile name.
    List<String> violations = validate(collection(null, listProfile()));

    assertThat(violations)
        .anyMatch(
            violation ->
                violation.contains("profile 'list'") && violation.contains("non-blank query"));
  }

  @Test
  void documentListProfileRemainsValid() {
    // PIN: document lists legitimately use the list profile. Since emission B1 (aca3926) they are
    // inside the emission-order capture gate when emission-order is enabled on the source; this
    // test pins only that the list profile itself remains valid for a document endpoint.
    assertThat(validate(document(listProfile()))).isEmpty();
  }

  @Test
  void queryCollectionListProfileRemainsValid() {
    // PIN: the configured query makes this a query collection, whose list profile is in scope.
    assertThat(validate(collection(QUERY, listProfile()))).isEmpty();
  }

  @Test
  void blankQueryDoesNotTurnASubjectBoundCollectionIntoAQueryCollection() {
    List<String> violations = validate(collection("  ", listProfile()));

    assertThat(violations)
        .anyMatch(
            violation ->
                violation.contains("profile 'list'") && violation.contains("non-blank query"));
  }

  @Test
  void emissionOrderIsRefusedOnEveryNonSparqlDataSource() {
    for (String kind : List.of("csv", "json", "postgresql", "trino", "xml")) {
      assertThat(validateDataSource(dataSource(kind, true)))
          .anyMatch(
              violation ->
                  violation.contains("data source 'store'")
                      && violation.contains("emission-order")
                      && violation.contains("sparql"));
    }
  }

  @Test
  void emissionOrderIsAcceptedOnASparqlDataSource() {
    assertThat(validateDataSource(dataSource("sparql", true))).isEmpty();
  }

  @Test
  void disabledEmissionOrderIsNotRefusedOnANonSparqlDataSource() {
    assertThat(validateDataSource(dataSource("csv", false)))
        .noneMatch(violation -> violation.contains("emission-order"));
  }

  private static Map<String, ProfileProperties> listProfile() {
    return Map.of("list", new ProfileProperties(List.of(QUERY)));
  }

  private static EndpointProperties document(Map<String, ProfileProperties> profiles) {
    return new EndpointProperties(
        Kind.DOCUMENT,
        "/doc/{id}",
        null,
        null,
        "{base}/id/{id}",
        null,
        null,
        profiles,
        null,
        null,
        null,
        null,
        null);
  }

  private static EndpointProperties collection(
      String query, Map<String, ProfileProperties> profiles) {
    return new EndpointProperties(
        Kind.COLLECTION,
        "/collection/{id}",
        null,
        null,
        "{base}/id/{id}",
        null,
        null,
        profiles,
        query,
        null,
        null,
        null,
        null);
  }

  private static List<String> validate(EndpointProperties endpoint) {
    return ConfigurationValidator.validate(
        new SpiegelProperties(
            Map.of("store", SPARQL_STORE),
            Map.of("example", tenant(Map.of("endpoint", endpoint))),
            List.of(),
            null,
            null));
  }

  private static List<String> validateDataSource(DataSourceProperties dataSource) {
    return ConfigurationValidator.validate(
        new SpiegelProperties(
            Map.of("store", dataSource),
            Map.of("example", tenant(Map.of())),
            List.of(),
            null,
            null));
  }

  private static DataSourceProperties dataSource(String kind, Boolean emissionOrder) {
    return new DataSourceProperties(
        kind,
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
        null,
        emissionOrder);
  }

  private static TenantProperties tenant(Map<String, EndpointProperties> endpoints) {
    return new TenantProperties(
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
  }
}
