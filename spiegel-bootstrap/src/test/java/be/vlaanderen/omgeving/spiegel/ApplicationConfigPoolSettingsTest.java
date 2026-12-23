package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.repository.CsvResourceRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.repository.JsonResourceRepository;
import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlPoolOptions;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoPoolConfig;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.cache.CacheRefresher;
import be.vlaanderen.omgeving.spiegel.cache.InMemoryDescriptionCache;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Mapping tests of the operator settings (feature 071, ADR 0099): the {@code postgresql-pool} and
 * {@code trino-pool} groups map onto the adapters' own pool records with the documented defaults
 * for every omitted setting, the {@code csv-max-in-memory-rows} and {@code
 * json-stream-threshold-bytes} thresholds reach the file readers, and the deployment-wide {@code
 * cache-refresh-parallelism} reaches the refresher. An invalid value fails the boot at the mapping,
 * like an invalid layout rule; an absent setting behaves exactly as before feature 071.
 */
class ApplicationConfigPoolSettingsTest {

  private static DataSourceProperties postgresqlStore(
      DataSourceProperties.PostgresqlPoolProperties pool) {
    return new DataSourceProperties(
        "postgresql",
        URI.create("jdbc:postgresql://db.example.org/mydb"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        pool,
        null,
        null,
        null);
  }

  private static DataSourceProperties trinoStore(DataSourceProperties.TrinoPoolProperties pool) {
    return new DataSourceProperties(
        "trino",
        URI.create("jdbc:trino://trino.example.org:8080/mycatalog"),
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
        pool,
        null,
        null);
  }

  private static ResourceRepository repositoryFor(DataSourceProperties dataSource) {
    return ApplicationConfig.repositoryOf(
        dataSource, (resource, profile) -> List.of(), key -> Optional.empty(), null);
  }

  @Test
  void anAbsentPostgresqlPoolGroupMapsToTheDocumentedDefaults() {
    assertThat(ApplicationConfig.postgresqlPoolOptionsOf(postgresqlStore(null)))
        .isEqualTo(PostgresqlPoolOptions.defaults());
  }

  @Test
  void aConfiguredPostgresqlPoolGroupMapsEverySetting() {
    DataSourceProperties.PostgresqlPoolProperties pool =
        new DataSourceProperties.PostgresqlPoolProperties(
            20,
            Duration.ofSeconds(10),
            Duration.ofSeconds(2),
            Duration.ofMinutes(5),
            Duration.ofMinutes(15));
    PostgresqlPoolOptions options =
        ApplicationConfig.postgresqlPoolOptionsOf(postgresqlStore(pool));
    assertThat(options.maxSize()).isEqualTo(20);
    assertThat(options.borrowTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(options.validationTimeout()).isEqualTo(Duration.ofSeconds(2));
    assertThat(options.idleTimeout()).isEqualTo(Duration.ofMinutes(5));
    assertThat(options.maxLifetime()).isEqualTo(Duration.ofMinutes(15));
  }

  @Test
  void aPartialPostgresqlPoolGroupKeepsTheDefaultsForTheOmittedSettings() {
    DataSourceProperties.PostgresqlPoolProperties pool =
        new DataSourceProperties.PostgresqlPoolProperties(20, null, null, null, null);
    PostgresqlPoolOptions options =
        ApplicationConfig.postgresqlPoolOptionsOf(postgresqlStore(pool));
    PostgresqlPoolOptions defaults = PostgresqlPoolOptions.defaults();
    assertThat(options.maxSize()).isEqualTo(20);
    assertThat(options.borrowTimeout()).isEqualTo(defaults.borrowTimeout());
    assertThat(options.validationTimeout()).isEqualTo(defaults.validationTimeout());
    assertThat(options.idleTimeout()).isEqualTo(defaults.idleTimeout());
    assertThat(options.maxLifetime()).isEqualTo(defaults.maxLifetime());
  }

  @Test
  void anInvalidPostgresqlPoolSettingFailsTheBootAtTheMapping() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                ApplicationConfig.postgresqlPoolOptionsOf(
                    postgresqlStore(
                        new DataSourceProperties.PostgresqlPoolProperties(
                            0, null, null, null, null))));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                ApplicationConfig.postgresqlPoolOptionsOf(
                    postgresqlStore(
                        new DataSourceProperties.PostgresqlPoolProperties(
                            null, Duration.ofSeconds(-1), null, null, null))));
  }

  @Test
  void anAbsentTrinoPoolGroupMapsToTheDocumentedDefaults() {
    assertThat(ApplicationConfig.trinoPoolConfigOf(trinoStore(null)))
        .isEqualTo(TrinoPoolConfig.defaults());
  }

  @Test
  void aConfiguredTrinoPoolGroupMapsEverySetting() {
    DataSourceProperties.TrinoPoolProperties pool =
        new DataSourceProperties.TrinoPoolProperties(
            8, Duration.ofSeconds(5), Duration.ofMinutes(2), Duration.ofMinutes(10));
    TrinoPoolConfig config = ApplicationConfig.trinoPoolConfigOf(trinoStore(pool));
    assertThat(config.maximumPoolSize()).isEqualTo(8);
    assertThat(config.borrowTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(config.idleTimeout()).isEqualTo(Duration.ofMinutes(2));
    assertThat(config.maxLifetime()).isEqualTo(Duration.ofMinutes(10));
  }

  @Test
  void aPartialTrinoPoolGroupKeepsTheDefaultsForTheOmittedSettings() {
    DataSourceProperties.TrinoPoolProperties pool =
        new DataSourceProperties.TrinoPoolProperties(8, null, null, null);
    TrinoPoolConfig config = ApplicationConfig.trinoPoolConfigOf(trinoStore(pool));
    TrinoPoolConfig defaults = TrinoPoolConfig.defaults();
    assertThat(config.maximumPoolSize()).isEqualTo(8);
    assertThat(config.borrowTimeout()).isEqualTo(defaults.borrowTimeout());
    assertThat(config.idleTimeout()).isEqualTo(defaults.idleTimeout());
    assertThat(config.maxLifetime()).isEqualTo(defaults.maxLifetime());
  }

  @Test
  void anInvalidTrinoPoolSettingFailsTheBootAtTheMapping() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                ApplicationConfig.trinoPoolConfigOf(
                    trinoStore(new DataSourceProperties.TrinoPoolProperties(0, null, null, null))));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                ApplicationConfig.trinoPoolConfigOf(
                    trinoStore(
                        new DataSourceProperties.TrinoPoolProperties(
                            null, null, Duration.ZERO, null))));
  }

  @Test
  void theConfiguredCsvThresholdStreamsTheFile(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    DataSourceProperties.CsvMapping mapping =
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "csv",
            csv.toUri(),
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            0,
            null);
    CsvResourceRepository repository = (CsvResourceRepository) repositoryFor(dataSource);
    assertThat(repository.isStreaming()).isTrue();
  }

  @Test
  void anAbsentCsvThresholdKeepsASmallFileInMemory(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    DataSourceProperties.CsvMapping mapping =
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "csv",
            csv.toUri(),
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    CsvResourceRepository repository = (CsvResourceRepository) repositoryFor(dataSource);
    assertThat(repository.isStreaming()).isFalse();
  }

  @Test
  void aNegativeCsvThresholdFailsTheBootAtTheMapping(@TempDir Path dir) throws Exception {
    Path csv = dir.resolve("countries.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\n");
    DataSourceProperties.CsvMapping mapping =
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "csv",
            csv.toUri(),
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            -1,
            null);
    assertThatThrownBy(() -> repositoryFor(dataSource)).isInstanceOf(SourceException.class);
  }

  @Test
  void theConfiguredJsonThresholdStreamsTheFile(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("countries.json");
    Files.writeString(json, "{\"items\": [{\"code\": \"BE\", \"name\": \"Belgie\"}]}");
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            "/items",
            "https://example.org/id/{/code}",
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code", "https://example.org/ns/code", null, null, false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "json",
            json.toUri(),
            null,
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            0L);
    JsonResourceRepository repository = (JsonResourceRepository) repositoryFor(dataSource);
    assertThat(repository.isStreaming()).isTrue();
  }

  @Test
  void anAbsentJsonThresholdKeepsASmallFileInMemory(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("countries.json");
    Files.writeString(json, "{\"items\": [{\"code\": \"BE\", \"name\": \"Belgie\"}]}");
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            "/items",
            "https://example.org/id/{/code}",
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code", "https://example.org/ns/code", null, null, false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "json",
            json.toUri(),
            null,
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    JsonResourceRepository repository = (JsonResourceRepository) repositoryFor(dataSource);
    assertThat(repository.isStreaming()).isFalse();
  }

  @Test
  void aNegativeJsonThresholdFailsTheBootAtTheMapping(@TempDir Path dir) throws Exception {
    Path json = dir.resolve("countries.json");
    Files.writeString(json, "{\"items\": [{\"code\": \"BE\", \"name\": \"Belgie\"}]}");
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            "/items",
            "https://example.org/id/{/code}",
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code", "https://example.org/ns/code", null, null, false)));
    DataSourceProperties dataSource =
        new DataSourceProperties(
            "json",
            json.toUri(),
            null,
            null,
            null,
            null,
            mapping,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            -1L);
    assertThatThrownBy(() -> repositoryFor(dataSource)).isInstanceOf(SourceException.class);
  }

  @Test
  void theConfiguredParallelismReachesTheRefresher() {
    SpiegelProperties properties = new SpiegelProperties(Map.of(), Map.of(), List.of(), null, 8);
    CacheRefresher refresher =
        new ApplicationConfig(properties)
            .cacheRefresher(
                new InMemoryDescriptionCache("test-boot"),
                TestMeterRegistryProviders.providing(null));
    try {
      assertThat(refresher.parallelism()).isEqualTo(8);
    } finally {
      refresher.close();
    }
  }

  @Test
  void anAbsentParallelismUsesTheDocumentedDefault() {
    SpiegelProperties properties = new SpiegelProperties(Map.of(), Map.of(), List.of(), null, null);
    CacheRefresher refresher =
        new ApplicationConfig(properties)
            .cacheRefresher(
                new InMemoryDescriptionCache("test-boot"),
                TestMeterRegistryProviders.providing(null));
    try {
      assertThat(refresher.parallelism()).isEqualTo(CacheRefresher.DEFAULT_PARALLELISM);
    } finally {
      refresher.close();
    }
  }

  @Test
  void anInvalidParallelismFailsTheBootAtTheMapping() {
    SpiegelProperties properties = new SpiegelProperties(Map.of(), Map.of(), List.of(), null, 0);
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                new ApplicationConfig(properties)
                    .cacheRefresher(
                        new InMemoryDescriptionCache("test-boot"),
                        TestMeterRegistryProviders.providing(null)));
  }

  @Test
  void aConfiguredTrinoValidationOnBorrowMapsBothSettings() {
    DataSourceProperties.TrinoPoolProperties pool =
        new DataSourceProperties.TrinoPoolProperties(
            8,
            Duration.ofSeconds(5),
            Duration.ofMinutes(2),
            Duration.ofMinutes(10),
            true,
            Duration.ofSeconds(9));
    TrinoPoolConfig config = ApplicationConfig.trinoPoolConfigOf(trinoStore(pool));
    assertThat(config.testOnBorrow()).isTrue();
    assertThat(config.validationTimeout()).isEqualTo(Duration.ofSeconds(9));
  }

  @Test
  void aPartialTrinoPoolGroupKeepsValidationOffByDefault() {
    DataSourceProperties.TrinoPoolProperties pool =
        new DataSourceProperties.TrinoPoolProperties(8, null, null, null);
    TrinoPoolConfig config = ApplicationConfig.trinoPoolConfigOf(trinoStore(pool));
    assertThat(config.testOnBorrow()).isFalse();
    assertThat(config.validationTimeout()).isEqualTo(TrinoPoolConfig.DEFAULT_VALIDATION_TIMEOUT);
  }
}
