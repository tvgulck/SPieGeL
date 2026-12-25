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
 * Feature 006, fase-1 meta/ops: the tenant's licence as a {@code Link rel="license"} header on
 * every response and in the footer of every HTML page (FR-META-02), and the dataset description at
 * {@code /.well-known/void} (FR-META-01) in every negotiated format, HTML included, with a weak
 * ETag.
 */
@SpringBootTest(
    classes = MetaOpsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class MetaOpsIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String LICENCE = "https://www.vlaanderen.be/open-data-licentie-vlaanderen";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String VOID = "/.well-known/void";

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
              java.util.Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  "An example dataset",
                  URI.create("https://example.org/publisher"),
                  URI.create(LICENCE),
                  null,
                  null,
                  URI.create("https://sparql.example.org/sparql"),
                  null),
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
  void everyTenantResponseCarriesTheLicenceLinkHeader() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String links = result.getResponse().getHeaderValues("Link").toString();
    assertThat(links).contains("<" + LICENCE + ">; rel=\"license\"");
    assertThat(links).contains("rel=\"alternate\"");
  }

  @Test
  void htmlPageShowsTheLicenceInTheFooter() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains(LICENCE);
  }

  @Test
  void htmlErrorPageShowsTheLicenceInTheFooter() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/doc/organisatie/999").with(serverName("data.example.org")))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains(LICENCE);
  }

  @Test
  void datasetDescriptionIsServedAsTurtle() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andExpect(header().string("ETag", org.hamcrest.Matchers.startsWith("W/\"")))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("void:Dataset").contains("dcat:Dataset");
    assertThat(body).contains("Example domain").contains(LICENCE);
    assertThat(body).contains("https://example.org/publisher");
    assertThat(body).contains("https://data.example.org/");
    assertThat(body).contains("https://sparql.example.org/sparql");
    // The well-known URI itself has alternates for every format.
    assertThat(result.getResponse().getHeaderValues("Link").toString())
        .contains(".ttl")
        .contains(".html");
  }

  @Test
  void datasetDescriptionIsHtmlByDefaultForBrowsers() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Example domain").contains(LICENCE);
  }

  @Test
  void datasetDescriptionHasABookmarkableSuffixUrl() throws Exception {
    mockMvc
        .perform(get(VOID + ".jsonld").with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/ld+json"));
  }

  @Test
  void datasetDescriptionSupportsRevalidation() throws Exception {
    MvcResult first =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String etag = first.getResponse().getHeader("ETag");
    mockMvc
        .perform(
            get(VOID)
                .with(serverName("data.example.org"))
                .accept("text/turtle")
                .header("If-None-Match", etag))
        .andExpect(status().isNotModified());
  }

  @Test
  void theDatasetDescriptionAndTheErrorPageCarryTheirStructuralAccessibility() throws Exception {
    // Feature 089 (ADR 0117, decision 1/2; AC-1.3, AC-4.1/AC-4.2): the dataset description now
    // negotiates its page language and carries Content-Language, and the shared jsoup assertions
    // run inside the existing MockMvc tests on both it and the HTML error page.
    MvcResult dataset =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    HtmlStructureAsserts.assertAccessiblePage(dataset);
    HtmlStructureAsserts.assertTableStructure(dataset);

    MvcResult error =
        mockMvc
            .perform(
                get("/doc/organisatie/999")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    HtmlStructureAsserts.assertAccessiblePage(error);
  }

  @Test
  void theDatasetDescriptionNegotiatesItsPageLanguage() throws Exception {
    // Feature 089 (ADR 0117, decision 2; AC-1.3): the dataset description negotiates its page
    // language instead of hardcoding "nl". The default renders the Dutch words with
    // Content-Language nl; ?lang=en renders the base-bundle English words with Content-Language
    // en — the footer licence label tells the two apart ("Licentie:" versus "Licence:").
    MvcResult dutch =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    assertThat(dutch.getResponse().getContentAsString())
        .contains("lang=\"nl\"")
        .contains("Licentie:");

    MvcResult english =
        mockMvc
            .perform(
                get(VOID)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .param("lang", "en"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "en"))
            .andReturn();
    assertThat(english.getResponse().getContentAsString())
        .contains("lang=\"en\"")
        .contains("Licence:")
        .doesNotContain("Licentie:");
  }
}
