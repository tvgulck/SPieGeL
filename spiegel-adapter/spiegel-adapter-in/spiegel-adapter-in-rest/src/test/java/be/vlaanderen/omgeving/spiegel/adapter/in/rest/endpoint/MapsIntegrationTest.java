package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
 * Feature 032 (FR-HTML-07, phase 1): a literal value that is a geometry — its predicate is one of
 * the tenant's {@code geometry-predicates}, or its datatype is the GeoSPARQL {@code wktLiteral} —
 * gets a 'View on map' link next to its text on the HTML page, written on the server from the
 * tenant's {@code viewer-url-template} ({@code {uri}} = the subject URI, {@code {wkt}} = the
 * URL-encoded literal), so the map shows without JavaScript. A tenant without a template keeps its
 * pages exactly as they were: the geometry value still renders as text, without a link.
 */
@SpringBootTest(
    classes = MapsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class MapsIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String PLAIN_BASE = "https://plain.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String WKT = "POINT(1 2)";
  private static final String PLAIN_WKT = "POINT(3 4)";
  private static final String TEMPLATE = "https://viewer.example.org/map?uri={uri}&wkt={wkt}";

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
      // One tenant with a map viewer template and a geometry predicate, one without any map
      // settings; both declare the same prefixes.
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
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
                  TEMPLATE, List.of("ex:geometry"), null, null, false, null),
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
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      return new WebAdapterConfiguration(List.of(example, plain), List.of());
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
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        // The root URI is rebuilt from the resource's parts, so both tenants' bases match.
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI root = rdf.createIRI(rootUri);
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        IRI asWkt = rdf.createIRI("http://www.opengis.net/ont/geosparql#asWKT");
        IRI wktLiteral = rdf.createIRI("http://www.opengis.net/ont/geosparql#wktLiteral");
        IRI geometry = rdf.createIRI("http://example.org/geometry");
        IRI plain = rdf.createIRI("http://example.org/p");
        graph.add(root, label, rdf.createLiteral("Organisatie 42"));
        // A wktLiteral value: a geometry whatever its predicate (geo:asWKT is not configured).
        graph.add(root, asWkt, rdf.createLiteral(WKT, wktLiteral));
        // A plain literal of the configured geometry predicate ex:geometry.
        graph.add(root, geometry, rdf.createLiteral(PLAIN_WKT));
        // An ordinary literal: never a geometry.
        graph.add(root, plain, rdf.createLiteral("value"));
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

  /**
   * The body of a response as text, decoded as UTF-8: the HTML answers are written as UTF-8 bytes
   * while the content type carries no charset parameter, so the mock response's default {@code
   * getContentAsString()} would decode them as ISO-8859-1 — the pattern feature 074 introduced and
   * feature 078 (ADR 0106) follows for its Dutch assertions.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  @Test
  void wktLiteralValueShowsTheMapLinkWithTheEncodedWkt() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    // The {uri} placeholder is the subject URI as-is, the {wkt} placeholder the URL-encoded
    // literal; Thymeleaf escapes the '&' of the query string as '&amp;' in the href. The link text
    // is the interface text of the page language: feature 078 (ADR 0106) ships the nl bundle, so
    // the default language renders "Bekijk op kaart" on purpose instead of "View on map".
    assertThat(body)
        .contains("Bekijk op kaart")
        .contains("uri=" + BASE + "/id/organisatie/42")
        .contains("wkt=POINT%281+2%29");
  }

  @Test
  void configuredGeometryPredicateWithAPlainLiteralAlsoShowsTheMapLink() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("wkt=POINT%283+4%29");
    // Exactly the two geometry values carry the link: not the label, not the ordinary literal.
    assertThat(body.split("Bekijk op kaart", -1)).hasSize(3);
  }

  @Test
  void withoutATemplateNoMapLinkIsShownAndThePageIsUnchanged() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("plain.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    // The geometry values still render as text, exactly as before, but without a map link — neither
    // the Dutch word of the default language (feature 078, ADR 0106) nor the base bundle's.
    assertThat(body)
        .contains(WKT)
        .contains(PLAIN_WKT)
        .doesNotContain("Bekijk op kaart")
        .doesNotContain("View on map");
  }
}
