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
 * Feature 053 (FR-HTML-06, phase 1) and its 2026-12-24 marker-stylesheet/CSP amendment: the
 * bootstrap maps the tenant's {@code map-settings} properties to the web adapter's {@link
 * TenantConfiguration.MapSettings} — the map viewer link of feature 032 plus the interactive map
 * settings (tile host, pinned library URL, enabled flag, pinned stylesheet URL) — disabled with the
 * pinned default library and stylesheet URLs when the tenant configures none, the configured values
 * when it does, the default pins when it omits the URLs — and a moving ({@code latest}), non-https
 * or malformed library or stylesheet URL fails the boot at the mapping, while a deliberately
 * configured unversioned https URL is accepted under the 2026-12-25 operator pin contract (the
 * operator chooses the immutable artifact).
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
  void mapSettingsAreDisabledWithThePinnedDefaultUrlsWhenNotConfigured() {
    TenantConfiguration.MapSettings mapSettings = map(tenantWith(null));
    assertThat(mapSettings.viewerUrlTemplate()).isNull();
    assertThat(mapSettings.geometryPredicates()).isEmpty();
    assertThat(mapSettings.tileHost()).isNull();
    assertThat(mapSettings.libraryUrl())
        .isEqualTo(TenantConfiguration.MapSettings.DEFAULT_LIBRARY_URL);
    assertThat(mapSettings.interactiveEnabled()).isFalse();
    assertThat(mapSettings.stylesheetUrl())
        .isEqualTo(TenantConfiguration.MapSettings.DEFAULT_STYLESHEET_URL);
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
                    true,
                    "https://cdn.example.org/leaflet@1.9.4/dist/leaflet.css")));
    assertThat(mapSettings.viewerUrlTemplate())
        .isEqualTo("https://viewer.example.org/map?uri={uri}&wkt={wkt}");
    assertThat(mapSettings.geometryPredicates()).containsExactly("geo:hasGeometry");
    assertThat(mapSettings.tileHost()).isEqualTo("https://tile.openstreetmap.org");
    assertThat(mapSettings.libraryUrl())
        .isEqualTo("https://unpkg.com/leaflet@1.9.4/dist/leaflet.js");
    assertThat(mapSettings.interactiveEnabled()).isTrue();
    assertThat(mapSettings.stylesheetUrl())
        .isEqualTo("https://cdn.example.org/leaflet@1.9.4/dist/leaflet.css");
  }

  @Test
  void mapSettingsApplyThePinnedDefaultUrlsWhenTheyAreOmitted() {
    TenantConfiguration.MapSettings mapSettings =
        map(
            tenantWith(
                new TenantProperties.MapSettingsProperties(
                    null, List.of(), "https://tile.openstreetmap.org", null, true, null)));
    assertThat(mapSettings.interactiveEnabled()).isTrue();
    assertThat(mapSettings.libraryUrl())
        .isEqualTo(TenantConfiguration.MapSettings.DEFAULT_LIBRARY_URL);
    assertThat(mapSettings.stylesheetUrl())
        .isEqualTo(TenantConfiguration.MapSettings.DEFAULT_STYLESHEET_URL);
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
                            true,
                            null))));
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
                            true,
                            null))));
  }

  @Test
  void anUnpinnedStylesheetUrlFailsTheBoot() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.MapSettingsProperties(
                            null,
                            List.of(),
                            null,
                            null,
                            true,
                            "https://unpkg.com/leaflet@latest/dist/leaflet.css"))));
  }

  @Test
  void aNonHttpsStylesheetUrlFailsTheBoot() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.MapSettingsProperties(
                            null,
                            List.of(),
                            null,
                            null,
                            true,
                            "http://unpkg.com/leaflet@1.9.4/dist/leaflet.css"))));
  }

  @Test
  void aMalformedStylesheetUrlFailsTheBoot() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.MapSettingsProperties(
                            null, List.of(), null, null, true, "not a url"))));
  }

  @Test
  void anUnversionedHttpsLibraryUrlIsAcceptedUnderTheOperatorPinContract() {
    // 2026-12-25 product decision: a deliberately configured absolute https URL with a host IS the
    // approved meaning of pinned — the operator chooses the immutable or version-fixed artifact —
    // so an unversioned URL is allowed; only moving latest, non-https and malformed URLs fail.
    TenantConfiguration.MapSettings mapSettings =
        map(
            tenantWith(
                new TenantProperties.MapSettingsProperties(
                    null,
                    List.of(),
                    null,
                    "https://unpkg.com/leaflet/dist/leaflet.js",
                    true,
                    null)));
    assertThat(mapSettings.libraryUrl()).isEqualTo("https://unpkg.com/leaflet/dist/leaflet.js");
    assertThat(mapSettings.interactiveEnabled()).isTrue();
  }

  @Test
  void anUnversionedHttpsStylesheetUrlIsAcceptedUnderTheOperatorPinContract() {
    // The same approved pin contract for the stylesheet URL (ADR 0081, 2026-12-25 amendment): an
    // unversioned configured https URL maps through, alongside the existing latest/http/malformed
    // refusals above.
    TenantConfiguration.MapSettings mapSettings =
        map(
            tenantWith(
                new TenantProperties.MapSettingsProperties(
                    null,
                    List.of(),
                    null,
                    null,
                    true,
                    "https://unpkg.com/leaflet/dist/leaflet.css")));
    assertThat(mapSettings.stylesheetUrl()).isEqualTo("https://unpkg.com/leaflet/dist/leaflet.css");
    assertThat(mapSettings.interactiveEnabled()).isTrue();
  }
}
