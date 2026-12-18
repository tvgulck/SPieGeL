package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebConfig;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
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
 * Integration tests for the {@code document} endpoints (feature 001, story 2): a {@code GET} on a
 * document endpoint returns the resource description of the filled-in resource URI template as RDF,
 * enriched with the {@code foaf:primaryTopic} and {@code foaf:page} links; a resource that the use
 * case does not know gives a {@code 404} problem response.
 */
@SpringBootTest(
    classes = DocumentEndpointIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class DocumentEndpointIntegrationTest {

  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

  /** The last {@link SpResource} the stub use case was called with. */
  private static final AtomicReference<SpResource> captured = new AtomicReference<>();

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
    WebConfig.class
  })
  static class TestApp {

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create("https://data.example.org"),
              "data.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.REDIRECT,
                      "/id/{concept}/{id}",
                      "/doc/{concept}/{id}",
                      303,
                      null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/emissie/{id}",
                      null,
                      0,
                      "https://other.example/emissie/{id}#id")));
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    /** Stub that captures the requested resource and describes only local id {@code 42}. */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        captured.set(spResource);
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(resourceUri),
            rdf.createIRI("http://example.org/p"),
            rdf.createLiteral("value"));
        return graph;
      };
    }
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  @Test
  void returnsTheResourceDescriptionAsTurtle() throws Exception {
    // AC-2.1: GET /doc/organisatie/42 with Accept: text/turtle gives 200 and the description graph.
    String body =
        mockMvc
            .perform(
                get("/doc/organisatie/42")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(body)
        .contains("<https://data.example.org/id/organisatie/42>")
        .contains("<http://example.org/p>")
        .contains("\"value\"");
  }

  @Test
  void addsPrimaryTopicAndPageLinksBetweenDocumentAndResource() throws Exception {
    // AC-2.5, FR-URI-07: the document is foaf:primaryTopic of the resource and the resource is a
    // foaf:page of the document.
    String body =
        mockMvc
            .perform(
                get("/doc/organisatie/42")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(body)
        .contains("<https://data.example.org/doc/organisatie/42>")
        .contains("<https://data.example.org/id/organisatie/42>")
        .containsPattern("foaf:primaryTopic|http://xmlns\\.com/foaf/0\\.1/primaryTopic")
        .containsPattern("foaf:page|http://xmlns\\.com/foaf/0\\.1/page");
  }

  @Test
  void returnsNotFoundProblemWhenTheResourceIsUnknown() throws Exception {
    // AC-2.6: the use case throws ResourceNotFoundException, answered as a 404 problem.
    mockMvc
        .perform(
            get("/doc/organisatie/999").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
  }

  @Test
  void splitsTheResourceUriIntoNamespacePadAndLocalid() throws Exception {
    // AC-2.9: the template https://other.example/emissie/{id}#id splits into namespace
    // https://other.example, pad /emissie and local id 5#id.
    mockMvc
        .perform(get("/doc/emissie/5").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isNotFound());
    SpResource spResource = captured.get();
    assertThat(spResource.namespace()).isEqualTo("https://other.example");
    assertThat(spResource.pad()).isEqualTo("/emissie");
    assertThat(spResource.localid()).isEqualTo("5#id");
  }
}
