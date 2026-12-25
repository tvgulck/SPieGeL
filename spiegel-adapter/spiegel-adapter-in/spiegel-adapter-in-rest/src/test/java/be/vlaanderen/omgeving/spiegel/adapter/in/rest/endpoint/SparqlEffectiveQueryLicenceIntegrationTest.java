package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceLinkFilter;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 092 effective-query classification (ADR 0120, decision 5): the default-facing
 * determination of a {@code /sparql} request reads the same effective query the handler executes —
 * the body of a direct {@code application/sparql-query} POST, otherwise the {@code query} parameter
 * — and treats a {@code null} or blank effective query as the default-facing service description. A
 * non-blank direct POST body is a query result and carries the caller's resolved licence; a blank
 * direct body and a blank {@code query} parameter stay default-facing with the tenant default; a
 * tenant without a {@code licence-per-level} map is unchanged. The direct POST body is cached as a
 * request attribute, so the licence filter reads it before the handler without consuming it.
 */
@SpringBootTest(
    classes = SparqlEffectiveQueryLicenceIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class SparqlEffectiveQueryLicenceIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String SPARQL = "/sparql";
  private static final String LICENCE_DEFAULT = "https://example.org/licence-default";
  private static final String LICENCE_INTERNAL = "https://example.org/licence-internal";
  private static final String ASK = "ASK { ?s ?p ?o }";

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    AuthenticationFilter.class,
    LicenceLinkFilter.class,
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
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  null,
                  null,
                  URI.create(LICENCE_DEFAULT),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"),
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
              Map.of("INTERNAL", URI.create(LICENCE_INTERNAL)));
      // A tenant without a licence-per-level map: every caller resolves to the default.
      TenantConfiguration nomap =
          new TenantConfiguration(
              "nomap",
              URI.create(BASE),
              "nomap.example.org",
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
                  "Example domain",
                  null,
                  null,
                  URI.create(LICENCE_DEFAULT),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"),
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
              Map.of());
      return new WebAdapterConfiguration(List.of(example, nomap), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            if (query.contains("ASK")) {
              return QueryResult.ask(true);
            }
            throw new IllegalArgumentException("unexpected query: " + query);
          };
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

  private static RequestPostProcessor internal() {
    return jwt().jwt(j -> j.subject("jane").claim("roles", List.of("beheerder")));
  }

  private static List<String> licenceLinks(MvcResult result) {
    return result.getResponse().getHeaders("Link").stream()
        .filter(v -> v.contains("rel=\"license\""))
        .toList();
  }

  @Test
  void directPostWithQueryRunsAndResolvesTheLevelLicence() throws Exception {
    // The licence filter reads the direct POST body before the handler; the query still executes,
    // so the body was cached, not consumed.
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content(ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentType()).startsWith("application/sparql-results+json");
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void directPostWithBlankBodyStaysDefaultFacing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content("  \n")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Default-facing output is unchanged: the answer is the service description and its model
    // keeps the tenant default licence; the caller's level licence is not resolved onto the
    // response. (The licence Link header of this handler-composed response is the explicitly
    // deferred footer/Link question, not this classification fix.)
    assertThat(body).contains("sd:Service").contains(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).noneMatch(link -> link.contains(LICENCE_INTERNAL));
  }

  @Test
  void blankQueryParameterStaysDefaultFacing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", "  ")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Default-facing output is unchanged: the answer is the service description and its model
    // keeps the tenant default licence; the caller's level licence is not resolved onto the
    // response. (The licence Link header of this handler-composed response is the explicitly
    // deferred footer/Link question, not this classification fix.)
    assertThat(body).contains("sd:Service").contains(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).noneMatch(link -> link.contains(LICENCE_INTERNAL));
  }

  @Test
  void noQueryStaysDefaultFacing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Default-facing output is unchanged: the answer is the service description and its model
    // keeps the tenant default licence; the caller's level licence is not resolved onto the
    // response. (The licence Link header of this handler-composed response is the explicitly
    // deferred footer/Link question, not this classification fix.)
    assertThat(body).contains("sd:Service").contains(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).noneMatch(link -> link.contains(LICENCE_INTERNAL));
  }

  @Test
  void getWithQueryResolvesTheLevelLicence() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void formEncodedPostWithQueryResolvesTheLevelLicence() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("query", ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void publicCallerKeepsTheDefaultOnADirectPost() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .contentType("application/sparql-query")
                    .content(ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void tenantWithoutOverrideMapIsUnchangedOnADirectPost() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("nomap.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content(ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }
}
