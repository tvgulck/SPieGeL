package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 025 (FR-META-01, FR-HTML-16): the data version and its release date bind from the YAML
 * keys {@code version} and {@code release-date}, which sit under the existing {@code title}, {@code
 * description}, {@code publisher} and {@code licence} keys of a tenant.
 *
 * <p>Feature 029 (FR-ES-01, FR-META-01, ADR 0023): the tenant's event streams and dumps bind from
 * the YAML keys {@code event-streams} and {@code dumps}, each entry with {@code name}, {@code
 * endpoint-url} and optional {@code media-type}.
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

  @Test
  void eventStreamsAndDumpsBindFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.event-streams[0].name", "Event stream")
            .withProperty(
                "spiegel.tenants.example.event-streams[0].endpoint-url",
                "https://streams.example.org/feed")
            .withProperty(
                "spiegel.tenants.example.event-streams[0].media-type", "application/ld+json")
            .withProperty("spiegel.tenants.example.dumps[0].name", "Dump")
            .withProperty(
                "spiegel.tenants.example.dumps[0].endpoint-url",
                "https://downloads.example.org/dump.nt");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.eventStreams()).hasSize(1);
    assertThat(tenant.eventStreams().get(0).name()).isEqualTo("Event stream");
    assertThat(tenant.eventStreams().get(0).endpointUrl())
        .isEqualTo(URI.create("https://streams.example.org/feed"));
    assertThat(tenant.eventStreams().get(0).mediaType()).isEqualTo("application/ld+json");
    assertThat(tenant.dumps()).hasSize(1);
    assertThat(tenant.dumps().get(0).name()).isEqualTo("Dump");
    assertThat(tenant.dumps().get(0).endpointUrl())
        .isEqualTo(URI.create("https://downloads.example.org/dump.nt"));
    assertThat(tenant.dumps().get(0).mediaType()).isNull();
  }

  @Test
  void eventStreamsAndDumpsAreEmptyWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.eventStreams()).isEmpty();
    assertThat(tenant.dumps()).isEmpty();
  }

  @Test
  void licencePerLevelBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.licence", "https://example.org/default")
            .withProperty(
                "spiegel.tenants.example.licence-per-level[INTERNAL]",
                "https://example.org/internal");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.licence()).isEqualTo(URI.create("https://example.org/default"));
    assertThat(tenant.licencePerLevel())
        .containsExactlyEntriesOf(Map.of("INTERNAL", URI.create("https://example.org/internal")));
  }

  @Test
  void licencePerLevelIsEmptyWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.licencePerLevel()).isEmpty();
  }
}
