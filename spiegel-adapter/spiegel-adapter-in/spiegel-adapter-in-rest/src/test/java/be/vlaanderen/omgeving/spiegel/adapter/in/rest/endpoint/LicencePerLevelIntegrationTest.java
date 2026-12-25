package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceLinkFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 092 (FR-META-02, ADR 0120): a caller at a level with a licence-per-level override sees
 * that licence — exactly one license Link header and the HTML footer — while public callers and
 * levels without an override keep the tenant default, and the default-facing dataset description
 * keeps the default for every caller.
 */
@SpringBootTest(
    classes = LicencePerLevelIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class LicencePerLevelIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String LICENCE_DEFAULT = "https://example.org/licence-default";
  private static final String LICENCE_INTERNAL = "https://example.org/licence-internal";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String DOCUMENT_2 = "/doc/organisatie/43";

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
      TenantConfiguration nodefault =
          new TenantConfiguration(
              "nodefault",
              URI.create(BASE),
              "nodefault.example.org",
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
      return new WebAdapterConfiguration(List.of(example, nodefault), List.of());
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
        graph.add(
            rdf.createIRI(BASE + "/id/organisatie/42"),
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

  private static RequestPostProcessor internal() {
    return jwt().jwt(j -> j.subject("jane").claim("roles", List.of("beheerder")));
  }

  private static List<String> licenceLinks(MvcResult result) {
    return result.getResponse().getHeaders("Link").stream()
        .filter(v -> v.contains("rel=\"license\""))
        .toList();
  }

  @Test
  void publicCallerGetsTheDefaultLicence() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT_2).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void internalCallerGetsTheOverrideExactlyOnce() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertThat(result.getResponse().getHeader("Cache-Control"))
        .isEqualTo("private, max-age=0, must-revalidate");
    assertThat(result.getResponse().getHeader("X-Robots-Tag")).isEqualTo("noindex");
  }

  @Test
  void internalCallerSeesTheOverrideInTheHtmlFooter() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/html")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains(LICENCE_INTERNAL);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void aLevelWithoutOverrideFallsBackToTheDefault() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT_2)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(
                        jwt()
                            .jwt(j -> j.subject("jan").claim("roles", List.of("domeinbeheerder")))))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void entityTagsDifferPerLevel() throws Exception {
    MvcResult anonymous =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
            .andReturn();
    MvcResult internal =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andReturn();
    assertThat(internal.getResponse().getHeader("ETag"))
        .isNotNull()
        .isNotEqualTo(anonymous.getResponse().getHeader("ETag"));
  }

  @Test
  void tenantWithoutDefaultGivesPublicNoHeaderAndInternalTheOverride() throws Exception {
    MvcResult anonymous =
        mockMvc
            .perform(
                get(DOCUMENT_2).with(serverName("nodefault.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(anonymous)).isEmpty();

    MvcResult internal =
        mockMvc
            .perform(
                get(DOCUMENT_2)
                    .with(serverName("nodefault.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(internal))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void theDatasetDescriptionKeepsTheDefaultForEveryCaller() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(result.getResponse().getContentAsString()).contains(LICENCE_DEFAULT);
  }
}
