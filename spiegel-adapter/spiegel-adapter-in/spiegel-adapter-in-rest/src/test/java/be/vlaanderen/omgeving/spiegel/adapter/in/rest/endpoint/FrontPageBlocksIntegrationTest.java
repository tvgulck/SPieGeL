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
 * Feature 015 (FR-HTML-09): the front page shows the tenant's discovered content blocks — each a
 * configured query run at the public access level on the tenant's data source, bounded by its limit
 * and cached for the boot. Entries link to their subject, labelled by {@code ?label} chosen by the
 * tenant's language priority; empty blocks are not shown; a failed block shows a note while the
 * other blocks still render.
 */
@SpringBootTest(
    classes = FrontPageBlocksIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class FrontPageBlocksIntegrationTest {

  private static final String BASE = "https://data.example.org";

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
                  new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain", null, null, null, null, null, null, null),
              "store",
              Map.of(),
              List.of("nl", "en"),
              List.of(),
              List.of(
                  new TenantConfiguration.Block(
                      "Catalogues", "SELECT ?s ?label WHERE { ?s a ?t }", 100),
                  new TenantConfiguration.Block("Empty block", "SELECT ?s WHERE { ?s a ?t2 }", 100),
                  new TenantConfiguration.Block("Broken block", "SELECT FAIL", 100)),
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
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            if (query.contains("FAIL")) {
              throw new RuntimeException("store exploded");
            }
            if (query.contains("?t2")) {
              return QueryResult.select(List.of());
            }
            SimpleRDF rdf = new SimpleRDF();
            Map<String, RDFTerm> rowEn = new LinkedHashMap<>();
            rowEn.put("s", rdf.createIRI(BASE + "/id/catalogus/1"));
            rowEn.put("label", rdf.createLiteral("Catalogue one", "en"));
            Map<String, RDFTerm> rowNl = new LinkedHashMap<>();
            rowNl.put("s", rdf.createIRI(BASE + "/id/catalogus/1"));
            rowNl.put("label", rdf.createLiteral("Catalogus een", "nl"));
            Map<String, RDFTerm> row2 = new LinkedHashMap<>();
            row2.put("s", rdf.createIRI(BASE + "/id/catalogus/2"));
            return QueryResult.select(List.of(rowNl, rowEn, row2));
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

  @Test
  void frontPageShowsDiscoveredBlocksWithLabelLinks() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The block is shown, entries link to their subject; the nl label wins by language priority.
    assertThat(body).contains("Catalogues");
    assertThat(body).contains("href=\"" + BASE + "/id/catalogus/1\"").contains("Catalogus een");
    // A subject without a label is shown by its URI.
    assertThat(body).contains("href=\"" + BASE + "/id/catalogus/2\"");
  }

  @Test
  void emptyBlocksAreNotShown() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).doesNotContain("Empty block");
  }

  @Test
  void aFailedBlockShowsANoteAndTheOtherBlocksStillRender() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Feature 084 (ADR 0112): the default language nl renders the Dutch note on purpose; the
    // English word is asserted absent too, so the pin cannot pass vacuously.
    assertThat(body)
        .contains("Broken block")
        .contains("Kon niet worden geladen.")
        .doesNotContain("Could not be loaded");
    assertThat(body).contains("Catalogues");
  }

  @Test
  void frontPageAsRdfIsStillTheDatasetDescription() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("void:Dataset");
  }
}
