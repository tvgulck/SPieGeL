package be.vlaanderen.omgeving.spiegel.adapter.in.rest;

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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Integration tests for the {@code redirect} endpoints (feature 001, story 1): every configured
 * endpoint answers {@code GET} with the configured status and a {@code Location} built from the
 * tenant base and the location template, carrying over the format suffix and the query string;
 * requests that match no tenant or no endpoint get a {@code 404} problem response.
 */
@SpringBootTest(
    classes = RedirectEndpointIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class RedirectEndpointIntegrationTest {

  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  // Explicit imports instead of a component scan: another test class in this package has its own
  // nested TestApp, and scanning would register both WebAdapterConfiguration beans.
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    WebConfig.class
  })
  static class TestApp {

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create("https://data.example.org"),
              "data.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.REDIRECT,
                      "/id/{concept}/{id}",
                      "/doc/{concept}/{id}",
                      303,
                      null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.REDIRECT,
                      "/num/{id:[0-9]+}",
                      "/docnum/{id}",
                      303,
                      null)));
      TenantConfiguration prefixed =
          new TenantConfiguration(
              "prefixed",
              URI.create("https://prefix.example.org"),
              null,
              "/example",
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.REDIRECT,
                      "/id/{concept}/{id}",
                      "/doc/{concept}/{id}",
                      303,
                      null)));
      TenantConfiguration nodoc =
          new TenantConfiguration(
              "nodoc",
              URI.create("https://nodoc.example.org"),
              "nodoc.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")));
      return new WebAdapterConfiguration(List.of(example, prefixed, nodoc), List.of());
    }

    /** Stub for the document endpoints; the redirect tests never call it. */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        throw new ResourceNotFoundException(spResource);
      };
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /** Asserts the {@code 404} problem response of a request that matches no endpoint. */
  private void assertNotFound(org.springframework.test.web.servlet.ResultActions resultActions)
      throws Exception {
    // Feature 005 serves HTML errors to clients without an Accept header; ask for Turtle to keep
    // the problem+json assertions.
    resultActions
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
  }

  @Test
  void redirectsToLocationBuiltFromTenantBaseAndLocationTemplate() throws Exception {
    // AC-1.1: the Location header is the tenant base followed by the filled-in location template.
    mockMvc
        .perform(get("/id/organisatie/42").with(serverName("data.example.org")))
        .andExpect(status().isSeeOther())
        .andExpect(header().string("Location", "https://data.example.org/doc/organisatie/42"));
  }

  @Test
  void redirectsForAnyIdWithoutConsultingData() throws Exception {
    // AC-1.2: any id redirects, no data source is queried.
    mockMvc
        .perform(get("/id/organisatie/999").with(serverName("data.example.org")))
        .andExpect(status().isSeeOther())
        .andExpect(header().string("Location", "https://data.example.org/doc/organisatie/999"));
  }

  @Test
  void carriesOverTheQueryString() throws Exception {
    // AC-1.3: the query string is appended to the Location header.
    mockMvc
        .perform(get("/id/organisatie/42?_format=ttl").with(serverName("data.example.org")))
        .andExpect(status().isSeeOther())
        .andExpect(
            header().string("Location", "https://data.example.org/doc/organisatie/42?_format=ttl"));
  }

  @Test
  void carriesOverTheFormatSuffix() throws Exception {
    // AC-1.9: a recognised format suffix at the end of the path is kept on the Location.
    mockMvc
        .perform(get("/id/organisatie/42.ttl").with(serverName("data.example.org")))
        .andExpect(status().isSeeOther())
        .andExpect(header().string("Location", "https://data.example.org/doc/organisatie/42.ttl"));
  }

  @Test
  void rejectsNonNumericIdOfConstrainedPathVariable() throws Exception {
    // AC-1.4: /num/{id:[0-9]+} does not match a non-numeric id, so the request is a 404 problem.
    assertThatThrownAsNotFound("/num/abc", "data.example.org");
  }

  @Test
  void rejectsTrailingSlash() throws Exception {
    // AC-1.6: the path template does not match a trailing slash, so the request is a 404 problem.
    assertThatThrownAsNotFound("/id/organisatie/42/", "data.example.org");
  }

  @Test
  void trustsForwardedHostFromLoopbackProxy() throws Exception {
    // AC-1.5: loopback is always a trusted proxy, so X-Forwarded-Host decides the tenant.
    mockMvc
        .perform(
            get("/id/organisatie/42")
                .with(
                    request -> {
                      request.setServerName("internal-node");
                      request.setRemoteAddr("127.0.0.1");
                      request.addHeader("X-Forwarded-Host", "data.example.org");
                      return request;
                    }))
        .andExpect(status().isSeeOther())
        .andExpect(header().string("Location", "https://data.example.org/doc/organisatie/42"));
  }

  @Test
  void ignoresForwardedHostFromUntrustedProxy() throws Exception {
    // AC-1.10: a remote address that is not a trusted proxy may not set X-Forwarded-Host; the
    // internal host name matches no tenant, so the request is a 404 problem.
    org.springframework.test.web.servlet.ResultActions resultActions =
        mockMvc.perform(
            get("/id/organisatie/42")
                .with(
                    request -> {
                      request.setServerName("internal-node");
                      request.setRemoteAddr("10.9.9.9");
                      request.addHeader("X-Forwarded-Host", "data.example.org");
                      return request;
                    })
                .accept("text/turtle"));
    assertNotFound(resultActions);
  }

  @Test
  void matchesTenantByPathPrefixAndDropsThePrefix() throws Exception {
    // AC-1.8: the /example prefix selects the prefixed tenant and never appears in the response.
    mockMvc
        .perform(get("/example/id/organisatie/42").with(serverName("other.host")))
        .andExpect(status().isSeeOther())
        .andExpect(header().string("Location", "https://prefix.example.org/doc/organisatie/42"));
  }

  @Test
  void returnsNotFoundWhenTenantHasNoRedirectEndpoint() throws Exception {
    // AC-1.7: the nodoc tenant serves no redirect endpoint in feature 001, so /id/... is a 404.
    assertThatThrownAsNotFound("/id/organisatie/42", "nodoc.example.org");
  }

  private void assertThatThrownAsNotFound(String path, String host) throws Exception {
    assertNotFound(mockMvc.perform(get(path).with(serverName(host)).accept("text/turtle")));
  }
}
