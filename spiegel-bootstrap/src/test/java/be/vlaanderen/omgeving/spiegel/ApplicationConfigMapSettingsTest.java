package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Feature 053 (FR-HTML-06, phase 1): the bootstrap maps the tenant's {@code map-settings}
 * properties to the web adapter's {@link TenantConfiguration.MapSettings} — the map viewer link of
 * feature 032 plus the interactive map settings (tile host, pinned library URL, enabled flag) —
 * disabled with the pinned default library URL when the tenant configures none, the configured
 * values when it does, the default pin when it omits the library URL — and an unpinned or non-https
 * library URL fails the boot at the mapping.
 */
class ApplicationConfigMapSettingsTest {

  /** A tenant with only its base and the given map-settings properties. */
  private static TenantProperties tenantWith(TenantProperties.MapSettingsProperties mapSettings) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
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
        mapSettings,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static TenantConfiguration.MapSettings map(TenantProperties tenant) {
    SpiegelProperties properties =
        new SpiegelProperties(Map.of(), Map.of("example", tenant), List.of(), null, null);
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    return configuration.tenants().get(0).mapSettings();
  }

  @Test
  void mapSettingsAreDisabledWithThePinnedDefaultLibraryUrlWhenNotConfigured() {
    TenantConfiguration.MapSettings mapSettings = map(tenantWith(null));
    assertThat(mapSettings.viewerUrlTemplate()).isNull();
    assertThat(mapSettings.geometryPredicates()).isEmpty();
    assertThat(mapSettings.tileHost()).isNull();
    assertThat(mapSettings.libraryUrl())
        .isEqualTo(TenantConfiguration.MapSettings.DEFAULT_LIBRARY_URL);
    assertThat(mapSettings.interactiveEnabled()).isFalse();
  }

  @Test
  void mapSettingsMapTheConfiguredValues() {
    TenantConfiguration.MapSettings mapSettings =
        map(
            tenantWith(
                new TenantProperties.MapSettingsProperties(
                    "https://viewer.example.org/map?uri={uri}&wkt={wkt}",
                    List.of("geo:hasGeometry"),
                    "https://tile.openstreetmap.org",
                    "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js",
                    true)));
    assertThat(mapSettings.viewerUrlTemplate())
        .isEqualTo("https://viewer.example.org/map?uri={uri}&wkt={wkt}");
    assertThat(mapSettings.geometryPredicates()).containsExactly("geo:hasGeometry");
    assertThat(mapSettings.tileHost()).isEqualTo("https://tile.openstreetmap.org");
    assertThat(mapSettings.libraryUrl())
        .isEqualTo("https://unpkg.com/leaflet@1.9.4/dist/leaflet.js");
    assertThat(mapSettings.interactiveEnabled()).isTrue();
  }

  @Test
  void mapSettingsApplyThePinnedDefaultLibraryUrlWhenItIsOmitted() {
    TenantConfiguration.MapSettings mapSettings =
        map(
            tenantWith(
                new TenantProperties.MapSettingsProperties(
                    null, List.of(), "https://tile.openstreetmap.org", null, true)));
    assertThat(mapSettings.interactiveEnabled()).isTrue();
    assertThat(mapSettings.libraryUrl())
        .isEqualTo(TenantConfiguration.MapSettings.DEFAULT_LIBRARY_URL);
  }

  @Test
  void anUnpinnedLibraryUrlFailsTheBoot() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.MapSettingsProperties(
                            null,
                            List.of(),
                            null,
                            "https://unpkg.com/leaflet@latest/dist/leaflet.js",
                            true))));
  }

  @Test
  void aNonHttpsLibraryUrlFailsTheBoot() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.MapSettingsProperties(
                            null,
                            List.of(),
                            null,
                            "http://unpkg.com/leaflet@1.9.4/dist/leaflet.js",
                            true))));
  }
}
