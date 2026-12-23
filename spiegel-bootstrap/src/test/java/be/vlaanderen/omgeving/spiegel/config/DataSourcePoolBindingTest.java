package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 071 (ADR 0099): the operator settings of the pools, the file readers and the cache
 * refresh bind from the YAML keys {@code postgresql-pool.*}, {@code trino-pool.*}, {@code
 * csv-max-in-memory-rows}, {@code json-stream-threshold-bytes} and {@code
 * cache-refresh-parallelism}, and are absent when not configured, in which case the documented
 * defaults apply at the mapping.
 */
class DataSourcePoolBindingTest {

  @Test
  void postgresqlPoolBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "postgresql")
            .withProperty("spiegel.data-sources.store.url", "jdbc:postgresql://db.example.org/mydb")
            .withProperty("spiegel.data-sources.store.postgresql-pool.max-size", "20")
            .withProperty("spiegel.data-sources.store.postgresql-pool.borrow-timeout", "10s")
            .withProperty("spiegel.data-sources.store.postgresql-pool.validation-timeout", "2s")
            .withProperty("spiegel.data-sources.store.postgresql-pool.idle-timeout", "5m")
            .withProperty("spiegel.data-sources.store.postgresql-pool.max-lifetime", "15m");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    DataSourceProperties.PostgresqlPoolProperties pool =
        properties.dataSources().get("store").postgresqlPool();
    assertThat(pool).isNotNull();
    assertThat(pool.maxSize()).isEqualTo(20);
    assertThat(pool.borrowTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(pool.validationTimeout()).isEqualTo(Duration.ofSeconds(2));
    assertThat(pool.idleTimeout()).isEqualTo(Duration.ofMinutes(5));
    assertThat(pool.maxLifetime()).isEqualTo(Duration.ofMinutes(15));
  }

  @Test
  void trinoPoolBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "trino")
            .withProperty("spiegel.data-sources.store.url", "jdbc:trino://trino.example.org:8080/c")
            .withProperty("spiegel.data-sources.store.trino-pool.maximum-pool-size", "8")
            .withProperty("spiegel.data-sources.store.trino-pool.borrow-timeout", "5s")
            .withProperty("spiegel.data-sources.store.trino-pool.idle-timeout", "2m")
            .withProperty("spiegel.data-sources.store.trino-pool.max-lifetime", "10m")
            .withProperty("spiegel.data-sources.store.trino-pool.test-on-borrow", "true")
            .withProperty("spiegel.data-sources.store.trino-pool.validation-timeout", "9s");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    DataSourceProperties.TrinoPoolProperties pool =
        properties.dataSources().get("store").trinoPool();
    assertThat(pool).isNotNull();
    assertThat(pool.maximumPoolSize()).isEqualTo(8);
    assertThat(pool.borrowTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(pool.idleTimeout()).isEqualTo(Duration.ofMinutes(2));
    assertThat(pool.maxLifetime()).isEqualTo(Duration.ofMinutes(10));
    assertThat(pool.testOnBorrow()).isTrue();
    assertThat(pool.validationTimeout()).isEqualTo(Duration.ofSeconds(9));
  }

  @Test
  void theFileReaderThresholdsBindFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.csv.kind", "csv")
            .withProperty("spiegel.data-sources.csv.url", "classpath:/store.csv")
            .withProperty("spiegel.data-sources.csv.csv-max-in-memory-rows", "1000")
            .withProperty("spiegel.data-sources.json.kind", "json")
            .withProperty("spiegel.data-sources.json.url", "classpath:/store.json")
            .withProperty("spiegel.data-sources.json.json-stream-threshold-bytes", "4096");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    assertThat(properties.dataSources().get("csv").csvMaxInMemoryRows()).isEqualTo(1000);
    assertThat(properties.dataSources().get("json").jsonStreamThresholdBytes()).isEqualTo(4096L);
  }

  @Test
  void cacheRefreshParallelismBindsFromTheYamlKey() {
    MockEnvironment environment =
        new MockEnvironment().withProperty("spiegel.cache-refresh-parallelism", "8");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    assertThat(properties.cacheRefreshParallelism()).isEqualTo(8);
  }

  @Test
  void theNewSettingsAreAbsentWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "postgresql")
            .withProperty(
                "spiegel.data-sources.store.url", "jdbc:postgresql://db.example.org/mydb");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    DataSourceProperties dataSource = properties.dataSources().get("store");
    assertThat(dataSource.postgresqlPool()).isNull();
    assertThat(dataSource.trinoPool()).isNull();
    assertThat(dataSource.csvMaxInMemoryRows()).isNull();
    assertThat(dataSource.jsonStreamThresholdBytes()).isNull();
    assertThat(properties.cacheRefreshParallelism()).isNull();
  }
}
