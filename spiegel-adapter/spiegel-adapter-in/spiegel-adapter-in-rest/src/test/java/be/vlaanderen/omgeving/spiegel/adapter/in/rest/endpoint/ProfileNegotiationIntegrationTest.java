package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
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
 * Feature 007 (FR-CN-03, request flow step 7): the profile of a description is negotiated per
 * request — the {@code _profile} parameter overrides the {@code Accept-Profile} header (names, URIs
 * and quality values), and the endpoint's default profile applies when nothing is asked or the
 * request names no offered profile. The response names the chosen profile in {@code
 * Content-Profile}, varies with {@code Accept-Profile} when the header decided, and profiles get
 * their own cache entry and entity tag.
 */
@SpringBootTest(
    classes = ProfileNegotiationIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class ProfileNegotiationIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";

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
                      "{base}/id/{concept}/{id}",
                      List.of("summary", "full"),
                      "summary")));
      return new WebAdapterConfiguration(List.of(example), List.of());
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
      // The "queries" of each profile are stubbed by a marker triple named after the profile.
      return (userContext, spResource, profile) -> {
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(BASE + "/id/organisatie/42");
        graph.add(
            resource,
            rdf.createIRI("http://example.org/profile-marker"),
            rdf.createLiteral(profile.name()));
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

  private MvcResult getDocument(String query, String acceptProfile) throws Exception {
    var request = get(DOCUMENT + query).with(serverName("data.example.org")).accept("text/turtle");
    if (acceptProfile != null) {
      request.header("Accept-Profile", acceptProfile);
    }
    return mockMvc.perform(request).andExpect(status().isOk()).andReturn();
  }

  @Test
  void defaultProfileAppliesWhenNothingIsAsked() throws Exception {
    MvcResult result = getDocument("", null);
    header().string("Content-Profile", "summary").match(result);
    assertThat(result.getResponse().getContentAsString()).contains("summary");
  }

  @Test
  void profileParameterOverridesEverything() throws Exception {
    MvcResult result = getDocument("?_profile=full", "summary");
    header().string("Content-Profile", "full").match(result);
    assertThat(result.getResponse().getContentAsString()).contains("full");
    // A parameter is part of the URL, so no Vary for the Accept-Profile header.
    String vary = result.getResponse().getHeaderValues("Vary").toString();
    assertThat(vary).doesNotContain("Accept-Profile");
  }

  @Test
  void acceptProfileHeaderChoosesTheOfferedProfile() throws Exception {
    MvcResult result = getDocument("", "full");
    header().string("Content-Profile", "full").match(result);
    assertThat(result.getResponse().getHeaderValues("Vary").toString()).contains("Accept-Profile");
  }

  @Test
  void acceptProfileMatchesAUriByItsLastSegment() throws Exception {
    MvcResult result = getDocument("", "https://example.org/profiles/full");
    header().string("Content-Profile", "full").match(result);
  }

  @Test
  void acceptProfileWeighsQualityValues() throws Exception {
    MvcResult result = getDocument("", "summary;q=0.5, full;q=0.9");
    header().string("Content-Profile", "full").match(result);
  }

  @Test
  void unknownProfileFallsBackToTheDefault() throws Exception {
    MvcResult result = getDocument("?_profile=nope", "https://example.org/profiles/nope");
    header().string("Content-Profile", "summary").match(result);
  }

  @Test
  void profilesGetTheirOwnEntityTag() throws Exception {
    String summaryEtag = getDocument("", null).getResponse().getHeader("ETag");
    String fullEtag = getDocument("", "full").getResponse().getHeader("ETag");
    assertThat(summaryEtag).isNotEqualTo(fullEtag);
  }

  @Test
  void profileIsNegotiatedForHtmlToo() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT + "?_profile=full").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    header().string("Content-Profile", "full").match(result);
  }
}
