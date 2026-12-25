package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Feature 053 amendment (2026-12-24, marker-stylesheet/CSP phase): the island page loads the map
 * library's stylesheet from the tenant's pinned, configurable {@code stylesheetUrl}, so the
 * stylesheet host joins the page's Content-Security-Policy — in {@code style-src} (the {@code <link
 * rel="stylesheet">} itself) and in {@code img-src} (Leaflet resolves its marker images relative to
 * the CSS URL) — on island pages only. The library host stays in {@code script-src} and the tile
 * host in {@code img-src}; no host source appears twice within one directive; every page without an
 * island keeps its policy byte-identical.
 */
class ContentSecurityPolicyTest {

  private static final String TILE_HOST = "https://tile.openstreetmap.org";
  private static final String LIBRARY_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js";
  private static final String STYLESHEET_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.css";
  private static final String CUSTOM_STYLESHEET_URL =
      "https://cdn.example.org/leaflet@1.9.4/dist/leaflet.css";

  /** A tenant with the given image hosts and map settings; every other setting unset. */
  private static TenantConfiguration tenant(
      List<String> imageHosts, TenantConfiguration.MapSettings mapSettings) {
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        "data.example.org",
        null,
        List.of(),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        null,
        imageHosts,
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

  private static TenantConfiguration.MapSettings mapSettings(
      String tileHost, String libraryUrl, String stylesheetUrl) {
    return new TenantConfiguration.MapSettings(
        null, List.of(), tileHost, libraryUrl, true, stylesheetUrl);
  }

  @Test
  void aPageWithoutAnIslandKeepsItsPolicyByteIdentical() {
    TenantConfiguration tenant =
        tenant(List.of(), mapSettings(TILE_HOST, LIBRARY_URL, STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant))
        .isEqualTo("default-src 'self'; script-src 'unsafe-inline'; img-src 'self'");
    assertThat(ContentSecurityPolicy.of(tenant, false))
        .isEqualTo("default-src 'self'; script-src 'unsafe-inline'; img-src 'self'");
  }

  @Test
  void aPageWithoutAnIslandKeepsTheImageHostsAndGainNoStyleSrc() {
    TenantConfiguration tenant =
        tenant(
            List.of("https://images.example.org"),
            mapSettings(TILE_HOST, LIBRARY_URL, STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant, false))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'"
                + " https://images.example.org");
  }

