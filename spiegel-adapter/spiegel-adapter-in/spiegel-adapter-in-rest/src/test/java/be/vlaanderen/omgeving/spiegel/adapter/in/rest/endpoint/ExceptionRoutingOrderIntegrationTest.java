package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
 * Integration tests for the deterministic routing order of the exception advices (follow-up of the
 * unknown-document investigation, {@code GET /doc/organisatie/999} answering 500 instead of 404 in
 * the full boot). Spring resolves an exception across {@code @ControllerAdvice} beans in advice
 * order, not by exception specificity, so the unordered catch-all of {@link ProblemDetailAdvice}
 * shadows {@link ResourceNotFoundHandler} whenever the catch-all advice is registered first — which
 * is the proven component-scan order of the full boot. This slice therefore imports the advices in
 * exactly that order ({@link ProblemDetailAdvice} before {@link ResourceNotFoundHandler}); the
 * curated slices that import them the other way round mask the defect. The advices must carry an
 * explicit order that makes the routing deterministic: {@link ContentNegotiationProblemHandler}
 * first, the specific {@link ResourceNotFoundHandler} before the {@link ProblemDetailAdvice}
 * catch-all last.
 *
 * <p>The stub use case fails per local id: {@code source-error} throws a {@link SourceException},
 * {@code source-timeout} a {@link SourceTimeoutException}, {@code query-violation} a {@link
 * QueryPolicy.QueryViolation}, {@code boom} an unexpected {@link RuntimeException}, {@code 42}
 * returns a small graph and anything else is unknown. The preservation cases pin that the ordering
 * changes nothing for the other exception types: the unrelated 500, the source 502/504, the
 * query-policy 400, the route-level 405, the 406 with {@code Vary: Accept} and the HTML-vs-problem
 * negotiation all answer exactly as before.
 */
@SpringBootTest(
    classes = ExceptionRoutingOrderIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class ExceptionRoutingOrderIntegrationTest {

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
    // The proven full-boot component-scan discovery order of the three advices (alphabetical jar
    // entry order): ContentNegotiationProblemHandler, ProblemDetailAdvice, ResourceNotFoundHandler.
    // The catch-all is deliberately registered BEFORE the specific 404 handler: that is the order
    // the full boot resolves, and the ordering under test must win over it.
    ContentNegotiationProblemHandler.class,
    ProblemDetailAdvice.class,
    ResourceNotFoundHandler.class,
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
          case "query-violation" ->
              throw new QueryPolicy.QueryViolation(
                  "Only SELECT, ASK, CONSTRUCT and DESCRIBE queries are allowed.");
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
  void unknownDocumentGives404ProblemJsonWhateverTheAdviceRegistrationOrder() throws Exception {
    // The defect reproduction: with the catch-all advice registered before the specific 404
    // handler (the full-boot order), an unknown document must still answer 404 not-found, not the
    // catch-all's 500 internal-error. The response headers and body are captured in full.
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
    String body = result.getResponse().getContentAsString();
    assertUuidInstance(body);
    assertThat(result.getResponse().getHeaderNames())
        .as("captured response headers of the 404")
        .contains(HttpHeaders.CONTENT_TYPE);
    assertThat(body).as("captured 404 body").contains(PROBLEM_BASE + "not-found");
  }

  @Test
  void unknownDocumentGives404HtmlErrorPageForABrowserNavigation() throws Exception {
    // The exact shape the browser received as a 500 on 2026-12-24: an HTML-preferring navigation
    // to an unknown document must answer the 404 HTML error page, not the catch-all's HTML 500
    // page. The response headers and body are captured in full.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "999")
                    .with(serverName("data.example.org"))
                    .accept("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).as("captured 404 HTML body").contains("404 Not Found").contains("urn:uuid:");
    assertThat(result.getResponse().getHeader(HttpHeaders.CONTENT_LANGUAGE))
        .as("captured Content-Language of the 404 HTML page")
        .isNotBlank();
  }

  @Test
  void unrelatedExceptionStillGives500InternalErrorAsProblemJson() throws Exception {
    // Preservation (AC-4.8): an unexpected failure still routes to the catch-all — 500
    // internal-error, a generic title, no detail, no stack trace, Cache-Control: no-store.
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

  @Test
  void unrelatedExceptionStillGives500HtmlErrorPageForABrowserNavigation() throws Exception {
    // Preservation (FR-CN-10): the HTML branch of the catch-all is unchanged — an HTML-preferring
    // navigation that fails unexpectedly gets the HTML 500 page with Cache-Control: no-store.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "boom")
                    .with(serverName("data.example.org"))
                    .accept("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .as("captured 500 HTML body")
        .contains("500 Internal Server Error")
        .contains("urn:uuid:")
        .doesNotContain("Cannot use query");
  }

  @Test
  void sourceExceptionStillGives502SourceErrorWithoutLeakingTheSourceMessage() throws Exception {
    // Preservation (AC-4.2, AC-4.5): the data source's error still gives 502 source-error with
    // Cache-Control: no-store; the body contains neither the source's message nor a stack trace.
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
  void sourceTimeoutExceptionStillGives504SourceTimeoutWithNoStore() throws Exception {
    // Preservation (AC-4.3, AC-4.5): a data source that does not answer within the time-out still
    // gives 504 source-timeout with Cache-Control: no-store.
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
  void queryViolationStillGives400QueryPolicyViolation() throws Exception {
    // Preservation (ADR 0011): a query that breaks the query policy still routes to the catch-all
    // advice's own handler — 400 query-policy-violation, not the 500 of the catch-all method.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "query-violation")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "query-policy-violation"))
            .andExpect(jsonPath("$.title").value("Bad Request"))
            .andExpect(jsonPath("$.status").value(400))
            .andReturn();
    assertUuidInstance(result.getResponse().getContentAsString());
  }

  @Test
  void postToADocumentEndpointStillGives405MethodNotAllowedWithAllowHeader() throws Exception {
    // Preservation (AC-4.6): the route-level fallback still answers a POST with 405
    // method-not-allowed and Allow: GET, HEAD; exception routing is not involved.
    MvcResult result =
        mockMvc
            .perform(
                post(DOCUMENT + "42").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(header().string(HttpHeaders.ALLOW, "GET, HEAD"))
            .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "method-not-allowed"))
            .andExpect(jsonPath("$.title").value("Method Not Allowed"))
            .andExpect(jsonPath("$.status").value(405))
            .andReturn();
    assertUuidInstance(result.getResponse().getContentAsString());
  }

  @Test
  void unacceptableAcceptHeaderStillGives406NotAcceptableWithVary() throws Exception {
    // Preservation (AC-3.11, FR-4): the content-negotiation advice stays first — an Accept header
    // that matches no offered format still gives 406 not-acceptable with Vary: Accept, not the
    // 500 of a catch-all that would win if the ordering displaced it.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "42").with(serverName("data.example.org")).accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(header().string(HttpHeaders.VARY, HttpHeaders.ACCEPT))
            .andExpect(jsonPath("$.type").value(PROBLEM_BASE + "not-acceptable"))
            .andExpect(jsonPath("$.title").value("Not Acceptable"))
            .andExpect(jsonPath("$.status").value(406))
            .andReturn();
    assertUuidInstance(result.getResponse().getContentAsString());
  }
}
