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
import java.nio.charset.StandardCharsets;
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
 * Feature 053 amendment (2026-12-24, marker-stylesheet/CSP phase): the island page loads the map
 * library's stylesheet from the tenant's pinned, configurable {@code map-settings.stylesheet-url}
 * (default {@code https://unpkg.com/leaflet@1.9.4/dist/leaflet.css}, the same pinned-https
 * validation as {@code library-url}). The page carries a {@code <link rel="stylesheet">} in its
 * head — only when it carries the island — and the stylesheet host joins the
 * Content-Security-Policy in {@code style-src} and in {@code img-src} (Leaflet resolves its marker
 * images relative to the CSS URL), next to the library host in {@code script-src} and the tile host
 * in {@code img-src}. Every page without an island — no geometry, a degraded geometry, a disabled
 * tenant — gains no link and no policy change.
 */
@SpringBootTest(
    classes = MapStylesheetIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class MapStylesheetIntegrationTest {

  private static final String BASE = "https://css.example.org";
  private static final String CUSTOM_BASE = "https://custom.example.org";
  private static final String PLAIN_BASE = "https://plain.example.org";
  private static final String CUSTOM_PLAIN_BASE = "https://customplain.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String NO_GEOMETRY_DOCUMENT = "/doc/organisatie/7";
  private static final String MALFORMED_DOCUMENT = "/doc/organisatie/97";
  private static final String POINT = "POINT(1 2)";
  private static final String MALFORMED = "POINT(1 2";
  private static final String TEMPLATE = "https://viewer.example.org/map?uri={uri}&wkt={wkt}";
  private static final String TILE_HOST = "https://tile.openstreetmap.org";
  private static final String LIBRARY_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js";
  private static final String STYLESHEET_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.css";
  private static final String CUSTOM_STYLESHEET_URL =
      "https://cdn.example.org/leaflet@1.9.4/dist/leaflet.css";

  /** The policy of every page that carries no map island, exactly as before this phase. */
  private static final String PLAIN_CSP =
      "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'";

  /** The policy of an island page with the default pinned stylesheet URL. */
  private static final String ISLAND_CSP =
      "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
          + " style-src 'self' https://unpkg.com;"
          + " img-src 'self' "
          + TILE_HOST
          + " https://unpkg.com";

  /** The policy of an island page with a custom stylesheet host. */
  private static final String CUSTOM_ISLAND_CSP =
      "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
          + " style-src 'self' https://cdn.example.org;"
          + " img-src 'self' "
          + TILE_HOST
          + " https://cdn.example.org";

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
      // Four tenants: the interactive map with the default stylesheet URL (omitted), the same
      // with a custom stylesheet URL, the same map settings with the interactive map disabled,
      // and a disabled tenant that still configures a custom stylesheet URL.
      TenantConfiguration css = tenant("css", BASE, "css.example.org", null, true);
      TenantConfiguration custom =
          tenant("custom", CUSTOM_BASE, "custom.example.org", CUSTOM_STYLESHEET_URL, true);
      TenantConfiguration plain = tenant("plain", PLAIN_BASE, "plain.example.org", null, false);
      TenantConfiguration customPlain =
          tenant(
              "customplain",
              CUSTOM_PLAIN_BASE,
              "customplain.example.org",
              CUSTOM_STYLESHEET_URL,
              false);
      return new WebAdapterConfiguration(List.of(css, custom, plain, customPlain), List.of());
    }

    private static TenantConfiguration tenant(
        String id, String base, String host, String stylesheetUrl, boolean interactive) {
      return new TenantConfiguration(
          id,
          URI.create(base),
          host,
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
              TEMPLATE, List.of("ex:geometry"), TILE_HOST, null, interactive, stylesheetUrl),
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
        // The root URI is rebuilt from the resource's parts, so every tenant's base matches.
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
            graph.add(root, asWkt, rdf.createLiteral(POINT, wktLiteral));
          }
          case "97" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 97"));
            // Malformed WKT: degrades to the map viewer link only, so no island and no stylesheet.
            graph.add(root, asWkt, rdf.createLiteral(MALFORMED, wktLiteral));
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

  /** The body of a response as text, decoded as UTF-8 (see InteractiveMapsIntegrationTest). */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  @Test
  void anIslandPageCarriesTheDefaultStylesheetLinkInItsHead() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("css.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The stylesheet link sits in the head, before </head>, with the pinned default URL.
    int head = body.indexOf("</head>");
    int link = body.indexOf("<link rel=\"stylesheet\" href=\"" + STYLESHEET_URL + "\">");
    assertThat(link).as("the stylesheet link in the head").isGreaterThanOrEqualTo(0);
    assertThat(link).isLessThan(head);
    // The island itself is unchanged: the library script and the GeoJSON block are still there.
    assertThat(body).contains("id=\"map\"").contains(LIBRARY_URL).contains("id=\"map-geojson\"");
  }

  @Test
  void anIslandPageWithACustomStylesheetUrlCarriesTheCustomLinkAndCspHosts() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("custom.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", CUSTOM_ISLAND_CSP))
            .andReturn();
    String body = bodyOf(result);
    int head = body.indexOf("</head>");
    int link = body.indexOf("<link rel=\"stylesheet\" href=\"" + CUSTOM_STYLESHEET_URL + "\">");
    assertThat(link).as("the custom stylesheet link in the head").isGreaterThanOrEqualTo(0);
    assertThat(link).isLessThan(head);
    // The default stylesheet URL does not appear: the configured URL replaces it.
    assertThat(body).doesNotContain(STYLESHEET_URL);
  }

  @Test
  void aPageWithoutGeometryGainsNoStylesheetLinkAndNoCspChange() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(NO_GEOMETRY_DOCUMENT)
                    .with(serverName("css.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    assertThat(bodyOf(result))
        .doesNotContain("rel=\"stylesheet\"")
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("style-src")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain("id=\"map\"");
  }

  @Test
  void aDegradedGeometryGainsNoStylesheetLinkAndNoCspChange() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(MALFORMED_DOCUMENT)
                    .with(serverName("css.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    // The geometry value keeps its map viewer link; the island and the stylesheet stay out.
    assertThat(bodyOf(result))
        .contains("Bekijk op kaart")
        .doesNotContain("rel=\"stylesheet\"")
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("style-src")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain("id=\"map\"");
  }

  @Test
  void aDisabledInteractiveMapGainsNoStylesheetLinkAndNoCspChange() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("plain.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    assertThat(bodyOf(result))
        .contains("Bekijk op kaart")
        .doesNotContain("rel=\"stylesheet\"")
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("style-src")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain("id=\"map\"");
  }

  @Test
  void aDisabledTenantWithACustomStylesheetUrlGainsNothingEither() throws Exception {
    // A tenant that configures a custom stylesheet URL but does not enable the interactive map
    // changes nothing: no island, so no stylesheet link and no CSP hosts, even on a geometry page.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("customplain.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    assertThat(bodyOf(result))
        .contains("Bekijk op kaart")
        .doesNotContain("rel=\"stylesheet\"")
        .doesNotContain(CUSTOM_STYLESHEET_URL)
        .doesNotContain("style-src")
        .doesNotContain("id=\"map\"");
  }
}