  @Test
  void anIslandPageAddsTheStylesheetHostToStyleSrcAndImgSrc() {
    TenantConfiguration tenant =
        tenant(List.of(), mapSettings(TILE_HOST, LIBRARY_URL, STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' https://unpkg.com;"
                + " img-src 'self' "
                + TILE_HOST
                + " https://unpkg.com");
  }

  @Test
  void anIslandPageKeepsTheLibraryHostInScriptSrcAndTheTileHostInImgSrc() {
    TenantConfiguration tenant =
        tenant(
            List.of("https://images.example.org"),
            mapSettings(TILE_HOST, LIBRARY_URL, CUSTOM_STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' https://cdn.example.org;"
                + " img-src 'self' https://images.example.org "
                + TILE_HOST
                + " https://cdn.example.org");
  }

  @Test
  void aCustomStylesheetHostAppearsOnceInImgSrcWhenItIsAlsoTheTileHost() {
    // The stylesheet served from the tile host itself: no duplicate host source in img-src.
    TenantConfiguration tenant =
        tenant(List.of(), mapSettings(TILE_HOST, LIBRARY_URL, TILE_HOST + "/leaflet/leaflet.css"));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' "
                + TILE_HOST
                + "; img-src 'self' "
                + TILE_HOST);
  }

  @Test
  void aCustomStylesheetHostAppearsOnceInImgSrcWhenItIsAlsoAnImageHost() {
    TenantConfiguration tenant =
        tenant(
            List.of("https://cdn.example.org"),
            mapSettings(TILE_HOST, LIBRARY_URL, CUSTOM_STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' https://cdn.example.org;"
                + " img-src 'self' https://cdn.example.org "
                + TILE_HOST);
  }

  @Test
  void anIslandPageWithoutATileHostStillAddsTheStylesheetHostToImgSrc() {
    TenantConfiguration tenant = tenant(List.of(), mapSettings(null, LIBRARY_URL, STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' https://unpkg.com;"
                + " img-src 'self' https://unpkg.com");
  }

  @Test
  void anImageHostThatIsAlsoTheTileHostAppearsOnceInImgSrc() {
    // Island path: the tenant lists its tile host as an image host too — the first-seen
    // deduplication guards every island append, so the host appears once, at its first position
    // among the image hosts, and the stylesheet host follows in first-seen order.
    TenantConfiguration tenant =
        tenant(List.of(TILE_HOST), mapSettings(TILE_HOST, LIBRARY_URL, STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' https://unpkg.com;"
                + " img-src 'self' "
                + TILE_HOST
                + " https://unpkg.com");
  }

  @Test
  void aRepeatedImageHostAppearsOnceInImgSrc() {
    // Island path: the tenant's image-host list repeats a host — the first occurrence is
    // appended, the repeat is skipped, and the tile and stylesheet hosts keep their first-seen
    // order behind it.
    TenantConfiguration tenant =
        tenant(
            List.of("https://images.example.org", "https://images.example.org"),
            mapSettings(TILE_HOST, LIBRARY_URL, STYLESHEET_URL));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' https://unpkg.com;"
                + " img-src 'self' https://images.example.org "
                + TILE_HOST
                + " https://unpkg.com");
  }

  @Test
  void anIslandPageWithImageHostTileHostAndStylesheetHostAllEqualAppearsOnceInImgSrc() {
    // Island control: image host = tile host = stylesheet host — the host appears exactly once in
    // img-src (at its first position, among the image hosts) and once in style-src.
    TenantConfiguration tenant =
        tenant(
            List.of(TILE_HOST),
            mapSettings(TILE_HOST, LIBRARY_URL, TILE_HOST + "/leaflet/leaflet.css"));
    assertThat(ContentSecurityPolicy.of(tenant, true))
        .isEqualTo(
            "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                + " style-src 'self' "
                + TILE_HOST
                + "; img-src 'self' "
                + TILE_HOST);
  }

  @Test
  void aPageWithoutAnIslandKeepsItsPolicyByteIdenticalWithATileHostConfigured() {
    // Non-island control: distinct image hosts and a configured tile host change nothing without
    // an island — the policy is exactly the one before the no-duplicate guard, on both overloads.
    TenantConfiguration tenant =
        tenant(
            List.of("https://images.example.org", "https://cdn.example.org"),
            mapSettings(TILE_HOST, LIBRARY_URL, STYLESHEET_URL));
    String expected =
        "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'"
            + " https://images.example.org https://cdn.example.org";
    assertThat(ContentSecurityPolicy.of(tenant)).isEqualTo(expected);
    assertThat(ContentSecurityPolicy.of(tenant, false)).isEqualTo(expected);
  }

  @Test
  void aPageWithoutAnIslandKeepsTheLegacyDuplicateAndWhitespaceHandling() {
    // Non-island control: the legacy branch is verbatim — a repeated image host is appended
    // twice, a padded host is trimmed, a blank host is skipped, and no map host is added, exactly
    // as on HEAD. (Null hosts cannot reach this code: the tenant configuration copies the list
    // with List.copyOf, which refuses nulls.)
    TenantConfiguration tenant =
        tenant(
            List.of(
                "https://images.example.org",
                "https://images.example.org",
                "  https://padded.example.org  ",
                ""),
            mapSettings(TILE_HOST, LIBRARY_URL, STYLESHEET_URL));
    String expected =
        "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'"
            + " https://images.example.org https://images.example.org https://padded.example.org";
    assertThat(ContentSecurityPolicy.of(tenant)).isEqualTo(expected);
    assertThat(ContentSecurityPolicy.of(tenant, false)).isEqualTo(expected);
  }
}
