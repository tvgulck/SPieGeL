package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 011 (FR-URI-08/10/11): a recorded move answers {@code 301} to the new resource's document
 * URL, a recorded removal answers {@code 410} with a tombstone in the negotiated format — or {@code
 * 404} for a non-public caller, so the removal is not disclosed (FR-URI-06).
 */
@SpringBootTest(
    classes = MovedAndRemovedIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class MovedAndRemovedIntegrationTest {

  private static final String BASE = "https://data.example.org";

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    AuthenticationFilter.class,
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
              null,
              "store",
              Map.of("beheerder", "INTERNAL"),
              List.of("nl", "en"),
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
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        String uri = BASE + "/id/organisatie/" + spResource.localid();
        switch (spResource.localid()) {
          case "moved" -> throw new MovedException(BASE + "/id/organisatie/new");
          case "removed" -> throw new RemovedException("2026-12-18");
          default ->
              graph.add(
                  rdf.createIRI(uri),
                  rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
                  rdf.createLiteral("Organisatie " + spResource.localid(), "nl"));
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
  void aMovedResourceAnswers301ToTheNewDocumentUrl() throws Exception {
    mockMvc
        .perform(
            get("/doc/organisatie/moved")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isMovedPermanently())
        .andExpect(header().string("Location", BASE + "/doc/organisatie/new"));
  }

  @Test
  void aRemovedResourceAnswers410WithATombstone() throws Exception {
    var result =
        mockMvc
            .perform(
                get("/doc/organisatie/removed")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isGone())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    org.assertj.core.api.Assertions.assertThat(result.getResponse().getContentAsString())
        .contains(RemovedException.REMOVED_PREDICATE)
        .contains("2026-12-18");
  }

  @Test
  void aRemovedResourceAnswers410HtmlForBrowsers() throws Exception {
    mockMvc
        .perform(get("/doc/organisatie/removed").with(serverName("data.example.org")))
        .andExpect(status().isGone())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
  }

  @Test
  void aRemovedResourceIsA404ForANonPublicCaller() throws Exception {
    mockMvc
        .perform(
            get("/doc/organisatie/removed")
                .with(serverName("data.example.org"))
                .accept("text/turtle")
                .with(jwt().jwt(j -> j.subject("jane").claim("roles", List.of("beheerder")))))
        .andExpect(status().isNotFound());
  }

  @Test
  void anOrdinaryResourceStillAnswers200() throws Exception {
    mockMvc
        .perform(
            get("/doc/organisatie/42").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk());
  }
}
