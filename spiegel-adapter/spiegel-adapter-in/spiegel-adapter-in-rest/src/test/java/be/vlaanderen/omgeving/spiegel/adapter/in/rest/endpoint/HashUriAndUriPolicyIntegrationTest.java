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
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import java.net.URI;
import java.util.List;
import java.util.Map;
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
 * Feature 009 (FR-URI-03/04/05, FR-URI-12 phase 2): the URI policy is configuration — an {@code ns}
 * document endpoint with {@code describes: document-and-fragments} passes the mode to the SPARQL
 * side (which then adds the fragment query, see {@code ConfigDrivenQueryCatalogTest}), a Skolem
 * {@code genid} endpoint dereferences like any document, and an ELI redirect answers {@code 303}
 * alongside the generic scheme.
 */
@SpringBootTest(
    classes = HashUriAndUriPolicyIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class HashUriAndUriPolicyIntegrationTest {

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

    static final AtomicReference<SpResource> LAST_RESOURCE = new AtomicReference<>();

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
                      "/ns/{concept}",
                      null,
                      0,
                      "{base}/ns/{concept}",
                      List.of(),
                      "default",
                      null,
                      null,
                      EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS,
                      null,
                      null,
                      null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/.well-known/genid/{id}",
                      null,
                      0,
                      "{base}/.well-known/genid/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.REDIRECT,
                      "/eli/{*path}",
                      "/doc/eli{path}",
                      303,
                      null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              null,
              "store",
              Map.of(),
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
        LAST_RESOURCE.set(spResource);
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(BASE + "/ns/co"),
            rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
            rdf.createLiteral("Co narizatie", "nl"));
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
  void nsDocumentCarriesTheDocumentAndFragmentsMode() throws Exception {
    mockMvc
        .perform(get("/ns/co").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/turtle"));
    assertThat(TestApp.LAST_RESOURCE.get().variables())
        .containsEntry("describes", "document-and-fragments");
  }

  @Test
  void skolemGenidIsDereferenceableLikeAnyResource() throws Exception {
    mockMvc
        .perform(
            get("/.well-known/genid/abc123")
                .with(serverName("data.example.org"))
                .accept("text/turtle"))
        .andExpect(status().isOk());
    assertThat(TestApp.LAST_RESOURCE.get().localid()).isEqualTo("abc123");
  }

  @Test
  void eliPathRedirectsToTheGenericDocScheme() throws Exception {
    mockMvc
        .perform(get("/eli/be/2024/01/01/123").with(serverName("data.example.org")))
        .andExpect(status().isSeeOther())
        .andExpect(header().string("Location", BASE + "/doc/eli/be/2024/01/01/123"));
  }
}
