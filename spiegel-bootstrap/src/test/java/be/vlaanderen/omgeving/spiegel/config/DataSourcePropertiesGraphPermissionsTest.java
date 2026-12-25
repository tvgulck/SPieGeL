package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Disjoint binding and compatibility tests of the per-data-source graph-permissions declaration
 * (ADR 0011, decisions 6-7, tech-ontop follow-up Option A). Undeclared ({@code null}) keeps today's
 * behaviour; only an explicit {@code false} feeds the start-up rule.
 */
class DataSourcePropertiesGraphPermissionsTest {

  @Test
  void springBinderBindsGraphPermissionsThroughTheCanonicalConstructor() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://example.org/sparql")
            .withProperty("spiegel.data-sources.store.graph-permissions", "false");

    DataSourceProperties dataSource = bind(environment);

    assertThat(dataSource.graphPermissions()).isFalse();
    assertThat(dataSource.emissionOrder()).isFalse();
  }

  @Test
  void springBinderLeavesAnAbsentGraphPermissionsUndeclared() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://example.org/sparql");

    assertThat(bind(environment).graphPermissions()).isNull();
  }

  @Test
  void sixteenArgumentCompatibilityConstructorLeavesGraphPermissionsUndeclared() {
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
            null,
            null,
            null);

    assertThat(dataSource.graphPermissions()).isNull();
    assertThat(dataSource.emissionOrder()).isFalse();
    assertThat(dataSource.timeout()).isEqualTo(java.time.Duration.ofSeconds(10));
  }

  private static DataSourceProperties bind(MockEnvironment environment) {
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    return properties.dataSources().get("store");
  }
}
