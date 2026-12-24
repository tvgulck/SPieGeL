package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 053 (FR-HTML-06, phase 1) and its 2026-12-24 marker-stylesheet/CSP amendment: the
 * tenant's map settings bind from the YAML keys {@code map-settings.viewer-url-template}, {@code
 * map-settings.geometry-predicates}, {@code map-settings.tile-host}, {@code
 * map-settings.library-url}, {@code map-settings.interactive-enabled} and {@code
 * map-settings.stylesheet-url}, and default to the disabled interactive map when the tenant
 * configures none.
 */
class MapSettingsBindingTest {

  @Test
  void mapSettingsBindFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty(
                "spiegel.tenants.example.map-settings.viewer-url-template",
                "https://viewer.example.org/map?uri={uri}&wkt={wkt}")
            .withProperty(
                "spiegel.tenants.example.map-settings.geometry-predicates[0]", "geo:hasGeometry")
            .withProperty(
                "spiegel.tenants.example.map-settings.tile-host", "https://tile.openstreetmap.org")
            .withProperty(
                "spiegel.tenants.example.map-settings.library-url",
                "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js")
            .withProperty("spiegel.tenants.example.map-settings.interactive-enabled", "true")
            .withProperty(
                "spiegel.tenants.example.map-settings.stylesheet-url",
                "https://unpkg.com/leaflet@1.9.4/dist/leaflet.css");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.mapSettings()).isNotNull();
    assertThat(tenant.mapSettings().viewerUrlTemplate())
        .isEqualTo("https://viewer.example.org/map?uri={uri}&wkt={wkt}");
    assertThat(tenant.mapSettings().geometryPredicates()).containsExactly("geo:hasGeometry");
    assertThat(tenant.mapSettings().tileHost()).isEqualTo("https://tile.openstreetmap.org");
    assertThat(tenant.mapSettings().libraryUrl())
        .isEqualTo("https://unpkg.com/leaflet@1.9.4/dist/leaflet.js");
    assertThat(tenant.mapSettings().interactiveEnabled()).isTrue();
    assertThat(tenant.mapSettings().stylesheetUrl())
        .isEqualTo("https://unpkg.com/leaflet@1.9.4/dist/leaflet.css");
  }

  @Test
  void mapSettingsDefaultToTheDisabledInteractiveMapWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.mapSettings()).isNotNull();
    assertThat(tenant.mapSettings().viewerUrlTemplate()).isNull();
    assertThat(tenant.mapSettings().geometryPredicates()).isEmpty();
    assertThat(tenant.mapSettings().tileHost()).isNull();
    assertThat(tenant.mapSettings().libraryUrl()).isNull();
    assertThat(tenant.mapSettings().interactiveEnabled()).isFalse();
    assertThat(tenant.mapSettings().stylesheetUrl()).isNull();
  }
}
