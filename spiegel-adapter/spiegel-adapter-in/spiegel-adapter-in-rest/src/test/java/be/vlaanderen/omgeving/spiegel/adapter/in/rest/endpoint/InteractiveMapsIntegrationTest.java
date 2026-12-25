package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebConfig;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ContentNegotiationProblemHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ProblemDetailAdvice;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 053 (FR-HTML-06, phase 1) with feature 058 (FR-HTML-07, phase 2): when the tenant enables
 * the interactive map, the HTML document page of a resource that carries a geometry value shows an
 * interactive map island next to the 'View on map' link of feature 032 — the geometry embedded as
 * GeoJSON derived from the WKT literal, the pinned map library loaded from its configurable URL,
 * and the tile host and library host added to the page's Content-Security-Policy. Phase 2 extends
 * the embedded geometries to lines and multi-geometries and interprets the CRS: WGS84 passes
 * through, Belgian Lambert 1972 (EPSG:31370) is converted to WGS84, and an unsupported CRS, an
 * unsupported WKT form or malformed input degrades to the link only. A resource without a geometry
 * gets nothing; a disabled tenant keeps the page exactly as feature 032 left it. The page stays
 * fully readable without JavaScript (NFR-UI-04): the geometry text and the link remain.
 *
 * <p>Feature 078 (ADR 0106) ships the nl interface-texts bundle, so the map viewer link's text — an
 * interface text of the page language since feature 074 — reads "Bekijk op kaart" on the
 * default-language pages on purpose; the pins below assert the Dutch word.
 *
 * <p>Feature 091 (FR-HTML-07, second half, ADR 0119) adds the CRS-tagged coordinate-pair form on
 * the same geometry paths: a mandatory GeoSPARQL-style CRS prefix {@code <IRI>} followed by exactly
 * two whitespace-separated numbers maps to a GeoJSON {@code Point} — WGS84 passes finite
 * coordinates through verbatim (a number that overflows to a non-finite double degrades), Belgian
 * Lambert 1972 is converted — while a bare pair without a prefix, an unsupported CRS or a malformed
 * pair degrades to the map viewer link only, never a wrong map. The mixed-resource cases pin that
 * an unparseable value never blocks a parseable one: the first parseable geometry value, WKT or
 * pair, becomes the map target.
 *
 * <p>Spec 091 follow-up (partial tile coverage, manual browser verification limit (b)): the island
 * script can run before the page layout settles, and Leaflet measures its container only once, at
 * creation — so the script re-measures on every container size change (a {@code ResizeObserver} on
 * the island container, with the window {@code load} event as the fallback), which keeps the centre
 * and the zoom. The last two tests pin the wiring and that pages without an island gain not one
 * byte of it.
 *
 * <p>Feature 053 amendment (2026-12-24, marker-stylesheet/CSP phase): the island page also loads
 * the library's stylesheet from the tenant's pinned {@code stylesheetUrl} (a {@code <link
 * rel="stylesheet">} in the head), so the island policy carries the stylesheet host in {@code
 * style-src} and {@code img-src} — Leaflet resolves its marker images relative to the CSS URL —
 * next to the library host in {@code script-src} and the tile host in {@code img-src}; {@link
 * #ISLAND_CSP} pins the exact policy. Pages without an island keep {@link #PLAIN_CSP} and gain no
 * stylesheet link; the focused {@link MapStylesheetIntegrationTest} and {@link
 * ContentSecurityPolicyTest} pin the link presence and absence and the exact directives.
 *
 * <p>ADR 0081 (decisions 1 and 4, and the 2026-12-24 amendment, decision 3), with the 2026-12-25
 * allow-list product decision: the island — and with it the island-only CSP hosts — belongs only to
 * pages rendered with the ordinary document template. The document endpoint makes that one
 * eligibility decision after layout selection, so a page whose layout rule selects the compact
 * template of ADR 0055 keeps the map model null: the third tenant below enables the interactive map
 * and serves a supported {@code POINT}, but its compact-layout page gets no island, no GeoJSON, no
 * stylesheet link and {@link #PLAIN_CSP}, byte-identical to a page without a supported geometry.
 * The full template-case matrix (default, compact, list, custom and other shipped templates) lives
 * in {@link MapIslandPageEligibilityIntegrationTest}.
 */
@SpringBootTest(
    classes = InteractiveMapsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class InteractiveMapsIntegrationTest {

  private static final String BASE = "https://maps.example.org";
  private static final String PLAIN_BASE = "https://plain.example.org";
  private static final String COMPACT_BASE = "https://compact.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String POLYGON_DOCUMENT = "/doc/organisatie/43";
  private static final String LINE_DOCUMENT = "/doc/organisatie/44";
  private static final String MULTIPOLYGON_DOCUMENT = "/doc/organisatie/45";
  private static final String LAMBERT_DOCUMENT = "/doc/organisatie/46";
  private static final String NO_GEOMETRY_DOCUMENT = "/doc/organisatie/7";
  private static final String MALFORMED_DOCUMENT = "/doc/organisatie/97";
  private static final String UNSUPPORTED_CRS_DOCUMENT = "/doc/organisatie/98";
  private static final String UNSUPPORTED_FORM_DOCUMENT = "/doc/organisatie/99";
  private static final String PAIR_DOCUMENT = "/doc/organisatie/50";
  private static final String LAMBERT_PAIR_DOCUMENT = "/doc/organisatie/51";
  private static final String BARE_PAIR_DOCUMENT = "/doc/organisatie/52";
  private static final String UNSUPPORTED_CRS_PAIR_DOCUMENT = "/doc/organisatie/53";
  private static final String NON_GEOMETRY_PAIR_DOCUMENT = "/doc/organisatie/54";
  private static final String MIXED_BARE_PAIR_AND_WKT_DOCUMENT = "/doc/organisatie/55";
  private static final String MIXED_MALFORMED_WKT_AND_PAIR_DOCUMENT = "/doc/organisatie/56";
  private static final String NON_FINITE_WKT_DOCUMENT = "/doc/organisatie/57";
  private static final String MIXED_NON_FINITE_WKT_AND_WKT_DOCUMENT = "/doc/organisatie/58";
  private static final String POINT = "POINT(1 2)";
  private static final String POLYGON = "POLYGON((1 2, 3 4, 5 6, 1 2))";
  private static final String LINESTRING = "LINESTRING(1 2, 3 4)";
  private static final String MULTIPOLYGON =
      "MULTIPOLYGON(((1 2, 3 4, 5 6, 1 2)), ((7 8, 9 10, 7 8)))";

  /** Grand Place, Brussels, in Belgian Lambert 1972 (EPSG:31370). */
  private static final String LAMBERT_POINT =
      "<http://www.opengis.net/def/crs/EPSG/0/31370> POINT(148799.082 170699.688)";

  /** Belgian Lambert 2008 (EPSG:3812): a CRS phase 2 deliberately does not convert. */
  private static final String UNSUPPORTED_CRS =
      "<http://www.opengis.net/def/crs/EPSG/0/3812> POINT(150000 170000)";

  private static final String MALFORMED = "POINT(1 2";
  private static final String UNSUPPORTED_FORM = "GEOMETRYCOLLECTION(POINT(1 2))";

  /**
   * A WGS84 WKT position whose number overflows to a non-finite double (ADR 0119 follow-up): a
   * valid JSON number that would reach the GeoJSON and Leaflet as Infinity — a silent wrong map.
   */
  private static final String NON_FINITE_WKT =
      "<http://www.opengis.net/def/crs/OGC/1.3/CRS84> POINT(1e999 2)";

  /** A CRS84 coordinate pair (feature 091, ADR 0119): WGS84 longitude/latitude as written. */
  private static final String CRS84_PAIR =
      "<http://www.opengis.net/def/crs/OGC/1.3/CRS84> 4.3517 50.8503";

  /** A Belgian Lambert 1972 coordinate pair: converted to WGS84 before embedding. */
  private static final String LAMBERT_PAIR =
      "<http://www.opengis.net/def/crs/EPSG/0/31370> 148799.082 170699.688";

  /** A bare pair without a CRS prefix: ambiguous, so it degrades to the link only. */
  private static final String BARE_PAIR = "4.3517 50.8503";

  /**
   * A pair in Belgian Lambert 2008 (EPSG:3812): a CRS feature 091 deliberately does not convert.
   */
  private static final String UNSUPPORTED_CRS_PAIR =
      "<http://www.opengis.net/def/crs/EPSG/0/3812> 150000 170000";

  /**
   * The WGS84 reference of the Lambert point above, computed with PROJ 9.8.1 (pyproj 3.8), the
   * EPSG:31370 → EPSG:4326 pipeline with EPSG:15929 (stated accuracy 1 m); the test verifies within
   * 0.000001° ≈ 0.1 mm.
   */
  private static final double[] GRAND_PLACE_WGS84 = {4.3516999960583185, 50.84670000283664};

  private static final double TOLERANCE_DEGREES = 0.000001;
  private static final String TEMPLATE = "https://viewer.example.org/map?uri={uri}&wkt={wkt}";
  private static final String TILE_HOST = "https://tile.openstreetmap.org";
  private static final String LIBRARY_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js";
  private static final String STYLESHEET_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.css";

  /** The policy of every page that carries no map island, exactly as before feature 053. */
  private static final String PLAIN_CSP =
      "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'";

  /**
   * The policy of a page that carries the map island since the 2026-12-24 marker-stylesheet/CSP
   * amendment: the library host in {@code script-src}, the stylesheet host in {@code style-src} and
   * — because Leaflet resolves its marker images relative to the CSS URL — in {@code img-src}, next
   * to the tile host.
   */
  private static final String ISLAND_CSP =
      "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
          + " style-src 'self' https://unpkg.com;"
          + " img-src 'self' "
          + TILE_HOST
          + " https://unpkg.com";

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
    ProblemDetailAdvice.class,
    ContentNegotiationProblemHandler.class,
    WebConfig.class
  })
  static class TestApp {

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      // One tenant with the interactive map enabled, one with the same map settings but the
      // interactive map disabled; both declare the same prefixes and the same map viewer template.
      TenantConfiguration maps =
          new TenantConfiguration(
              "maps",
              URI.create(BASE),
              "maps.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(
                  "ex", "http://example.org/",
                  "geo", "http://www.opengis.net/ont/geosparql#"),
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
              List.of(),
              null,
              null,
              null,
              null,
              new TenantConfiguration.MapSettings(
                  TEMPLATE, List.of("ex:geometry"), TILE_HOST, null, true, null),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      TenantConfiguration plain =
          new TenantConfiguration(
              "plain",
              URI.create(PLAIN_BASE),
              "plain.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(
                  "ex", "http://example.org/",
                  "geo", "http://www.opengis.net/ont/geosparql#"),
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
              List.of(),
              null,
              null,
              null,
              null,
              new TenantConfiguration.MapSettings(
                  TEMPLATE, List.of("ex:geometry"), TILE_HOST, null, false, null),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      // A third tenant with the same interactive map settings as "maps" (enabled, a tile host), but
      // a layout rule that selects the compact template of ADR 0055 for its document pages. The
      // island is deliberately not wired on the compact layout (ADR 0081, decision 1), so these
      // pages must keep the map model null and gain no island-only CSP host.
      TenantConfiguration compact =
          new TenantConfiguration(
              "compact",
              URI.create(COMPACT_BASE),
              "compact.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(
                  "ex", "http://example.org/",
                  "geo", "http://www.opengis.net/ont/geosparql#"),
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
              List.of(),
              null,
              new TenantConfiguration.Layouts(
                  List.of(
                      new TenantConfiguration.LayoutRule(
                          "description-compact",
                          null,
                          "https://compact\\.example\\.org/id/organisatie/.*"))),
              null,
              null,
              new TenantConfiguration.MapSettings(
                  TEMPLATE, List.of("ex:geometry"), TILE_HOST, null, true, null),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      return new WebAdapterConfiguration(List.of(maps, plain, compact), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        // The root URI is rebuilt from the resource's parts, so both tenants' bases match.
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI root = rdf.createIRI(rootUri);
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        IRI asWkt = rdf.createIRI("http://www.opengis.net/ont/geosparql#asWKT");
        IRI wktLiteral = rdf.createIRI("http://www.opengis.net/ont/geosparql#wktLiteral");
        switch (spResource.localid()) {
          case "42" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 42"));
            // A wktLiteral POINT: a geometry whatever its predicate, and a supported WKT form.
            graph.add(root, asWkt, rdf.createLiteral(POINT, wktLiteral));
          }
          case "43" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 43"));
            graph.add(root, asWkt, rdf.createLiteral(POLYGON, wktLiteral));
          }
          case "44" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 44"));
            // A wktLiteral LINESTRING: supported since phase 2 (feature 058).
            graph.add(root, asWkt, rdf.createLiteral(LINESTRING, wktLiteral));
          }
          case "45" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 45"));
            graph.add(root, asWkt, rdf.createLiteral(MULTIPOLYGON, wktLiteral));
          }
          case "46" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 46"));
            // A wktLiteral in Belgian Lambert 1972: converted to WGS84 since phase 2.
            graph.add(root, asWkt, rdf.createLiteral(LAMBERT_POINT, wktLiteral));
          }
          case "97" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 97"));
            // Malformed WKT: degrades to the map viewer link only.
            graph.add(root, asWkt, rdf.createLiteral(MALFORMED, wktLiteral));
          }
          case "98" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 98"));
            // A CRS phase 2 does not convert (Lambert 2008): degrades to the link only.
            graph.add(root, asWkt, rdf.createLiteral(UNSUPPORTED_CRS, wktLiteral));
          }
          case "99" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 99"));
            // A wktLiteral GEOMETRYCOLLECTION: a geometry, but a WKT form phase 2 does not support.
            graph.add(root, asWkt, rdf.createLiteral(UNSUPPORTED_FORM, wktLiteral));
          }
          case "50" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 50"));
            // A CRS84 coordinate pair on the wktLiteral datatype (feature 091): a geometry
            // whatever its predicate, and a supported pair form.
            graph.add(root, asWkt, rdf.createLiteral(CRS84_PAIR, wktLiteral));
          }
          case "51" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 51"));
            // A Lambert 72 pair on the tenant's configured geometry predicate: recognised through
            // the predicate, converted to WGS84 before embedding.
            graph.add(
                root,
                rdf.createIRI("http://example.org/geometry"),
                rdf.createLiteral(LAMBERT_PAIR));
          }
          case "52" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 52"));
            // A bare pair without a CRS prefix: ambiguous — no declared CRS, no axis order — so
            // it degrades to the map viewer link only; SPieGeL does not guess.
            graph.add(root, asWkt, rdf.createLiteral(BARE_PAIR, wktLiteral));
          }
          case "53" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 53"));
            // A pair in a CRS feature 091 does not convert (Lambert 2008): degrades to the link.
            graph.add(root, asWkt, rdf.createLiteral(UNSUPPORTED_CRS_PAIR, wktLiteral));
          }
          case "54" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 54"));
            // A pair on a predicate that is not a geometry predicate and without the wktLiteral
            // datatype: not a geometry, so no island and no map viewer link.
            graph.add(
                root, rdf.createIRI("http://example.org/note"), rdf.createLiteral(CRS84_PAIR));
          }
          case "55" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 55"));
            // A mixed resource: an unparseable bare pair next to a valid WKT point. Exactly one
            // value parses, so the island target is deterministic whatever the iteration order.
            graph.add(root, asWkt, rdf.createLiteral(BARE_PAIR, wktLiteral));
            graph.add(root, asWkt, rdf.createLiteral(POINT, wktLiteral));
          }
          case "56" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 56"));
            // The reverse mix: a malformed WKT next to a valid CRS84 pair on the tenant's
            // geometry predicate. Again exactly one value parses.
            graph.add(root, asWkt, rdf.createLiteral(MALFORMED, wktLiteral));
            graph.add(
                root, rdf.createIRI("http://example.org/geometry"), rdf.createLiteral(CRS84_PAIR));
          }
          case "57" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 57"));
            // A WGS84 WKT position whose number overflows to a non-finite double (ADR 0119
            // follow-up): degrades to the map viewer link only, never a wrong map.
            graph.add(root, asWkt, rdf.createLiteral(NON_FINITE_WKT, wktLiteral));
          }
          case "58" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 58"));
            // A mixed resource: a non-finite WKT position next to a valid WKT point. Exactly one
            // value parses, so the island target is deterministic whatever the iteration order.
            graph.add(root, asWkt, rdf.createLiteral(NON_FINITE_WKT, wktLiteral));
            graph.add(root, asWkt, rdf.createLiteral(POINT, wktLiteral));
          }
          case "7" -> graph.add(root, label, rdf.createLiteral("Organisatie 7"));
          default -> throw new ResourceNotFoundException(spResource);
        }
        return graph;
      };
    }
  }

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /** The URL-encoded lexical form of a geometry literal, as the map viewer link carries it. */
  private static String encoded(String wkt) {
    return URLEncoder.encode(wkt, StandardCharsets.UTF_8);
  }

  /** The positions of the island's embedded GeoJSON data block, as {@code [lon, lat]} pairs. */
  private static List<double[]> mapPositionsOf(String body) {
    Matcher block =
        Pattern.compile("id=\"map-geojson\"[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(body);
    assertThat(block.find()).as("the map island's GeoJSON data block").isTrue();
    List<double[]> positions = new ArrayList<>();
    Matcher position =
        Pattern.compile("\\[(-?\\d+(?:\\.\\d+)?),(-?\\d+(?:\\.\\d+)?)\\]").matcher(block.group(1));
    while (position.find()) {
      positions.add(
          new double[] {
            Double.parseDouble(position.group(1)), Double.parseDouble(position.group(2))
          });
    }
    return positions;
  }

  /**
   * The body of a response as text, decoded as UTF-8: the HTML answers are written as UTF-8 bytes
   * while the content type carries no charset parameter, so the mock response's default {@code
   * getContentAsString()} would decode them as ISO-8859-1 — the pattern feature 074 introduced and
   * feature 078 (ADR 0106) follows for its Dutch assertions.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  /** The island's inline script — the script block that creates the Leaflet map — as rendered. */
  private static String islandScriptOf(String body) {
    Matcher scripts = Pattern.compile("<script>(.*?)</script>", Pattern.DOTALL).matcher(body);
    String found = null;
    while (scripts.find()) {
      if (scripts.group(1).contains("L.map(")) {
        found = scripts.group(1);
      }
    }
    assertThat(found).as("the map island's inline script").isNotNull();
    return found;
  }

  @Test
  void pointGeometryGetsTheMapIslandWithTheEmbeddedGeoJsonAndTheCspHosts() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("maps.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The island sits next to the map viewer link, which remains: an addition, not a replacement.
    // The link text is the interface text of the page language — feature 078 (ADR 0106) ships the
    // nl bundle, so the default language renders "Bekijk op kaart" on purpose.
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains(POINT)
        .contains("id=\"map\"")
        .contains("class=\"map-island\"")
        .contains("data-tiles=\"" + TILE_HOST + "/{z}/{x}/{y}.png\"")
        .contains("id=\"map-geojson\"")
        .contains("\"type\":\"FeatureCollection\"")
        .contains("\"id\":\"" + BASE + "/id/organisatie/42\"")
        .contains("\"type\":\"Point\"")
        .contains("\"coordinates\":[1,2]")
        .contains(LIBRARY_URL)
        // Since the 2026-12-24 marker-stylesheet/CSP amendment the island page also carries the
        // pinned stylesheet link in its head.
        .contains("<link rel=\"stylesheet\" href=\"" + STYLESHEET_URL + "\">");
  }

  @Test
  void polygonGeometryGetsTheMapIslandWithAGeoJsonPolygon() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(POLYGON_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("id=\"map\"")
        .contains("\"type\":\"Polygon\"")
        .contains("\"coordinates\":[[[1,2],[3,4],[5,6],[1,2]]]");
  }

  @Test
  void resourceWithoutGeometryGetsNothing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(NO_GEOMETRY_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("Organisatie 7")
        .doesNotContain("Bekijk op kaart")
        .doesNotContain("View on map")
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("rel=\"stylesheet\"");
  }

  @Test
  void lineStringGeometryGetsTheMapIslandWithAGeoJsonLineString() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(LINE_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("id=\"map\"")
        .contains("\"type\":\"LineString\"")
        .contains("\"coordinates\":[[1,2],[3,4]]");
  }

  @Test
  void multiPolygonGeometryGetsTheMapIslandWithAGeoJsonMultiPolygon() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(MULTIPOLYGON_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("id=\"map\"")
        .contains("\"type\":\"MultiPolygon\"")
        .contains("\"coordinates\":[[[[1,2],[3,4],[5,6],[1,2]]],[[[7,8],[9,10],[7,8]]]]");
  }

  @Test
  void lambertPointGetsTheMapIslandWithConvertedWgs84Coordinates() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(LAMBERT_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            // The island is on the page, so the policy carries the library and tile hosts.
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("id=\"map\"").contains("\"type\":\"Point\"");
    // The Lambert 72 position is converted to WGS84, within the verification tolerance of the
    // PROJ reference (the conversion's own stated accuracy is 1 m, EPSG:15929).
    List<double[]> positions = mapPositionsOf(body);
    assertThat(positions).hasSize(1);
    assertThat(positions.get(0)[0]).isCloseTo(GRAND_PLACE_WGS84[0], within(TOLERANCE_DEGREES));
    assertThat(positions.get(0)[1]).isCloseTo(GRAND_PLACE_WGS84[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void unsupportedCrsDegradesToTheMapViewerLinkOnly() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(UNSUPPORTED_CRS_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            // No island on the page, so the policy keeps the tile host and the library host out.
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The geometry value still carries the server-written link of feature 032, and nothing more:
    // an unsupported CRS never produces a wrong map.
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(UNSUPPORTED_CRS))
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void malformedWktDegradesToTheMapViewerLinkOnly() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(MALFORMED_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(MALFORMED))
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void unsupportedWktFormDegradesToTheMapViewerLinkOnly() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(UNSUPPORTED_FORM_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            // No island on the page, so the policy keeps the tile host and the library host out.
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The geometry value still carries the server-written link of feature 032, and nothing more.
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(UNSUPPORTED_FORM))
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void disabledInteractiveMapChangesNothing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("plain.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The map viewer link of feature 032 still renders; the island, the GeoJSON and the CSP hosts
    // do not, even though the tenant configures a tile host.
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains(POINT)
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("rel=\"stylesheet\"");
  }

  @Test
  void aCompactLayoutPageWithASupportedGeometryGetsNoIslandAndNoIslandCspHosts() throws Exception {
    // The interactive map is enabled and the resource carries a supported POINT geometry, but the
    // tenant's layout rule selects the compact template (ADR 0055), which deliberately carries no
    // island (ADR 0081, decision 1). The one eligibility decision after layout selection keeps the
    // map model null, so the page gains no island, no GeoJSON, no library or stylesheet link — and
    // no island-only CSP host (ADR 0081, decision 4, and the 2026-12-24 amendment, decision 3).
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("compact.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            // The policy is exactly the one of a page without an island, byte-identical.
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The compact layout was selected, and the geometry value still renders as readable text.
    assertThat(body).contains("class=\"description-compact\"").contains(POINT);
    assertThat(body)
        .doesNotContain("id=\"map\"")
        .doesNotContain("class=\"map-island\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("rel=\"stylesheet\"");
  }

  @Test
  void crs84PairGetsTheMapIslandWithTheEmbeddedGeoJsonPointAndTheCspHosts() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(PAIR_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The island sits next to the map viewer link, which remains and whose {wkt} placeholder
    // receives the pair's URL-encoded lexical form, unchanged from today (AC-1.3).
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(CRS84_PAIR))
        .contains("id=\"map\"")
        .contains("class=\"map-island\"")
        .contains("data-tiles=\"" + TILE_HOST + "/{z}/{x}/{y}.png\"")
        .contains("id=\"map-geojson\"")
        .contains("\"type\":\"FeatureCollection\"")
        .contains("\"id\":\"" + BASE + "/id/organisatie/50\"")
        .contains("\"type\":\"Point\"")
        // WGS84 passes the coordinates through verbatim, as written (AC-1.1).
        .contains("\"coordinates\":[4.3517,50.8503]")
        .contains(LIBRARY_URL);
  }

  @Test
  void lambertPairGetsTheMapIslandWithConvertedWgs84Coordinates() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(LAMBERT_PAIR_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            // The island is on the page, so the policy carries the library and tile hosts.
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("id=\"map\"").contains("\"type\":\"Point\"");
    // The Lambert 72 pair is converted to WGS84, within the verification tolerance of the PROJ
    // reference (the conversion's own stated accuracy is 1 m, EPSG:15929) — AC-2.1.
    List<double[]> positions = mapPositionsOf(body);
    assertThat(positions).hasSize(1);
    assertThat(positions.get(0)[0]).isCloseTo(GRAND_PLACE_WGS84[0], within(TOLERANCE_DEGREES));
    assertThat(positions.get(0)[1]).isCloseTo(GRAND_PLACE_WGS84[1], within(TOLERANCE_DEGREES));
  }

  @Test
  void barePairDegradesToTheMapViewerLinkOnly() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(BARE_PAIR_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // No CRS prefix, so no declared CRS and no axis order: SPieGeL does not guess — the value
    // keeps its link, no island is emitted and the CSP is unchanged (AC-3.1).
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(BARE_PAIR))
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void unsupportedCrsPairDegradesToTheMapViewerLinkOnly() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(UNSUPPORTED_CRS_PAIR_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // A CRS feature 091 does not convert (Lambert 2008): the link only, never a wrong map (AC-3.2).
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(UNSUPPORTED_CRS_PAIR))
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void pairOnANonGeometryPredicateGetsNoIslandAndNoLink() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(NON_GEOMETRY_PAIR_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // Recognition stays gated by isGeometry (AC-4.3): no geometry predicate and no wktLiteral
    // datatype, so the pair is an ordinary literal — no island and no map viewer link.
    assertThat(body)
        .contains("Organisatie 54")
        .contains("4.3517 50.8503")
        .doesNotContain("Bekijk op kaart")
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void disabledInteractiveMapKeepsAPairToTheLinkOnly() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(PAIR_DOCUMENT)
                    .with(serverName("plain.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // A tenant that does not enable the interactive map changes nothing (AC-3.4): the map viewer
    // link of feature 032 still renders; the island, the GeoJSON and the CSP hosts do not.
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(CRS84_PAIR))
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void anUnparseableBarePairNeverBlocksAParseableWktValue() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(MIXED_BARE_PAIR_AND_WKT_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    // Mixed pair/WKT resource: the first parseable geometry value becomes the map target. The
    // bare pair degrades to its own link but never blocks the valid WKT point — exactly one
    // value parses, so the outcome holds whatever order the values are iterated in.
    assertThat(body)
        .contains("id=\"map\"")
        .contains("\"type\":\"Point\"")
        .contains("\"coordinates\":[1,2]")
        .contains("wkt=" + encoded(BARE_PAIR))
        .contains("wkt=" + encoded(POINT));
  }

  @Test
  void anUnparseableWktNeverBlocksAParseablePairValue() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(MIXED_MALFORMED_WKT_AND_PAIR_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The reverse mix: the malformed WKT degrades to its link; the valid CRS84 pair on the
    // geometry predicate becomes the map target, its coordinates verbatim.
    assertThat(body)
        .contains("id=\"map\"")
        .contains("\"type\":\"Point\"")
        .contains("\"coordinates\":[4.3517,50.8503]")
        .contains("wkt=" + encoded(MALFORMED))
        .contains("wkt=" + encoded(CRS84_PAIR));
  }

  @Test
  void nonFiniteWgs84WktDegradesToTheMapViewerLinkOnly() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(NON_FINITE_WKT_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            // No island on the page, so the policy keeps the tile host and the library host out.
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // A valid JSON number that overflows to a non-finite double (1e999) degrades like any other
    // invalid geometry (ADR 0119 follow-up): the value keeps its 'View on map' link, no island
    // and no GeoJSON is emitted, so no Infinity can reach Leaflet — never a wrong map.
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("wkt=" + encoded(NON_FINITE_WKT))
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }

  @Test
  void aNonFiniteWktNeverBlocksAParseableWktValue() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(MIXED_NON_FINITE_WKT_AND_WKT_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    // Mixed resource: the non-finite WKT degrades to its own link but never blocks the valid WKT
    // point — exactly one value parses, so the outcome holds whatever order the values are
    // iterated in.
    assertThat(body)
        .contains("id=\"map\"")
        .contains("\"type\":\"Point\"")
        .contains("\"coordinates\":[1,2]")
        .contains("wkt=" + encoded(NON_FINITE_WKT))
        .contains("wkt=" + encoded(POINT));
  }

  @Test
  void mapIslandReMeasuresItsSizeWhenTheLayoutSettles() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("maps.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            // The layout-settle correction is inline script only; the island's policy carries the
            // stylesheet hosts since the 2026-12-24 marker-stylesheet/CSP amendment.
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String script = islandScriptOf(bodyOf(result));
    // Everything the island did before is still there, in the same order: the offline guard
    // first, then the map creation and the fit to the geometry.
    assertThat(script)
        .contains("typeof L === 'undefined'")
        .contains("L.map(container)")
        .contains("map.fitBounds(layer.getBounds(), { maxZoom: 16 })");
    assertThat(script.indexOf("typeof L === 'undefined'"))
        .isLessThan(script.indexOf("L.map(container)"));
    // The partial-tile-coverage follow-up of the feature 091 manual browser verification: the
    // script can run before the page layout settles, and Leaflet measures the container only
    // once, at creation — so the island re-measures whenever the container's size changes.
    // invalidateSize() adopts the settled size and keeps the centre and the zoom.
    assertThat(script)
        .containsPattern(
            Pattern.compile(
                "new ResizeObserver\\(function \\(\\) \\{\\s*map\\.invalidateSize\\(\\);\\s*\\}\\)\\.observe\\(container\\);"));
    assertThat(script.indexOf("L.map(container)"))
        .isLessThan(script.indexOf("new ResizeObserver("));
    // A browser without a ResizeObserver falls back to the window load event; pin that callback
    // too.
    assertThat(script)
        .containsPattern(
            Pattern.compile(
                "window\\.addEventListener\\('load', function \\(\\) \\{\\s*map\\.invalidateSize\\(\\);\\s*\\}\\);"));
  }

  @Test
  void pagesWithoutTheMapIslandGainNoLayoutSettleCorrection() throws Exception {
    // No geometry, a degraded geometry and a tenant with the interactive map disabled render
    // no island — and not one byte of the layout-settle correction either.
    List<String[]> scenarios =
        List.of(
            new String[] {NO_GEOMETRY_DOCUMENT, "maps.example.org"},
            new String[] {MALFORMED_DOCUMENT, "maps.example.org"},
            new String[] {DOCUMENT, "plain.example.org"});
    for (String[] scenario : scenarios) {
      MvcResult result =
          mockMvc
              .perform(get(scenario[0]).with(serverName(scenario[1])).header("Accept", "text/html"))
              .andExpect(status().isOk())
              .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
              .andReturn();
      assertThat(bodyOf(result))
          .as("GET %s on %s", scenario[0], scenario[1])
          .doesNotContain("id=\"map\"")
          .doesNotContain("invalidateSize")
          .doesNotContain("ResizeObserver");
    }
  }
}
