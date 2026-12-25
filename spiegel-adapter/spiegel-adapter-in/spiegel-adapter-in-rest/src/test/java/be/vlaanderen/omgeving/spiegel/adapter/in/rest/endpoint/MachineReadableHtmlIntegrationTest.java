package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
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
import java.time.Duration;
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
 * Feature 017 (FR-HTML-04): every HTML page carries its data in machine-readable form — the subject
 * IRI in the markup ({@code about}), a {@code <link rel="alternate">} per RDF representation, and
 * the description embedded as JSON-LD in a {@code <script type="application/ld+json">} block.
 */
@SpringBootTest(
    classes = MachineReadableHtmlIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class MachineReadableHtmlIntegrationTest {

  private static final String BASE = "https://data.example.org";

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
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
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
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain", null, null, null, null, null, null, null),
              "store",
              Map.of(),
              List.of("nl"),
              List.of(),
              List.of(),
              List.of(),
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
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      return Map.of(
          "store",
          new DataSourceBinding(
              (userContext, query, timeout, maxResults) ->
                  be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult.select(List.of()),
              Duration.ofSeconds(10),
              1000));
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
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(BASE + "/id/organisatie/42");
        graph.add(
            resource,
            rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
            rdf.createLiteral("Organisatie 42", "nl"));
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
  void documentPageCarriesSubjectAlternatesAndJsonLd() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/42").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(
                header()
                    .string(
                        "Content-Security-Policy",
                        "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The subject IRI is in the markup.
    assertThat(body).contains("about=\"" + BASE + "/id/organisatie/42\"");
    // Alternate links to the RDF representations.
    assertThat(body)
        .contains("rel=\"alternate\"")
        .contains("href=\"" + BASE + "/doc/organisatie/42.ttl\"")
        .contains("type=\"text/turtle\"")
        .contains("href=\"" + BASE + "/doc/organisatie/42.jsonld\"");
    // The description is embedded as JSON-LD.
    assertThat(body)
        .contains("<script type=\"application/ld+json\">")
        .contains(BASE + "/id/organisatie/42")
        .contains("Organisatie 42");
  }

  @Test
  void frontPageCarriesTheDatasetDescriptionAsJsonLd() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("<script type=\"application/ld+json\">").contains("Example domain");
    assertThat(body).contains("rel=\"alternate\"").contains("href=\"" + BASE + "/.ttl\"");
  }

  @Test
  void datasetDescriptionPageCarriesJsonLd() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("<script type=\"application/ld+json\">")
        .contains(BASE + "/.well-known/void");
  }
}
