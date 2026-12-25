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
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.io.StringReader;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Feature 025 (FR-META-01 version part, FR-HTML-16 lastmod, ADR 0052): the tenant's configured data
 * version and release date flow into the dataset description as {@code pav:version} and {@code
 * pav:createdOn} — at {@code /.well-known/void} and in the front page's RDF — into the {@code
 * lastmod} of every sitemap entry, and into the weak entity tag of the description, so a new data
 * version changes the tag. Without configuration nothing changes: no PAV triples, and the sitemap
 * falls back to the compute date.
 */
@SpringBootTest(
    classes = DataVersionIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class DataVersionIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String UNVERSIONED_BASE = "https://unversioned.example.org";
  private static final String VERSION = "2026.01";
  private static final LocalDate RELEASE_DATE = LocalDate.of(2026, 1, 15);
  private static final String VOID = "/.well-known/void";
  private static final String PAV = "http://purl.org/pav/";
  private static final String XSD = "http://www.w3.org/2001/XMLSchema#";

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
      return new WebAdapterConfiguration(
          List.of(
              tenant("example", BASE, "data.example.org", VERSION, RELEASE_DATE),
              tenant("unversioned", UNVERSIONED_BASE, "unversioned.example.org", null, null)),
          List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      // A store that is down: the derived statistics and the sitemap queries are skipped, which
      // keeps this test focused on the configured version.
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            throw new RuntimeException("store down");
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
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        throw new ResourceNotFoundException(spResource);
      };
    }
  }

  /** One tenant with a front page, a document endpoint and the given data version. */
  private static TenantConfiguration tenant(
      String id, String base, String host, String version, LocalDate releaseDate) {
    return new TenantConfiguration(
        id,
        URI.create(base),
        host,
        null,
        List.of(
            new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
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
            "Example domain", null, null, null, version, releaseDate, null, null),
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
        null,
        null,
        null);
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

  @Test
  void datasetDescriptionCarriesTheVersionAndItsReleaseDate() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("pav:version").contains("pav:createdOn");
    Model model = parseTurtle(body);
    Resource dataset = model.createResource(BASE + VOID);
    Literal version = dataset.getProperty(model.createProperty(PAV + "version")).getLiteral();
    assertThat(version.getLexicalForm()).isEqualTo(VERSION);
    Literal createdOn = dataset.getProperty(model.createProperty(PAV + "createdOn")).getLiteral();
    assertThat(createdOn.getLexicalForm()).isEqualTo("2026-01-15");
    assertThat(createdOn.getDatatypeURI()).isEqualTo(XSD + "date");
  }

  @Test
  void frontPageRdfCarriesTheVersionToo() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    Model model = parseTurtle(result.getResponse().getContentAsString());
    Resource dataset = model.createResource(BASE + VOID);
    assertThat(
            dataset
                .getProperty(model.createProperty(PAV + "version"))
                .getLiteral()
                .getLexicalForm())
        .isEqualTo(VERSION);
    assertThat(
            dataset
                .getProperty(model.createProperty(PAV + "createdOn"))
                .getLiteral()
                .getLexicalForm())
        .isEqualTo("2026-01-15");
  }

  @Test
  void sitemapLastmodIsTheConfiguredReleaseDate() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/sitemap.xml").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains("<loc>" + BASE + "/</loc>")
        .contains("<lastmod>2026-01-15</lastmod>");
  }

  @Test
  void withoutConfigurationNothingChanges() throws Exception {
    MvcResult description =
        mockMvc
            .perform(get(VOID).with(serverName("unversioned.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = description.getResponse().getContentAsString();
    assertThat(body)
        .contains("Example domain")
        .doesNotContain("pav:version")
        .doesNotContain("pav:createdOn")
        .doesNotContain(PAV);
    MvcResult sitemap =
        mockMvc
            .perform(get("/sitemap.xml").with(serverName("unversioned.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    // No release date configured: the sitemap falls back to the compute date.
    assertThat(sitemap.getResponse().getContentAsString())
        .contains("<lastmod>" + LocalDate.now() + "</lastmod>");
  }

  @Test
  void entityTagChangesWhenTheConfiguredVersionChanges() {
    String first = describe(tenant("example", BASE, "data.example.org", "2026.01", RELEASE_DATE));
    String second = describe(tenant("example", BASE, "data.example.org", "2026.02", RELEASE_DATE));
    String otherDate =
        describe(tenant("example", BASE, "data.example.org", "2026.01", LocalDate.of(2026, 2, 1)));
    String firstAgain =
        describe(tenant("example", BASE, "data.example.org", "2026.01", RELEASE_DATE));
    assertThat(first).isNotEqualTo(second);
    assertThat(first).isNotEqualTo(otherDate);
    // The same configuration gives the same tag, so revalidation still works.
    assertThat(firstAgain).isEqualTo(first);
  }

  /**
   * The weak entity tag the handler computes for one tenant, called directly so that two tenants
   * that differ only in their data version can be compared (over MockMvc they would also differ in
   * id and host, which are part of the tag too).
   */
  private static String describe(TenantConfiguration tenant) {
    DatasetDescriptionHandler handler =
        new DatasetDescriptionHandler(tenant, new SpringTemplateEngine());
    MockHttpServletRequest request = new MockHttpServletRequest("GET", VOID);
    request.addHeader(HttpHeaders.ACCEPT, "text/turtle");
    return handler.describe(request).getHeaders().getETag();
  }
}
