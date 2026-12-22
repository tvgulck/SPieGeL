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
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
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
 * Feature 005 (ADR 0027): HTML is one more format of a description, rendered on the server from the
 * same cached graph: {@code Accept: text/html} or no {@code Accept} at all gives the HTML page, the
 * {@code .html} suffix is its bookmarkable URL, the {@code Link} alternates include it, and errors
 * render as an HTML page for browsers while RDF clients keep problem+json.
 */
@SpringBootTest(
    classes = HtmlRenderingIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class HtmlRenderingIntegrationTest {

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
                      "{base}/id/{concept}/{id}")));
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
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(BASE + "/id/organisatie/42");
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        IRI linked = rdf.createIRI(BASE + "/id/organisatie/7");
        graph.add(resource, label, rdf.createLiteral("Organisatie 42", "nl"));
        graph.add(resource, rdf.createIRI("http://example.org/p"), rdf.createLiteral("value"));
        graph.add(resource, rdf.createIRI("http://example.org/link"), linked);
        graph.add(linked, label, rdf.createLiteral("Organisatie 7"));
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
  void htmlIsServedForHtmlAccept() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(
                header()
                    .string(
                        "Content-Security-Policy",
                        "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Organisatie 42");
    assertThat(body).contains("value");
    assertThat(body).contains(BASE + "/id/organisatie/7");
    // The HTML page is one more alternate, after the five RDF formats.
    assertThat(result.getResponse().getHeaderValues("Link").toString()).contains(".html");
  }

  @Test
  void htmlIsTheDefaultFormatWithoutAcceptHeader() throws Exception {
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
  }

  @Test
  void htmlSuffixIsTheBookmarkableUrl() throws Exception {
    mockMvc
        .perform(get(DOCUMENT + ".html").with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
  }

  @Test
  void rdfFormatsStillWinForRdfClients() throws Exception {
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/turtle"));
  }

  @Test
  void notFoundIsAnHtmlPageForBrowsersAndProblemJsonForRdfClients() throws Exception {
    MvcResult html =
        mockMvc
            .perform(get("/doc/organisatie/999").with(serverName("data.example.org")))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    assertThat(html.getResponse().getContentAsString()).contains("Not Found");
    mockMvc
        .perform(
            get("/doc/organisatie/999").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
  }
}
