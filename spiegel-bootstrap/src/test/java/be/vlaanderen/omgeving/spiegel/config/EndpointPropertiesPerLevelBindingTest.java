package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Binding tests of the per-level data-source routing of an endpoint (ADR 0116, work item B, option
 * 2): the YAML keys {@code data-sources-per-level.<level>} bind into the endpoint's {@code
 * dataSourcesPerLevel} map (access-level name to data-source name), and the map is empty when the
 * keys are absent, which keeps the single-source routing of ADR 0029.
 */
class EndpointPropertiesPerLevelBindingTest {

  @Test
  void dataSourcesPerLevelBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.endpoints.doc.kind", "document")
            .withProperty("spiegel.tenants.example.endpoints.doc.path", "/doc/{concept}/{id}")
            .withProperty(
                "spiegel.tenants.example.endpoints.doc.resource", "{base}/id/{concept}/{id}")
            .withProperty(
                "spiegel.tenants.example.endpoints.doc.data-sources-per-level.internal", "other")
            .withProperty(
                "spiegel.tenants.example.endpoints.doc.data-sources-per-level.confidential",
                "secret-store");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();

    EndpointProperties endpoint = properties.tenants().get("example").endpoints().get("doc");

    assertThat(endpoint.dataSourcesPerLevel()).hasSize(2);
    assertThat(endpoint.dataSourcesPerLevel().values())
        .containsExactlyInAnyOrder("other", "secret-store");
    assertThat(endpoint.dataSourcesPerLevel().keySet())
        .anyMatch(key -> key.equalsIgnoreCase("internal"))
        .anyMatch(key -> key.equalsIgnoreCase("confidential"));
  }

  @Test
  void dataSourcesPerLevelIsEmptyWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.endpoints.doc.kind", "document")
            .withProperty("spiegel.tenants.example.endpoints.doc.path", "/doc/{concept}/{id}");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();

    EndpointProperties endpoint = properties.tenants().get("example").endpoints().get("doc");

    assertThat(endpoint.dataSourcesPerLevel()).isEmpty();
  }
}
