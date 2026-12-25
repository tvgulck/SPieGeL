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
 * Feature 028 (FR-HTML-03): a domain can give a kind of resource, or a URI pattern, its own page
 * layout. The tenant's layout rules ({@code layouts}) are evaluated in order on the HTML document
 * page: a rule's {@code type} (a full IRI or a prefixed name) is matched against the {@code
 * rdf:type}s of the described resource, a rule's {@code pattern} (a Java regex) against the entire
 * resource URI; the first matching rule selects its Thymeleaf template. When no rule matches, the
 * default {@code description} template renders the page. The marker of the shipped alternative
 * layout {@code description-compact} is the class {@code description-compact} on its table, which
 * the default template never writes.
 */
@SpringBootTest(
    classes = PageLayoutsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class PageLayoutsIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String COMPACT_MARKER = "class=\"description-compact\"";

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
      // One tenant with two layout rules: a type rule (a prefixed name, expanded with the
      // tenant's prefix map) and a URI-pattern rule, both selecting the compact template.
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
              Map.of(
                  "skos", "http://www.w3.org/2004/02/skos/core#",
                  "ex", "https://example.org/ns/"),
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
              new TenantConfiguration.Layouts(
                  List.of(
                      new TenantConfiguration.LayoutRule(
                          "description-compact", "skos:Concept", null),
                      new TenantConfiguration.LayoutRule(
                          "description-compact",
                          null,
                          "https://data\\.example\\.org/id/organisatie/.*"))),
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
    be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        // The root URI is rebuilt from the resource's parts, so the tenant's base matches.
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI root = rdf.createIRI(rootUri);
        IRI rdfType = rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type");
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        graph.add(root, label, rdf.createLiteral("Resource 42"));
        if (spResource.pad().endsWith("/concept")) {
          // Matches the type rule (skos:Concept).
          graph.add(root, rdfType, rdf.createIRI("http://www.w3.org/2004/02/skos/core#Concept"));
        } else if (spResource.pad().endsWith("/organisatie")) {
          // Matches no type rule, but its URI matches the pattern rule.
          graph.add(root, rdfType, rdf.createIRI("https://example.org/ns/Organisatie"));
        } else {
          // Matches no rule at all.
          graph.add(root, rdfType, rdf.createIRI("https://example.org/ns/IetsAnders"));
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

  @Test
  void typeRuleSelectsTheAlternativeTemplate() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/concept/42")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The resource is a skos:Concept, so the type rule selects the compact template.
    assertThat(body).contains(COMPACT_MARKER).contains("Resource 42");
  }

  @Test
  void uriPatternRuleSelectsTheAlternativeTemplate() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/42")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The type matches no rule, but the resource URI matches the pattern rule.
    assertThat(body).contains(COMPACT_MARKER).contains("Resource 42");
  }

  @Test
  void nonMatchingResourceRendersTheDefaultTemplate() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/ander/42")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Neither the type nor the URI matches a rule: the default description template renders.
    assertThat(body).doesNotContain(COMPACT_MARKER).contains("Resource 42");
  }

  @Test
  void bothLayoutsCarryTheirStructuralAccessibility() throws Exception {
    // Feature 089 (ADR 0117, decision 1; AC-4.1/AC-4.2): the shared jsoup assertions run inside the
    // existing MockMvc tests. On both the default (description) and the compact layout the page
    // declares a language equal to Content-Language, offers a skip link as the first focusable
    // element with an existing target, names its landmarks, and carries a captioned property table
    // with scoped row headers.
    for (String path : new String[] {"/doc/ander/42", "/doc/organisatie/42"}) {
      MvcResult result =
          mockMvc
              .perform(get(path).with(serverName("data.example.org")).header("Accept", "text/html"))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith("text/html"))
              .andReturn();
      HtmlStructureAsserts.assertAccessiblePage(result);
      HtmlStructureAsserts.assertTableStructure(result);
    }
  }
}
