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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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
 * Feature 096, phase 1 (ADR 0124 decision 6; review finding N-4): the editor island under a
 * **path-prefix tenant**. The island script URL is {@code tenant.base()} plus the pinned path — the
 * same absolute-URL form as the hydra context of {@code DocumentEndpointHandler} — and {@link
 * TenantFilter} strips the tenant's {@code matchPathPrefix} before route matching, so a tenant
 * served under a prefix references the prefixed script URL and the existing static route serves the
 * script under that prefix. These tests pin both halves: the URL the page references and the actual
 * serving of the script (and its licence notice) through the island route under the prefix, next to
 * a host-matched tenant that keeps its unprefixed URL.
 */
@SpringBootTest(
    classes = EditorIslandPathPrefixIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class EditorIslandPathPrefixIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String PREFIX = "/prefix";
  private static final String PREFIXED_BASE = BASE + PREFIX;
  private static final String ISLAND_PATH = "/editor-island/1.0.1/sparql-editor-island.js";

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
      // A host-matched tenant, as in EditorIslandIntegrationTest.
      TenantConfiguration example =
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
      // The same domain served under a path prefix: the reverse proxy forwards /prefix/… and
      // TenantFilter strips the prefix before route matching, while the tenant's base carries it.
      TenantConfiguration prefix =
          new TenantConfiguration(
              "prefix",
              URI.create(PREFIXED_BASE),
              "data.example.org",
              PREFIX,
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
      return new WebAdapterConfiguration(List.of(example, prefix), List.of());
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

  private String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  @Test
  void pathPrefixTenantReferencesThePrefixedIslandScriptUrl() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(PREFIX + "/sparql").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(
                header().string("Content-Security-Policy", "default-src 'self'; script-src 'self'"))
            .andReturn();
    assertThat(bodyOf(result))
        .contains("src=\"" + PREFIXED_BASE + ISLAND_PATH + "\"")
        .doesNotContain("src=\"" + BASE + ISLAND_PATH + "\"");
  }

  @Test
  void pathPrefixTenantResultsPageKeepsThePrefixedIslandScriptUrl() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(PREFIX + "/sparql")
                    .with(serverName("data.example.org"))
                    .param("query", "SELECT ?s WHERE { ?s ?p ?o }")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(result)).contains("src=\"" + PREFIXED_BASE + ISLAND_PATH + "\"");
  }

  @Test
  void pathPrefixTenantServesTheIslandScriptAndNoticeThroughTheStaticRoute() throws Exception {
    mockMvc
        .perform(get(PREFIX + ISLAND_PATH).with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/javascript"))
        .andExpect(header().string("Cache-Control", "public, max-age=31536000, immutable"));
    MvcResult script =
        mockMvc.perform(get(PREFIX + ISLAND_PATH).with(serverName("data.example.org"))).andReturn();
    assertThat(bodyOf(script)).contains("editor-island-host");

    MvcResult notice =
        mockMvc
            .perform(
                get(PREFIX + "/editor-island/1.0.1/NOTICE.txt")
                    .with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(notice)).contains("MIT").contains("CodeMirror");
  }

  @Test
  void hostMatchedTenantKeepsItsUnprefixedScriptUrlAndRoute() throws Exception {
    MvcResult page =
        mockMvc
            .perform(get("/sparql").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(page))
        .contains("src=\"" + BASE + ISLAND_PATH + "\"")
        .doesNotContain(PREFIXED_BASE + ISLAND_PATH);

    mockMvc
        .perform(get(ISLAND_PATH).with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/javascript"));
  }
}
