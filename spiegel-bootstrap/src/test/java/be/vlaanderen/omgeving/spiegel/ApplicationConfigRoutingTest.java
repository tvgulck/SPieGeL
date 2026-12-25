package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.EndpointProperties;
import be.vlaanderen.omgeving.spiegel.config.EndpointProperties.Kind;
import be.vlaanderen.omgeving.spiegel.config.InvalidConfigurationException;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.repository.RoutingResourceRepository;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Wiring tests of the per-endpoint data-source routing (feature 073, ADR 0101, implementing ADR
 * 0029): the {@code resourceRepository} bean builds one repository per configured data source and
 * routes every {@code document} and {@code collection} endpoint to the repository of the data
 * source it names, with the tenant's default as fallback. An endpoint that refers to no repository
 * fails the boot with a clear message, and a tenant with only a default source behaves exactly as
 * before.
 */
class ApplicationConfigRoutingTest {

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final UserContext USER = UserContext.of("test", Set.of());
  private static final Profile PROFILE = new Profile("default");

  private static TenantProperties tenant(
      String defaultDataSource, Map<String, EndpointProperties> endpoints) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        defaultDataSource,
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

  private static EndpointProperties document(String path, String dataSource) {
    return new EndpointProperties(
        Kind.DOCUMENT,
        path,
        null,
        null,
        "{base}/id/{concept}/{id}",
        dataSource,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static DataSourceProperties csvStore(Path csv) {
    return new DataSourceProperties(
        "csv",
        csv.toUri(),
        null,
        null,
        null,
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false),
                new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false))),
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

  private static DataSourceProperties jsonStore(Path json) {
    return new DataSourceProperties(
        "json",
        json.toUri(),
        null,
        null,
        null,
        null,
        new DataSourceProperties.JsonMapping(
            "/items",
            "https://example.org/id/{/code}",
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code", "https://example.org/ns/code", null, null, false),
                new DataSourceProperties.PointerMapping("/name", RDFS_LABEL, null, "nl", false))),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static ResourceRepository routerFor(SpiegelProperties properties) {
    return new ApplicationConfig(properties)
        .resourceRepository(
            (resource, profile) -> List.of(),
            key -> Optional.empty(),
            TestMeterRegistryProviders.providing(null));
  }

  private static Optional<Graph> query(ResourceRepository router, String routeKey, String localid) {
    return router.findByResource(
        USER,
        new SpResource("https://example.org", "/id", localid, "document", Map.of(), routeKey),
        PROFILE);
  }

  @Test
  void routesEachEndpointToTheRepositoryOfItsOwnDataSource(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    Path json = dir.resolve("countries.json");
    Files.writeString(json, "{\"items\": [{\"code\": \"FR\", \"name\": \"Frankrijk\"}]}");
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("csv-store", csvStore(csv), "json-store", jsonStore(json)),
            Map.of(
                "example",
                tenant(
                    "csv-store",
                    Map.of(
                        "doc", document("/doc/{concept}/{id}", "json-store"),
                        "docCsv", document("/csv/{concept}/{id}", "csv-store")))),
            List.of(),
            null,
            null);

    ResourceRepository router = routerFor(properties);

    assertThat(router).isInstanceOf(RoutingResourceRepository.class);
    // The doc endpoint names the json source: it answers the json record, not the csv row.
    assertThat(query(router, "example:/doc/{concept}/{id}", "FR")).isPresent();
    assertThat(query(router, "example:/doc/{concept}/{id}", "BE")).isEmpty();
    // The docCsv endpoint names the csv source: it answers the csv row, not the json record.
    assertThat(query(router, "example:/csv/{concept}/{id}", "BE")).isPresent();
    assertThat(query(router, "example:/csv/{concept}/{id}", "FR")).isEmpty();
  }

  @Test
  void anEndpointWithoutDataSourceFallsBackToTheTenantDefault(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    Path json = dir.resolve("countries.json");
    Files.writeString(json, "{\"items\": [{\"code\": \"FR\", \"name\": \"Frankrijk\"}]}");
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("csv-store", csvStore(csv), "json-store", jsonStore(json)),
            Map.of(
                "example",
                tenant("csv-store", Map.of("doc", document("/doc/{concept}/{id}", null)))),
            List.of(),
            null,
            null);

    ResourceRepository router = routerFor(properties);

