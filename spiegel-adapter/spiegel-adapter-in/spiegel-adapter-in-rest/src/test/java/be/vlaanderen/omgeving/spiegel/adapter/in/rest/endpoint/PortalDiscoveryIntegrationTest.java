package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.RDFTerm;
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
 * Feature 026 (FR-HTML-08 phase 2): the portal discovers domains from the umbrella tenant's own
 * catalogue. The tenant's {@code portal-source} selects the source: {@code configuration} (feature
 * 019), {@code catalogue} (the domains found by the {@code portal-query} on the default data
 * source, once per boot at the public access level, bounded and cached) or {@code both} (merged by
 * URI). A failing catalogue query falls back to the configured tenants with a note on the page.
 */
@SpringBootTest(
    classes = PortalDiscoveryIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class PortalDiscoveryIntegrationTest {

  private static final String DISCOVERED = "https://data.discovered.example.org/";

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
              portalTenant(
                  "both",
                  "https://both.example.org",
                  "both.example.org",
                  "store",
                  TenantConfiguration.PORTAL_SOURCE_BOTH),
              portalTenant(
                  "cat",
                  "https://cat.example.org",
                  "cat.example.org",
                  "store",
                  TenantConfiguration.PORTAL_SOURCE_CATALOGUE),
              portalTenant(
                  "fail",
                  "https://fail.example.org",
                  "fail.example.org",
                  "broken",
                  TenantConfiguration.PORTAL_SOURCE_BOTH),
              domainTenant()),
          List.of());
    }

    private static TenantConfiguration portalTenant(
        String id, String base, String host, String dataSource, String portalSource) {
      return new TenantConfiguration(
          id,
          URI.create(base),
          host,
          null,
          List.of(
              new EndpointConfiguration(
                  EndpointConfiguration.Kind.PORTAL, "/portal", null, 0, null)),
          null,
          List.of(),
          List.of(),
          TenantConfiguration.DEFAULT_PAGE_SIZE,
          Map.of(),
          new TenantConfiguration.DatasetMetadata(
              "Portal " + id, "Portal description", null, null, null, null, null, null),
          dataSource,
          Map.of(),
          List.of("nl"),
          List.of(),
          List.of(),
          List.of(),
          portalSource,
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

    private static TenantConfiguration domainTenant() {
      return new TenantConfiguration(
          "imjv",
          URI.create("https://data.imjv.example.org"),
          "data.imjv.example.org",
          null,
          List.of(),
          null,
          List.of(),
          List.of(),
          TenantConfiguration.DEFAULT_PAGE_SIZE,
          Map.of(),
          new TenantConfiguration.DatasetMetadata(
              "IMJV domain", "Air data", null, null, null, null, null, null),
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

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort store =
          (userContext, query, timeout, maxResults) -> {
            SimpleRDF rdf = new SimpleRDF();
            Map<String, RDFTerm> row = new LinkedHashMap<>();
            row.put("s", rdf.createIRI(DISCOVERED));
            row.put("title", rdf.createLiteral("Discovered domain", "nl"));
            row.put("description", rdf.createLiteral("Found in the catalogue", "nl"));
            return QueryResult.select(List.of(row));
          };
      QueryPort broken =
          (userContext, query, timeout, maxResults) -> {
            throw new RuntimeException("store down");
          };
      return Map.of(
          "store", new DataSourceBinding(store, Duration.ofSeconds(10), 1000),
          "broken", new DataSourceBinding(broken, Duration.ofSeconds(10), 1000));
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
  void portalWithSourceBothListsConfiguredAndDiscoveredDomains() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("both.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The configured tenants…
    assertThat(body).contains("IMJV domain").contains("href=\"https://data.imjv.example.org/\"");
    // …and the domain discovered from the catalogue.
    assertThat(body).contains("Discovered domain").contains("href=\"" + DISCOVERED + "\"");
    assertThat(body).contains("Found in the catalogue");
    assertThat(body).doesNotContain("could not be loaded");
  }

  @Test
  void portalWithSourceCatalogueListsOnlyDiscoveredDomains() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("cat.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Discovered domain").contains("href=\"" + DISCOVERED + "\"");
    assertThat(body).doesNotContain("IMJV domain");
  }

  @Test
  void portalWithAFailingCatalogueFallsBackToConfiguredTenantsWithANote() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("fail.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Feature 084 (ADR 0112): the default language nl renders the Dutch note on purpose; the
    // English words are asserted absent too, so the pin cannot pass vacuously.
    assertThat(body)
        .contains("IMJV domain")
        .contains("kon niet worden geladen")
        .doesNotContain("could not be loaded");
    assertThat(body).doesNotContain("Discovered domain");
  }

  @Test
  void portalRdfIncludesTheDiscoveredDomains() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/portal").with(serverName("both.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("dcat:Catalog").contains(DISCOVERED).contains("Discovered domain");
  }
}
