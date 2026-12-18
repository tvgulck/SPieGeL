package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebConfig;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.EndpointRouteRegistrar;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.StubDescriptionCache;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.BeforeEach;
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
 * Integration tests for the rate limit (ADR 0022, decision 5; NFR-OPS-08, request flow step 4 and
 * error E7): a client within its limit passes to the endpoint, a client over its limit is answered
 * with {@code 429} problem+json of type {@code rate-limited}, {@code Retry-After} with the window,
 * {@code Cache-Control: no-store} and a {@code urn:uuid:} instance, before any endpoint runs.
 * Clients are counted separately, by the first address of {@code X-Forwarded-For} when the request
 * comes from a trusted proxy (loopback in these tests) and by the remote address otherwise. The
 * test tenant allows 2 requests per window per client for the {@code document} kind.
 */
@SpringBootTest(
    classes = RateLimitFilterTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class RateLimitFilterTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String RATE_LIMITED_TYPE = "https://w3id.org/spiegel/problem/rate-limited";

  @Autowired private MockMvc mockMvc;

  @Autowired private RateLimiter rateLimiter;

  @BeforeEach
  void resetCounters() {
    rateLimiter.reset();
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    RateLimiter.class,
    RateLimitFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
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

    /** Two requests per window per client for every kind, so the tests can exceed the limit. */
    @Bean
    RateLimitProperties rateLimitProperties() {
      return new RateLimitProperties(Map.of("default", 2, "sparql", 1), Map.of(), 60, 1);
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
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        graph.add(
            rdf.createIRI(resourceUri),
            rdf.createIRI("http://example.org/p"),
            rdf.createLiteral("value"));
        return graph;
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

  /** Sets the client address of the request, as the servlet container would. */
  private static RequestPostProcessor remoteAddr(String addr) {
    return request -> {
      request.setRemoteAddr(addr);
      return request;
    };
  }

  /** Sets the first address of {@code X-Forwarded-For}, as a trusted proxy would. */
  private static RequestPostProcessor forwardedFor(String addr) {
    return request -> {
      request.addHeader("X-Forwarded-For", addr + ", 10.0.0.1");
      return request;
    };
  }

  /** The request as a client behind a trusted proxy (loopback) sends it. */
  private static RequestPostProcessor requestAs(String client) {
    return request -> {
      request.setServerName("data.example.org");
      request.addHeader("X-Forwarded-For", client + ", 10.0.0.1");
      return request;
    };
  }

  @Test
  void clientWithinTheLimitPassesToTheEndpoint() throws Exception {
    for (int i = 0; i < 2; i++) {
      mockMvc
          .perform(get(DOCUMENT).with(requestAs("203.0.113.11")).accept("text/turtle"))
          .andExpect(status().isOk())
          .andExpect(content().contentTypeCompatibleWith("text/turtle"));
    }
  }

  @Test
  void clientOverTheLimitGets429ProblemWithRetryAfterAndNoStore() throws Exception {
    String client = "203.0.113.10";
    mockMvc
        .perform(get(DOCUMENT).with(requestAs(client)).accept("text/turtle"))
        .andExpect(status().isOk());
    mockMvc
        .perform(get(DOCUMENT).with(requestAs(client)).accept("text/turtle"))
        .andExpect(status().isOk());

    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT).with(requestAs(client)).accept("text/turtle"))
            .andExpect(status().isTooManyRequests())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.type").value(RATE_LIMITED_TYPE))
            .andExpect(jsonPath("$.title").value("Too Many Requests"))
            .andExpect(jsonPath("$.status").value(429))
            .andExpect(jsonPath("$.instance", startsWith("urn:uuid:")))
            .andReturn();

    String body = result.getResponse().getContentAsString();
    String instance = body.replaceAll("(?s).*\"instance\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    assertThat(UUID.fromString(instance.substring("urn:uuid:".length()))).isNotNull();
  }

  @Test
  void clientsAreCountedSeparately() throws Exception {
    String first = "203.0.113.20";
    String second = "203.0.113.21";
    for (String client : List.of(first, first, second)) {
      mockMvc
          .perform(get(DOCUMENT).with(requestAs(client)).accept("text/turtle"))
          .andExpect(status().isOk());
    }

    // The first client is over its limit now; the second still has a request left.
    mockMvc
        .perform(get(DOCUMENT).with(requestAs(first)).accept("text/turtle"))
        .andExpect(status().isTooManyRequests());
    mockMvc
        .perform(get(DOCUMENT).with(requestAs(second)).accept("text/turtle"))
        .andExpect(status().isOk());
  }

  @Test
  void forwardedForIsIgnoredWhenTheRequestDoesNotComeFromATrustedProxy() throws Exception {
    // The remote address is not loopback and not a configured proxy, so every request counts as the
    // remote address, whatever X-Forwarded-For says: the third request is over the limit.
    for (int i = 0; i < 3; i++) {
      var request =
          get(DOCUMENT)
              .with(serverName("data.example.org"))
              .with(remoteAddr("10.0.0.9"))
              .with(forwardedFor("203.0.113." + (30 + i)))
              .accept("text/turtle");
      if (i < 2) {
        mockMvc.perform(request).andExpect(status().isOk());
      } else {
        mockMvc.perform(request).andExpect(status().isTooManyRequests());
      }
    }
  }
}
