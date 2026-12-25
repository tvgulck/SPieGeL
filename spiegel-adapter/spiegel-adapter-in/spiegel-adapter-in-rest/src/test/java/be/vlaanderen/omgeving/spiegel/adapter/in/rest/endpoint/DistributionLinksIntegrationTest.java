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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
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
 * Feature 036 (FR-HTML-13, ADR 0019): a subject page links to the thing in the other forms in which
 * it is published. Every distribution rule whose {@code type} matches an {@code rdf:type} of the
 * described resource or whose {@code pattern} matches the resource URI applies, in configuration
 * order: the matches render as an 'Also available as' section on the HTML document page, written on
 * the server, with the {@code {uri}} placeholder of the {@code url-template} filled with the
 * resource URI. A matching rule with a {@code media-type} also produces a {@code <link
 * rel="alternate">} in the page's head and a {@code Link} header with {@code rel="alternate"} on
 * the HTML response, so machines find the distribution too. A resource that matches no rule shows
 * nothing, and a tenant without rules keeps its pages exactly as they were.
 */
@SpringBootTest(
    classes = DistributionLinksIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class DistributionLinksIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String OTHER_DOCUMENT = "/doc/gebouw/7";
  private static final String RESOURCE_URI = BASE + "/id/organisatie/42";
  private static final String API_TEMPLATE = "https://api.example.org/features?uri={uri}";
  private static final String VIEWER_TEMPLATE = "https://viewer.example.org/centre?uri={uri}";
  private static final String API_URL = "https://api.example.org/features?uri=" + RESOURCE_URI;
  private static final String VIEWER_URL = "https://viewer.example.org/centre?uri=" + RESOURCE_URI;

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
      // One tenant with two distribution rules: one selects by type (with a media type, so it
      // also feeds the head and the Link header), one by URI pattern (without a media type, so
      // it only shows in the page's 'Also available as' section).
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
              Map.of("ex", "http://example.org/"),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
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
              new TenantConfiguration.Distributions(
                  List.of(
                      new TenantConfiguration.DistributionRule(
                          "OGC API Features",
                          API_TEMPLATE,
                          "application/geo+json",
                          "ex:Feature",
                          null),
                      new TenantConfiguration.DistributionRule(
                          "Map viewer",
                          VIEWER_TEMPLATE,
                          null,
                          null,
                          "https://data\\.example\\.org/id/organisatie/.*"))),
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
    be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        if (!"42".equals(spResource.localid()) && !"7".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        // The root URI is rebuilt from the resource's parts.
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI root = rdf.createIRI(rootUri);
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        graph.add(root, label, rdf.createLiteral("Organisatie 42", "nl"));
        if ("42".equals(spResource.localid())) {
          // Only resource 42 is an ex:Feature; resource 7 has no type and its URI matches no
          // pattern, so it matches no distribution rule.
          graph.add(
              root,
              rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
              rdf.createIRI("http://example.org/Feature"));
        }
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

  /**
   * The body of a response as text, decoded as UTF-8: the HTML answers are written as UTF-8 bytes
   * while the content type carries no charset parameter, so the mock response's default {@code
   * getContentAsString()} would decode them as ISO-8859-1 — the pattern feature 074 introduced and
   * feature 078 (ADR 0106) follows for its Dutch assertions.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  @Test
  void matchingResourceShowsTheDistributionLinksInTheBody() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    // Both rules match: the type rule through the resource's rdf:type, the pattern rule through
    // its URI. The {uri} placeholder is filled with the resource URI. The section heading is an
    // interface text of the page language — feature 078 (ADR 0106) ships the nl bundle, so the
    // default language renders "Ook beschikbaar als" on purpose.
    assertThat(body)
        .contains("Ook beschikbaar als")
        .contains("OGC API Features")
        .contains(API_URL)
        .contains("Map viewer")
        .contains(VIEWER_URL);
  }

  @Test
  void matchingRuleWithAMediaTypeAlsoFeedsTheHeadAndTheLinkHeader() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The head carries a <link rel="alternate"> for the rule with a media type only.
    assertThat(body)
        .contains("rel=\"alternate\"")
        .contains("type=\"application/geo+json\"")
        .contains("href=\"" + API_URL + "\"");
    // The rule without a media type produces no alternate link in the head: its URL appears only
    // once, in the body's 'Also available as' section, where the API URL appears twice (head and
    // body).
    assertThat(body.split(java.util.regex.Pattern.quote(API_URL), -1)).hasSize(3);
    assertThat(body.split(java.util.regex.Pattern.quote(VIEWER_URL), -1)).hasSize(2);
    // The Link header of the HTML response carries the same alternate, and not the rule without
    // a media type.
    String linkHeaders = result.getResponse().getHeaderValues("Link").toString();
    assertThat(linkHeaders)
        .contains("<" + API_URL + ">; rel=\"alternate\"; type=\"application/geo+json\"")
        .doesNotContain(VIEWER_URL);
  }

  @Test
  void nonMatchingResourceShowsNothing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(OTHER_DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .doesNotContain("Ook beschikbaar als")
        .doesNotContain("Also available as")
        .doesNotContain("OGC API Features")
        .doesNotContain("Map viewer")
        .doesNotContain("api.example.org")
        .doesNotContain("viewer.example.org");
    assertThat(result.getResponse().getHeaderValues("Link").toString())
        .doesNotContain("api.example.org")
        .doesNotContain("viewer.example.org");
  }
}
