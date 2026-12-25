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
 * Feature 016 (FR-HTML-15 derived structure, FR-META-01): the dataset description at {@code
 * /.well-known/void} carries the derived statistics — {@code void:triples} and the VoID class and
 * property partitions — queried once per boot at the public access level from the tenant's data
 * source. When the store fails, the description is served without them.
 */
@SpringBootTest(
    classes = DatasetStatisticsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class DatasetStatisticsIntegrationTest {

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
      TenantConfiguration example = tenant("example", BASE, "data.example.org", "store");
      TenantConfiguration broken =
          tenant("broken", "https://broken.example.org", "broken.example.org", "broken-store");
      return new WebAdapterConfiguration(List.of(example, broken), List.of());
    }

    private static TenantConfiguration tenant(
        String id, String base, String host, String dataSource) {
      return new TenantConfiguration(
          id,
          URI.create(base),
          host,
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
              "Example domain", null, null, null, null, null, null, null),
          dataSource,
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
      QueryPort brokenPort =
          (userContext, query, timeout, maxResults) -> {
            throw new RuntimeException("store down");
          };
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            SimpleRDF rdf = new SimpleRDF();
            if (query.contains("COUNT(*)")
                && !query.contains("?class")
                && !query.contains("?property")) {
              Map<String, RDFTerm> row = new LinkedHashMap<>();
              row.put("count", rdf.createLiteral("1234"));
              return QueryResult.select(List.of(row));
            }
            if (query.contains("?class")) {
              Map<String, RDFTerm> row = new LinkedHashMap<>();
              row.put("class", rdf.createIRI("https://data.example.org/ns/co#Organisatie"));
              row.put("count", rdf.createLiteral("42"));
              return QueryResult.select(List.of(row));
            }
            Map<String, RDFTerm> row = new LinkedHashMap<>();
            row.put("property", rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"));
            row.put("count", rdf.createLiteral("500"));
            return QueryResult.select(List.of(row));
          };
      return Map.of(
          "store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000),
          "broken-store", new DataSourceBinding(brokenPort, Duration.ofSeconds(10), 1000));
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
  void datasetDescriptionCarriesTheDerivedVoidStatistics() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("void:triples")
        .contains("1234")
        .contains("void:classPartition")
        .contains("void:ClassPartition")
        .contains("void:entities")
        .contains("42")
        .contains("https://data.example.org/ns/co#Organisatie")
        .contains("void:propertyPartition")
        .contains("void:PropertyPartition")
        .contains("http://www.w3.org/2000/01/rdf-schema#label")
        .contains("500");
  }

  @Test
  void datasetDescriptionWithoutAWorkingStoreOmitsTheStatistics() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("broken.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("void:Dataset").doesNotContain("void:classPartition");
  }
}
