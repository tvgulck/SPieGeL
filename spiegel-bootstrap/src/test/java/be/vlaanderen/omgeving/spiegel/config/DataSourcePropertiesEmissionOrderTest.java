package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/** Disjoint binding and compatibility tests of the per-data-source emission-order flag. */
class DataSourcePropertiesEmissionOrderTest {

  @Test
  void springBinderBindsEmissionOrderThroughTheCanonicalConstructor() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://example.org/sparql")
            .withProperty("spiegel.data-sources.store.emission-order", "true");

    DataSourceProperties dataSource = bind(environment);

    assertThat(dataSource.emissionOrder()).isTrue();
    assertThat(dataSource.timeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(dataSource.levelCredentialKeys()).isEmpty();
  }

  @Test
  void springBinderDefaultsAnAbsentEmissionOrderToFalse() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://example.org/sparql");

    assertThat(bind(environment).emissionOrder()).isFalse();
  }

  @Test
  void fifteenArgumentCompatibilityConstructorDefaultsEmissionOrderToFalse() {
    DataSourceProperties dataSource =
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

    assertThat(dataSource.emissionOrder()).isFalse();
    assertThat(dataSource.timeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(dataSource.levelCredentialKeys()).isEmpty();
  }

  private static DataSourceProperties bind(MockEnvironment environment) {
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    return properties.dataSources().get("store");
  }
}
