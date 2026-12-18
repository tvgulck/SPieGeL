package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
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
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Integration tests for the errors of feature 001 story 4 (FR-4): every error is answered as {@code
 * application/problem+json} with a stable type under {@code https://w3id.org/spiegel/problem/}, a
 * title, the status and {@code instance} as a {@code urn:uuid:} request identifier, whatever format
 * the client asked for (AC-4.1); a data source error gives {@code 502 source-error} (AC-4.2) and a
 * time-out {@code 504 source-timeout} (AC-4.3), both with {@code Cache-Control: no-store} (AC-4.5)
 * and without the data source's message in the body; a method other than {@code GET} or {@code
 * HEAD} gives {@code 405 method-not-allowed} with {@code Allow: GET, HEAD} (AC-4.6); and any other
 * unexpected failure gives {@code 500 internal-error} with a generic title, no stack trace and
 * {@code Cache-Control: no-store} (AC-4.8). The stub use case fails per local id: {@code
 * source-error} throws a {@link SourceException}, {@code source-timeout} a {@link
 * SourceTimeoutException}, {@code boom} an unexpected {@link RuntimeException}, {@code 42} returns
 * a small graph and anything else is unknown.
 */
@SpringBootTest(
    classes = Story4ErrorHandlingTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class Story4ErrorHandlingTest {

  private static final String BASE = "https://data.example.org";
  private static final String PROBLEM_BASE = "https://w3id.org/spiegel/problem/";
  private static final String DOCUMENT = "/doc/organisatie/";

  /** The message of the data source's error, which must never appear in a response body. */
  private static final String SOURCE_MESSAGE =
      "Fuseki answered 500: connection refused at 10.0.0.8";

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
    ContentNegotiationProblemHandler.class,
    ProblemDetailAdvice.class,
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
    DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        return switch (spResource.localid()) {
          case "42" -> {
            SimpleRDF rdf = new SimpleRDF();
            Graph graph = rdf.createGraph();
            graph.add(
                rdf.createIRI(resourceUri),
                rdf.createIRI("http://example.org/p"),
                rdf.createLiteral("value"));
            yield graph;
          }
          case "source-error" ->
              throw new SourceException(
                  SOURCE_MESSAGE, new RuntimeException("nested store failure"));
          case "source-timeout" ->
              throw new SourceTimeoutException(
                  "The store did not answer within 10 seconds", new RuntimeException("timed out"));
          case "boom" ->
              throw new RuntimeException(
                  "Cannot use query SELECT * WHERE { ?s ?p ?o } for endpoint /doc/{concept}/{id}");
          default -> throw new ResourceNotFoundException(spResource);
        };
      };
    }
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /** Asserts that {@code instance} is a {@code urn:uuid:} URI with a valid UUID (AC-4.1). */
  private static void assertUuidInstance(String body) {
    String instance = body.replaceAll("(?s).*\"instance\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    assertThat(instance).as("instance of %s", body).startsWith("urn:uuid:");
    assertThat(UUID.fromString(instance.substring("urn:uuid:".length())))
        .as("instance %s is a valid UUID", instance)
        .isNotNull();
  }

  @Test
  void errorBodyIsProblemJsonWithTypeTitleStatusAndUuidInstance() throws Exception {
    // AC-4.1: whatever format the client asked for, the error body is application/problem+json with
    // a stable type, title, status and a urn:uuid instance.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "999").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "not-found"))
            .andExpect(jsonPath("$.title").value("Not Found"))
            .andExpect(jsonPath("$.status").value(404))
            .andReturn();
    assertUuidInstance(result.getResponse().getContentAsString());
  }

  @Test
  void postToADocumentEndpointGives405MethodNotAllowedWithAllowHeader() throws Exception {
    // AC-4.6: a POST (or PUT) is answered with 405, problem type method-not-allowed and Allow.
    for (var request : List.of(post(DOCUMENT + "42"), put(DOCUMENT + "42"))) {
      MvcResult result =
          mockMvc
              .perform(request.with(serverName("data.example.org")).accept("text/turtle"))
              .andExpect(status().isMethodNotAllowed())
              .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
              .andExpect(header().string(HttpHeaders.ALLOW, "GET, HEAD"))
              .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "method-not-allowed"))
              .andExpect(jsonPath("$.title").value("Method Not Allowed"))
              .andExpect(jsonPath("$.status").value(405))
              .andReturn();
      assertUuidInstance(result.getResponse().getContentAsString());
    }
  }

  @Test
  void sourceExceptionGives502SourceErrorWithoutLeakingTheSourceMessage() throws Exception {
    // AC-4.2, AC-4.5: the data source's error gives 502 source-error with Cache-Control: no-store;
    // the body contains neither the data source's message nor any query text.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "source-error")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isBadGateway())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "source-error"))
            .andExpect(jsonPath("$.title").value("Bad Gateway"))
            .andExpect(jsonPath("$.status").value(502))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).doesNotContain(SOURCE_MESSAGE).doesNotContain("nested store failure");
    assertUuidInstance(body);
  }

  @Test
  void sourceTimeoutExceptionGives504SourceTimeoutWithNoStore() throws Exception {
    // AC-4.3, AC-4.5: a data source that does not answer within the time-out gives 504
    // source-timeout with Cache-Control: no-store.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "source-timeout")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isGatewayTimeout())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "source-timeout"))
            .andExpect(jsonPath("$.title").value("Gateway Timeout"))
            .andExpect(jsonPath("$.status").value(504))
            .andReturn();
    assertUuidInstance(result.getResponse().getContentAsString());
  }

  @Test
  void unexpectedExceptionGives500InternalErrorWithGenericTitleAndNoStackTrace() throws Exception {
    // AC-4.8: any other unexpected failure gives 500 internal-error, a generic title, no detail, no
    // stack trace and Cache-Control: no-store.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "boom").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "internal-error"))
            .andExpect(jsonPath("$.title").value("Internal Server Error"))
            .andExpect(jsonPath("$.status").value(500))
            .andExpect(jsonPath("$.detail").doesNotExist())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .doesNotContain("Cannot use query")
        .doesNotContain("SELECT")
        .doesNotContain("RuntimeException")
        .doesNotContain("at be.vlaanderen");
    assertUuidInstance(body);
  }
}
