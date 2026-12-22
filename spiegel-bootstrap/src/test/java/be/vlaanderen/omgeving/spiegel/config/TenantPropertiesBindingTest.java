package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 025 (FR-META-01, FR-HTML-16): the data version and its release date bind from the YAML
 * keys {@code version} and {@code release-date}, which sit under the existing {@code title}, {@code
 * description}, {@code publisher} and {@code licence} keys of a tenant.
 */
class TenantPropertiesBindingTest {

  @Test
  void versionAndReleaseDateBindFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.title", "Example domain")
            .withProperty("spiegel.tenants.example.version", "2026.01")
            .withProperty("spiegel.tenants.example.release-date", "2026-01-15");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.version()).isEqualTo("2026.01");
    assertThat(tenant.releaseDate()).isEqualTo(LocalDate.of(2026, 1, 15));
  }

  @Test
  void versionAndReleaseDateAreAbsentWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.version()).isNull();
    assertThat(tenant.releaseDate()).isNull();
  }
}
