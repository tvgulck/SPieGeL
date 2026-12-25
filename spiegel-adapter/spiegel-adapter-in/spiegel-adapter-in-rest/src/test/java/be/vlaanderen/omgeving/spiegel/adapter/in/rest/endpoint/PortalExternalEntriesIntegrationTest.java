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
import java.io.StringReader;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.DCAT;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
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
 * Feature 033 (FR-HTML-08): domains published by other services — not tenants of this deployment —
 * are added to the portal as configured entries (the tenant's {@code portalEntries}), each with a
 * name, an optional description and the url of its front page. They are listed on the portal page
 * and in its {@code dcat:Catalog} next to the configured tenants, in every source mode, merged by
 * URI: an entry whose url is already listed does not double that domain.
 */
@SpringBootTest(
    classes = PortalExternalEntriesIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class PortalExternalEntriesIntegrationTest {

  private static final String UMBRELLA = "https://data.example.org";
  private static final String DOMAIN = "https://data.imjv.example.org";
  private static final String EXTERNAL = "https://records.example.org";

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
      TenantConfiguration umbrella =
          tenant(
              "algemeen",
              UMBRELLA,
              "data.example.org",
              "Umbrella portal",
              "All domains",
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.PORTAL, "/portal", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              new TenantConfiguration.PortalEntries(
                  List.of(
                      new TenantConfiguration.PortalEntry(
                          "Record page domain",
                          "Records published by another service",
                          URI.create(EXTERNAL + "/")),
                      new TenantConfiguration.PortalEntry(
                          "IMJV mirror",
                          "Duplicate of the imjv tenant",
                          URI.create(DOMAIN + "/")))));
      TenantConfiguration imjv =
          tenant(
              "imjv",
              DOMAIN,
              "data.imjv.example.org",
              "IMJV domain",
              "Air data",
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              TenantConfiguration.PortalEntries.EMPTY);
      return new WebAdapterConfiguration(List.of(umbrella, imjv), List.of());
    }

    private static TenantConfiguration tenant(
        String id,
        String base,
        String host,
        String title,
        String description,
        List<EndpointConfiguration> endpoints,
        TenantConfiguration.PortalEntries portalEntries) {
      return new TenantConfiguration(
          id,
          URI.create(base),
          host,
          null,
          endpoints,
          null,
          List.of(),
          List.of(),
          TenantConfiguration.DEFAULT_PAGE_SIZE,
          Map.of(),
          new TenantConfiguration.DatasetMetadata(
              title, description, null, null, null, null, null, null),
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
          portalEntries,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null);
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      return Map.of(
          "store",
          new DataSourceBinding(
              (userContext, query, timeout, maxResults) ->
                  be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult.select(List.of()),
              Duration.ofSeconds(10),
              1000));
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

  private static Model parseTurtle(String body) {
    Model model = ModelFactory.createDefaultModel();
    model.read(new StringReader(body), null, "TURTLE");
    return model;
  }

  private static int occurrences(String text, String token) {
    int count = 0;
    for (int at = text.indexOf(token); at >= 0; at = text.indexOf(token, at + 1)) {
      count++;
    }
    return count;
  }

  @Test
  void portalListsExternalEntriesAlongsideTheTenantsAsHtml() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("Umbrella portal")
        .contains("IMJV domain")
        .contains("Record page domain")
        .contains("href=\"" + EXTERNAL + "/\"")
        .contains("Records published by another service");
  }

  @Test
  void portalAsRdfListsExternalEntriesInTheCatalog() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("dcat:Catalog");
    Model model = parseTurtle(body);
    Resource catalog = model.createResource(UMBRELLA + "/portal");
    Resource external = model.createResource(EXTERNAL + "/");
    assertThat(model.contains(catalog, DCAT.dataset, external)).isTrue();
    assertThat(model.contains(external, RDF.type, DCAT.Dataset)).isTrue();
    assertThat(external.getProperty(DCTerms.title).getString()).isEqualTo("Record page domain");
    assertThat(external.getProperty(DCTerms.description).getString())
        .isEqualTo("Records published by another service");
    assertThat(model.contains(external, DCAT.landingPage, external)).isTrue();
  }

  @Test
  void duplicateUriOfAConfiguredTenantIsNotDoubled() throws Exception {
    MvcResult html =
        mockMvc
            .perform(get("/portal").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    String body = html.getResponse().getContentAsString();
    // The configured tenant wins: one link to its front page, and the entry's own name is not
    // listed.
    assertThat(occurrences(body, "href=\"" + DOMAIN + "/\"")).isEqualTo(1);
    assertThat(body).doesNotContain("IMJV mirror");

    MvcResult turtle =
        mockMvc
            .perform(get("/portal").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    Model model = parseTurtle(turtle.getResponse().getContentAsString());
    Resource catalog = model.createResource(UMBRELLA + "/portal");
    Resource imjv = model.createResource(DOMAIN + "/");
    // Three domains in total (umbrella, imjv, external), the imjv URI linked once, with the
    // tenant's own title.
    assertThat(model.listSubjectsWithProperty(RDF.type, DCAT.Dataset).toList()).hasSize(3);
    assertThat(model.listStatements(catalog, DCAT.dataset, imjv).toList()).hasSize(1);
    assertThat(imjv.getProperty(DCTerms.title).getString()).isEqualTo("IMJV domain");
  }
}
