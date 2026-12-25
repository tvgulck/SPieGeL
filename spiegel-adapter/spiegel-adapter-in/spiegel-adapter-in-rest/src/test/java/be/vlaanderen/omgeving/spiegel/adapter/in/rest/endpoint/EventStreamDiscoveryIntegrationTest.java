package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import java.io.StringReader;
import java.net.URI;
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
 * Feature 029 (FR-ES-01 discovery part, FR-META-01, ADR 0023): the tenant's configured event
 * streams and dumps are published in the dataset description at {@code /.well-known/void}, each as
 * a {@code dcat:DataService} with its name as {@code dct:title}, its URL as {@code
 * dcat:endpointURL} and, when given, its media type as {@code dcat:mediaType}, linked from the
 * dataset via {@code dcat:accessService} alongside the SPARQL endpoint service — in every
 * negotiated format, HTML included. Without configuration the description is unchanged.
 */
@SpringBootTest(
    classes = EventStreamDiscoveryIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class EventStreamDiscoveryIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String PLAIN_BASE = "https://plain.example.org";
  private static final String STREAM = "https://streams.example.org/feed";
  private static final String DUMP = "https://downloads.example.org/dump.nt";
  private static final String SPARQL = "https://sparql.example.org/sparql";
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
                  null,
                  null,
                  null,
                  null,
                  URI.create(SPARQL),
                  List.of(
                      new TenantConfiguration.DatasetMetadata.AccessPoint(
                          "Event stream", URI.create(STREAM), "application/ld+json"),
                      new TenantConfiguration.DatasetMetadata.AccessPoint(
                          "Dump", URI.create(DUMP), null))),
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
      TenantConfiguration plain =
          new TenantConfiguration(
              "plain",
              URI.create(PLAIN_BASE),
              "plain.example.org",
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
                  "Plain domain", null, null, null, null, null, null, null),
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
      return new WebAdapterConfiguration(List.of(example, plain), List.of());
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

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  @Test
  void datasetDescriptionListsTheConfiguredAccessPointsAsDataServices() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("dcat:DataService").contains("dcat:accessService");
    Model model = ModelFactory.createDefaultModel();
    model.read(new StringReader(body), null, "TURTLE");
    Resource dataset = model.createResource(BASE + VOID);
    // The event stream: a dcat:DataService linked via dcat:accessService, with its name, URL and
    // media type.
    Resource stream = model.createResource(STREAM);
    assertThat(model.contains(dataset, DCAT.accessService, stream)).isTrue();
    assertThat(model.contains(stream, RDF.type, DCAT.DataService)).isTrue();
    assertThat(model.contains(stream, DCTerms.title, model.createLiteral("Event stream"))).isTrue();
    assertThat(model.contains(stream, DCAT.endpointURL, stream)).isTrue();
    assertThat(model.contains(stream, DCAT.mediaType, model.createLiteral("application/ld+json")))
        .isTrue();
    // The dump: the same, without a media type.
    Resource dump = model.createResource(DUMP);
    assertThat(model.contains(dataset, DCAT.accessService, dump)).isTrue();
    assertThat(model.contains(dump, RDF.type, DCAT.DataService)).isTrue();
    assertThat(model.contains(dump, DCTerms.title, model.createLiteral("Dump"))).isTrue();
    assertThat(model.contains(dump, DCAT.endpointURL, dump)).isTrue();
    assertThat(model.contains(dump, DCAT.mediaType, (org.apache.jena.rdf.model.RDFNode) null))
        .isFalse();
    // The existing SPARQL endpoint service is still there, alongside the new access points.
    assertThat(body).contains(SPARQL).contains("SPARQL endpoint");
  }

  @Test
  void htmlDatasetDescriptionShowsTheAccessPoints() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(VOID).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Event stream").contains(STREAM);
    assertThat(body).contains("Dump").contains(DUMP);
  }

  @Test
  void withoutConfigurationTheDescriptionIsUnchanged() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(VOID).with(serverName("plain.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Plain domain").contains("dcat:Dataset");
    assertThat(body)
        .doesNotContain("DataService")
        .doesNotContain("accessService")
        .doesNotContain("endpointURL")
        .doesNotContain(STREAM)
        .doesNotContain(DUMP);
  }
}
