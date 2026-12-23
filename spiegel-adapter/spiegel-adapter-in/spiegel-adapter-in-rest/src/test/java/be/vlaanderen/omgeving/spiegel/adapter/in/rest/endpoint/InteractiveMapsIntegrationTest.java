package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.List;
import java.util.Map;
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
 * Feature 053 (FR-HTML-06, phase 1): when the tenant enables the interactive map, the HTML document
 * page of a resource that carries a geometry value shows an interactive map island next to the
 * 'View on map' link of feature 032 — the geometry embedded as GeoJSON derived from the WKT
 * literal, the pinned map library loaded from its configurable URL, and the tile host and library
 * host added to the page's Content-Security-Policy. A resource without a geometry gets nothing; a
 * disabled tenant and an unsupported WKT form keep the page exactly as feature 032 left it. The
 * page stays fully readable without JavaScript (NFR-UI-04): the geometry text and the link remain.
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
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String POLYGON_DOCUMENT = "/doc/organisatie/43";
  private static final String NO_GEOMETRY_DOCUMENT = "/doc/organisatie/7";
  private static final String LINESTRING_DOCUMENT = "/doc/organisatie/99";
  private static final String POINT = "POINT(1 2)";
  private static final String POLYGON = "POLYGON((1 2, 3 4, 5 6, 1 2))";
  private static final String LINESTRING = "LINESTRING(1 2, 3 4)";
  private static final String TEMPLATE = "https://viewer.example.org/map?uri={uri}&wkt={wkt}";
  private static final String TILE_HOST = "https://tile.openstreetmap.org";
  private static final String LIBRARY_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js";

  /** The policy of every page that carries no map island, exactly as before feature 053. */
  private static final String PLAIN_CSP =
      "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'";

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
                  TEMPLATE, List.of("ex:geometry"), TILE_HOST, null, true),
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
                  TEMPLATE, List.of("ex:geometry"), TILE_HOST, null, false),
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      return new WebAdapterConfiguration(List.of(maps, plain), List.of());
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
          case "99" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 99"));
            // A wktLiteral LINESTRING: a geometry, but a WKT form phase 1 does not support.
            graph.add(root, asWkt, rdf.createLiteral(LINESTRING, wktLiteral));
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

  @Test
  void pointGeometryGetsTheMapIslandWithTheEmbeddedGeoJsonAndTheCspHosts() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("maps.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(
                header()
                    .string(
                        "Content-Security-Policy",
                        "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
                            + " img-src 'self' "
                            + TILE_HOST))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The island sits next to the map viewer link, which remains: an addition, not a replacement.
    assertThat(body)
        .contains("View on map")
        .contains(POINT)
        .contains("id=\"map\"")
        .contains("class=\"map-island\"")
        .contains("data-tiles=\"" + TILE_HOST + "/{z}/{x}/{y}.png\"")
        .contains("id=\"map-geojson\"")
        .contains("\"type\":\"FeatureCollection\"")
        .contains("\"id\":\"" + BASE + "/id/organisatie/42\"")
        .contains("\"type\":\"Point\"")
        .contains("\"coordinates\":[1,2]")
        .contains(LIBRARY_URL);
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
    String body = result.getResponse().getContentAsString();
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
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("Organisatie 7")
        .doesNotContain("View on map")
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
                get(LINESTRING_DOCUMENT)
                    .with(serverName("maps.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            // No island on the page, so the policy keeps the tile host and the library host out.
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The geometry value still carries the server-written link of feature 032, and nothing more.
    assertThat(body)
        .contains("View on map")
        .contains("wkt=LINESTRING%281+2%2C+3+4%29")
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
    String body = result.getResponse().getContentAsString();
    // The map viewer link of feature 032 still renders; the island, the GeoJSON and the CSP hosts
    // do not, even though the tenant configures a tile host.
    assertThat(body)
        .contains("View on map")
        .contains(POINT)
        .doesNotContain("id=\"map\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL);
  }
}