    assertThat(query(router, "example:/doc/{concept}/{id}", "BE")).isPresent();
    assertThat(query(router, "example:/doc/{concept}/{id}", "FR")).isEmpty();
  }

  @Test
  void aCollectionEndpointRoutesToItsOwnDataSource(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    Path json = dir.resolve("countries.json");
    Files.writeString(json, "{\"items\": [{\"code\": \"FR\", \"name\": \"Frankrijk\"}]}");
    EndpointProperties collection =
        new EndpointProperties(
            Kind.COLLECTION,
            "/collection/{concept}/{id}",
            null,
            null,
            "{base}/id/{concept}/{id}",
            "json-store",
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("csv-store", csvStore(csv), "json-store", jsonStore(json)),
            Map.of("example", tenant("csv-store", Map.of("collection", collection))),
            List.of(),
            null,
            null);

    ResourceRepository router = routerFor(properties);

    assertThat(query(router, "example:/collection/{concept}/{id}", "FR")).isPresent();
    assertThat(query(router, "example:/collection/{concept}/{id}", "BE")).isEmpty();
  }

  @Test
  void aFileAndAJdbcSourceRoutePerEndpoint(@TempDir Path dir) throws Exception {
    String url = "jdbc:h2:mem:routing;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    try (Connection connection = DriverManager.getConnection(url);
        Statement statement = connection.createStatement()) {
      statement.execute("DROP TABLE IF EXISTS countries");
      statement.execute("CREATE TABLE countries (code VARCHAR(10), name VARCHAR(100))");
      statement.execute("INSERT INTO countries (code, name) VALUES ('BE', 'Belgie')");
    }
    DataSourceProperties postgresqlStore =
        new DataSourceProperties(
            "postgresql",
            URI.create(url),
            null,
            null,
            null,
            null,
            null,
            new DataSourceProperties.PostgresqlMapping(
                "countries",
                "https://example.org/id/{code}",
                List.of(
                    new DataSourceProperties.ColumnMapping(
                        "code", "https://example.org/ns/code", null, null, false),
                    new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false))),
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nFR,Frankrijk\n");
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("pg-store", postgresqlStore, "csv-store", csvStore(csv)),
            Map.of(
                "example",
                tenant(
                    "pg-store",
                    Map.of(
                        "doc", document("/doc/{concept}/{id}", "pg-store"),
                        "docCsv", document("/csv/{concept}/{id}", "csv-store")))),
            List.of(),
            null,
            null);

    ResourceRepository router = routerFor(properties);
    try {
      // The doc endpoint reads the PostgreSQL table, the docCsv endpoint the csv file.
      assertThat(query(router, "example:/doc/{concept}/{id}", "BE")).isPresent();
      assertThat(query(router, "example:/doc/{concept}/{id}", "FR")).isEmpty();
      assertThat(query(router, "example:/csv/{concept}/{id}", "FR")).isPresent();
      assertThat(query(router, "example:/csv/{concept}/{id}", "BE")).isEmpty();
    } finally {
      ((AutoCloseable) router).close();
    }
  }

  @Test
  void aTenantWithOnlyADefaultSourceBehavesExactlyAsBefore(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    // No endpoints configured: the default set of ADR 0031, decision 13 applies, whose document
    // endpoint routes to the tenant's default source, like the single repository did before.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("csv-store", csvStore(csv)),
            Map.of("example", tenant("csv-store", Map.of())),
            List.of(),
            null,
            null);

    ResourceRepository router = routerFor(properties);

    assertThat(query(router, "example:/doc/{concept}/{id}", "BE")).isPresent();
    assertThat(query(router, "example:/doc/{concept}/{id}", "FR")).isEmpty();
  }

  @Test
  void anEndpointNamingAnUnconfiguredDataSourceFailsTheBoot() {
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(),
            Map.of(
                "example",
                tenant("csv-store", Map.of("doc", document("/doc/{concept}/{id}", "missing")))),
            List.of(),
            null,
            null);

    assertThatThrownBy(() -> routerFor(properties))
        .isInstanceOf(InvalidConfigurationException.class)
        .hasMessageContaining("tenant 'example'")
        .hasMessageContaining("endpoint 'doc'")
        .hasMessageContaining("data source 'missing' is not a configured data source");
  }

  @Test
  void aTenantDefaultNamingAnUnconfiguredDataSourceFailsTheBoot() {
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(),
            Map.of(
                "example", tenant("missing", Map.of("doc", document("/doc/{concept}/{id}", null)))),
            List.of(),
            null,
            null);

    assertThatThrownBy(() -> routerFor(properties))
        .isInstanceOf(InvalidConfigurationException.class)
        .hasMessageContaining("data source 'missing' is not a configured data source");
  }

  @Test
  void aDocumentEndpointWithoutAnyDataSourceFailsTheBoot() {
    // No default data source and an endpoint that names none: no repository to route to.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(),
            Map.of("example", tenant(null, Map.of("doc", document("/doc/{concept}/{id}", null)))),
            List.of(),
            null,
            null);

    assertThatThrownBy(() -> routerFor(properties))
        .isInstanceOf(InvalidConfigurationException.class)
        .hasMessageContaining("refers to no repository")
        .hasMessageContaining("default-data-source");
  }

  @Test
  void aTenantWithoutEndpointsAndWithoutDefaultDataSourceFailsTheBoot() {
    // The default endpoint set of ADR 0031, decision 13 contains a document endpoint, which then
    // refers to no repository: the boot fails with a clear message instead of an NPE.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(), Map.of("example", tenant(null, Map.of())), List.of(), null, null);

    assertThatThrownBy(() -> routerFor(properties))
        .isInstanceOf(InvalidConfigurationException.class)
        .hasMessageContaining("refers to no repository");
  }

  private static EndpointProperties documentWithLevels(
      String path, String dataSource, Map<String, String> dataSourcesPerLevel) {
    return new EndpointProperties(
        Kind.DOCUMENT,
        path,
        null,
        null,
        "{base}/id/{concept}/{id}",
        dataSource,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        dataSourcesPerLevel);
  }

  private static Optional<Graph> queryAs(
      ResourceRepository router, String routeKey, String localid, String level) {
    return router.findByResource(
        new UserContext("test", Set.of(), level),
        new SpResource("https://example.org", "/id", localid, "document", Map.of(), routeKey),
        PROFILE);
  }

  @Test
  void routesEachAccessLevelToTheRepositoryOfItsOwnDataSource(@TempDir Path dir) throws Exception {
    // ADR 0116, work item B, option 2: the endpoint's data-sources-per-level overrides the default
    // source per access level; the level keys are normalized, so a lower-case configured key and
    // any case of the caller's level select the same repository.
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    Path json = dir.resolve("countries.json");
    Files.writeString(json, "{\"items\": [{\"code\": \"FR\", \"name\": \"Frankrijk\"}]}");
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("csv-store", csvStore(csv), "json-store", jsonStore(json)),
            Map.of(
                "example",
                tenant(
                    "csv-store",
                    Map.of(
                        "doc",
                        documentWithLevels(
                            "/doc/{concept}/{id}", null, Map.of("internal", "json-store"))))),
            List.of(),
            null,
            null);

    ResourceRepository router = routerFor(properties);

    // Anonymous and unmapped levels use the tenant's default csv source.
    assertThat(queryAs(router, "example:/doc/{concept}/{id}", "BE", "public")).isPresent();
    assertThat(queryAs(router, "example:/doc/{concept}/{id}", "FR", "public")).isEmpty();
    assertThat(queryAs(router, "example:/doc/{concept}/{id}", "BE", "SECRET")).isPresent();
    // The INTERNAL level routes to the json source, in any case of key and caller level.
    assertThat(queryAs(router, "example:/doc/{concept}/{id}", "FR", "internal")).isPresent();
    assertThat(queryAs(router, "example:/doc/{concept}/{id}", "FR", "INTERNAL")).isPresent();
    assertThat(queryAs(router, "example:/doc/{concept}/{id}", "BE", "internal")).isEmpty();
  }

  @Test
  void anEndpointNamingAnUnconfiguredPerLevelDataSourceFailsTheBoot(@TempDir Path dir)
      throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("csv-store", csvStore(csv)),
            Map.of(
                "example",
                tenant(
                    "csv-store",
                    Map.of(
                        "doc",
                        documentWithLevels(
                            "/doc/{concept}/{id}", null, Map.of("INTERNAL", "missing"))))),
            List.of(),
            null,
            null);

    assertThatThrownBy(() -> routerFor(properties))
        .isInstanceOf(InvalidConfigurationException.class)
        .hasMessageContaining("tenant 'example'")
        .hasMessageContaining("endpoint 'doc'")
        .hasMessageContaining("data source 'missing' of access level 'INTERNAL'");
  }
}
