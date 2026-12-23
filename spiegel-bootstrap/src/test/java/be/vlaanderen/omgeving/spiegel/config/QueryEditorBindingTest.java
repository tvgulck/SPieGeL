package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 052 (FR-HTML-08, ADR 0025, phase 3): the tenant's federated query editor settings bind
 * from the YAML keys {@code query-editor.enabled} and {@code query-editor.comunica-version}, and
 * are absent when the tenant configures none.
 */
class QueryEditorBindingTest {

  @Test
  void queryEditorBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.query-editor.enabled", "true")
            .withProperty("spiegel.tenants.example.query-editor.comunica-version", "4.1.0");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.queryEditor()).isNotNull();
    assertThat(tenant.queryEditor().enabled()).isTrue();
    assertThat(tenant.queryEditor().comunicaVersion()).isEqualTo("4.1.0");
  }

  @Test
  void queryEditorIsAbsentWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.queryEditor()).isNull();
  }
}
