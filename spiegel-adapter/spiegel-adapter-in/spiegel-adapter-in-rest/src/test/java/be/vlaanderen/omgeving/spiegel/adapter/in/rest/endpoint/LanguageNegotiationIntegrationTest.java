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
 * Feature 012 (FR-HTML-12/10, request flow step 7a): the HTML page language comes from {@code
 * ?lang=}, then {@code Accept-Language}, then the tenant's default; labels on the page follow the
 * tenant's language priority. Every HTML response carries {@code Content-Language}, a header-
 * negotiated one also {@code Vary: Accept-Language}. The language never touches the cache key or
 * the RDF responses.
 */
@SpringBootTest(
    classes = LanguageNegotiationIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class LanguageNegotiationIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";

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
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        var resource = rdf.createIRI(BASE + "/id/organisatie/42");
        var label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        graph.add(resource, label, rdf.createLiteral("Organisatie 42", "nl"));
        graph.add(resource, label, rdf.createLiteral("Organisation 42", "en"));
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
  void tenantDefaultLanguageIsUsedWithoutHints() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Organisatie 42").contains("lang=\"nl\"");
  }

  @Test
  void langParameterChoosesThePageLanguage() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT + "?lang=en").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "en"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Organisation 42").contains("lang=\"en\"");
    // A parameter is part of the URL: no Vary for the header.
    assertThat(result.getResponse().getHeaderValues("Vary").toString())
        .doesNotContain("Accept-Language");
  }

  @Test
  void acceptLanguageHeaderChoosesThePageLanguage() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept-Language", "en-GB,en;q=0.9,nl;q=0.1"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "en"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("Organisation 42");
    assertThat(result.getResponse().getHeaderValues("Vary").toString()).contains("Accept-Language");
  }

  @Test
  void rdfResponsesHaveNoContentLanguage() throws Exception {
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Content-Language"));
  }

  @Test
  void theNegotiatedPageDeclaresItsLanguageStructurally() throws Exception {
    // Feature 089 (ADR 0117, decision 1; AC-4.1/AC-4.2): the shared jsoup assertions run inside the
    // existing MockMvc tests. In every negotiated language the <html lang> attribute equals the
    // Content-Language header, the skip link is the first focusable element with an existing
    // target, and the property table carries a caption and scoped row headers.
    for (String url : new String[] {DOCUMENT, DOCUMENT + "?lang=en"}) {
      MvcResult result =
          mockMvc
              .perform(get(url).with(serverName("data.example.org")).header("Accept", "text/html"))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith("text/html"))
              .andReturn();
      HtmlStructureAsserts.assertAccessiblePage(result);
      HtmlStructureAsserts.assertTableStructure(result);
    }
  }
}
