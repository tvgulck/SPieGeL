package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
 * Feature 052 (FR-HTML-08, ADR 0025, phase 3): a tenant that enables {@code query-editor} serves
 * the federated query editor at {@code /editor} — an HTML page with a SPARQL query textarea and a
 * results area, the pinned Comunica browser build URL and the tenant's source list (its {@code
 * sparql} endpoint URLs) serialized as JSON. A tenant that does not enable it gets no route and
 * answers 404, exactly as before feature 052. The client-side federation itself is verified
 * manually in a browser; these tests are server-side only.
 */
@SpringBootTest(
    classes = QueryEditorIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class QueryEditorIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String FEDERATED_BASE = "https://federated.example.org";
  private static final String CUSTOM_BASE = "https://custom.example.org";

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
      // A tenant that configures no query-editor: the editor is disabled.
      TenantConfiguration plain =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              null,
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
              null);
      // A tenant that enables the editor with the pinned default Comunica version.
      TenantConfiguration federated =
          new TenantConfiguration(
              "federated",
              URI.create(FEDERATED_BASE),
              "federated.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Federated domain", null, null, null, null, null, null, null),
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
              new TenantConfiguration.QueryEditor(true, null));
      // A tenant that enables the editor with its own pinned Comunica version.
      TenantConfiguration custom =
          new TenantConfiguration(
              "custom",
              URI.create(CUSTOM_BASE),
              "custom.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              null,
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
              new TenantConfiguration.QueryEditor(true, "4.1.0"));
      return new WebAdapterConfiguration(List.of(plain, federated, custom), List.of(), false);
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port = (userContext, query, timeout, maxResults) -> QueryResult.select(List.of());
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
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
    be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        throw new be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException(
            spResource);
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
  void disabledTenantAnswers404OnTheEditorPath() throws Exception {
    mockMvc
        .perform(get("/editor").with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isNotFound());
  }

  @Test
  void enabledTenantServesTheEditorPageWithThePinnedCommunicaUrlAndTheSourceList()
      throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/editor").with(serverName("federated.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        // the editor markup: a SPARQL query textarea and a results area
        .contains("<textarea id=\"query\"")
        .contains("id=\"results\"")
        // the pinned Comunica browser build, at the default pin of feature 052
        .contains(
            "https://rdf.js.org/comunica-browser/versions/v5.2.0/engines/query-sparql-rdfjs/comunica-browser.js")
        // the tenant's source list, serialized as JSON for the client script
        .contains("{\"type\":\"sparql\",\"value\":\"" + FEDERATED_BASE + "/sparql\"}");
    assertThat(result.getResponse().getHeader("Content-Security-Policy")).contains("rdf.js.org");
  }

  @Test
  void enabledTenantWithItsOwnPinServesThatCommunicaVersion() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/editor").with(serverName("custom.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains(
            "https://rdf.js.org/comunica-browser/versions/v4.1.0/engines/query-sparql-rdfjs/comunica-browser.js")
        .contains("{\"type\":\"sparql\",\"value\":\"" + CUSTOM_BASE + "/sparql\"}");
  }

  @Test
  void editorPageAnswersHeadWithTheSameHeadersAndAnEmptyBody() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head("/editor")
                    .with(serverName("federated.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).isEmpty();
    assertThat(result.getResponse().getHeader("Content-Length")).isNotNull();
  }
}
