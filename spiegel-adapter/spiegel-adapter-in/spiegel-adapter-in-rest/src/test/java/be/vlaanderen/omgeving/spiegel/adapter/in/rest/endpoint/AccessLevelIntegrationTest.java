package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 010 (FR-AC-01/02, NFR-SEC-03, FR-HTML-16): an unauthenticated caller is public; a caller
 * whose JWT roles the tenant maps to a level gets that level — the access level is part of the
 * cache key and entity tag, the response is {@code Cache-Control: private} with {@code
 * X-Robots-Tag: noindex}, and the use case receives their {@code UserContext}.
 */
@SpringBootTest(
    classes = AccessLevelIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class AccessLevelIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String DOCUMENT_2 = "/doc/organisatie/43";
  private static final String DOCUMENT_4 = "/doc/organisatie/45";

  @Autowired private MockMvc mockMvc;
  @Autowired private StubDescriptionCache descriptionCache;

  @BeforeEach
  void clearDescriptionCache() {
    // The stub cache is a singleton shared by every test method, and a cached graph
    // short-circuits the use case; clear it so each request's outbound-context assertions
    // observe this caller, whatever the method execution order.
    descriptionCache.clear();
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    AuthenticationFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
    ProblemDetailAdvice.class,
    ContentNegotiationProblemHandler.class,
    WebConfig.class
  })
  static class TestApp {

    static final AtomicReference<UserContext> LAST_USER = new AtomicReference<>();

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
              Map.of(),
              null,
              "store",
              Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"),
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
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    StubDescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        LAST_USER.set(userContext);
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(BASE + "/id/organisatie/42"),
            rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
            rdf.createLiteral("Organisatie 42", "nl"));
        return graph;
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
  void anonymousCallerIsPublic() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT_2).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "public, max-age=0, must-revalidate"))
            .andExpect(header().doesNotExist("X-Robots-Tag"))
            .andReturn();
    assertThat(TestApp.LAST_USER.get().username()).isEqualTo("anonymous");
    // OQ 44: the outbound context carries the caller's level, here the public default.
    assertThat(TestApp.LAST_USER.get().accessLevel()).isEqualTo("public");
    assertThat(result.getResponse().getHeader("ETag")).isNotNull();
  }

  @Test
  void mappedRoleGetsItsLevelAndPrivateHeaders() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT_4)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(jwt().jwt(j -> j.subject("jane").claim("roles", List.of("beheerder")))))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "private, max-age=0, must-revalidate"))
            .andExpect(header().string("X-Robots-Tag", "noindex"))
            .andReturn();
    assertThat(TestApp.LAST_USER.get().username()).isEqualTo("jane");
    assertThat(TestApp.LAST_USER.get().roles()).contains("beheerder");
    // OQ 44: the use case (and with it the outbound ports) must see the mapped level.
    assertThat(TestApp.LAST_USER.get().accessLevel()).isEqualTo("internal");
    assertThat(result.getResponse().getHeader("ETag")).isNotNull();
  }

  @Test
  void highestMappedLevelWins() throws Exception {
    // Both roles mapped: CONFIDENTIAL beats INTERNAL. All three callers request the SAME
    // document, so the access level is the only difference between the requests and the pairwise
    // ETag inequality isolates the level (OQ 44: the level is part of the cache key and tag).
    MvcResult internal =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(jwt().jwt(j -> j.subject("jane").claim("roles", List.of("beheerder")))))
            .andExpect(status().isOk())
            .andReturn();
    // OQ 44: the outbound context carries the mapped level of this caller.
    assertThat(TestApp.LAST_USER.get().accessLevel()).isEqualTo("internal");
    String internalEtag = internal.getResponse().getHeader("ETag");
    assertThat(internalEtag).isNotNull();
    MvcResult confidential =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(
                        jwt()
                            .jwt(
                                j ->
                                    j.subject("jane")
                                        .claim("roles", List.of("beheerder", "domeinbeheerder")))))
            .andExpect(status().isOk())
            .andReturn();
    // OQ 44: CONFIDENTIAL beats INTERNAL in the outbound context too.
    assertThat(TestApp.LAST_USER.get().accessLevel()).isEqualTo("confidential");
    String confidentialEtag = confidential.getResponse().getHeader("ETag");
    assertThat(confidentialEtag).isNotNull();
    MvcResult anonymous =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String anonymousEtag = anonymous.getResponse().getHeader("ETag");
    assertThat(anonymousEtag).isNotNull();
    // OQ 44: the anonymous caller stays public in the outbound context too.
    assertThat(TestApp.LAST_USER.get().accessLevel()).isEqualTo("public");
    // Same document URI and variant for all three callers: only the access level differs, so
    // the entity tags must differ pairwise.
    assertThat(internalEtag).isNotEqualTo(confidentialEtag);
    assertThat(internalEtag).isNotEqualTo(anonymousEtag);
    assertThat(confidentialEtag).isNotEqualTo(anonymousEtag);
  }

  @Test
  void unmappedRoleStaysPublic() throws Exception {
    mockMvc
        .perform(
            get(DOCUMENT)
                .with(serverName("data.example.org"))
                .accept("text/turtle")
                .with(jwt().jwt(j -> j.subject("x").claim("roles", List.of("onbekend")))))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "public, max-age=0, must-revalidate"))
        .andExpect(header().doesNotExist("X-Robots-Tag"));
    assertThat(TestApp.LAST_USER.get().username()).isEqualTo("x");
    assertThat(TestApp.LAST_USER.get().accessLevel()).isEqualTo("public");
  }
}
