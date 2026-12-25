package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 061 (FR-URI-12, phase 2, ADR 0089): a document with all its fragments. A document
 * endpoint with {@code describes: document-and-fragments} answers with the document resource and
 * every resource whose URI starts with the document URI plus {@code #} — in RDF and as a fragments
 * list with labels on the HTML page — while the default {@code resource} mode is unchanged, and no
 * per-fragment 404, 301 or 410 is ever attempted: the server never receives the fragment, and a
 * withdrawn term stays in the document with its status (FR-URI-09).
 *
 * <p>The stub {@link ResourceRepository} mirrors the contract of the real repositories: the query
 * catalog behind them reads the {@code describes} variable of the resource and adds the shipped
 * fragment query exactly in the all-fragments mode (see {@code ConfigDrivenQueryCatalogTest}), so
 * the stub returns the document plus its terms in that mode and only the resource's own triples
 * otherwise. The real {@link GetResourceService} sits between the stub and the handler, so the
 * lifecycle check that must ignore the fragments' own status triples runs for real.
 */
@SpringBootTest(
    classes = HashUriFragmentsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class HashUriFragmentsIntegrationTest {

  private static final String BASE = "https://data.example.org";

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";

  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";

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

    static final AtomicReference<SpResource> LAST_RESOURCE = new AtomicReference<>();

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  // FR-URI-12 phase 2: the ns page describes the document and all its fragments.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/ns/{concept}",
                      null,
                      0,
                      "{base}/ns/{concept}",
                      List.of(),
                      "default",
                      null,
                      null,
                      EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS,
                      null,
                      null,
                      null),
                  // The default mode next to it: one resource, unchanged.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT, "/doc/{id}", null, 0, "{base}/id/{id}")),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              null,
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
    ResourceRepository resourceRepository() {
      return (userContext, spResource, profile) -> {
        LAST_RESOURCE.set(spResource);
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        // The resource's own triples, as the shipped own-triples query fetches them.
        graph.add(
            rdf.createIRI(resourceUri),
            rdf.createIRI(RDFS_LABEL),
            rdf.createLiteral("Co narizatie", "nl"));
        if (EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS.equals(
            spResource.variables().get("describes"))) {
          // The shipped fragment query of the all-fragments mode (ADR 0089): the document
          // resource's own triples and every resource whose URI starts with the document URI
          // plus '#', found by the start of their URI (open question 47).
          String document = spResource.variables().get("document");
          graph.add(
              rdf.createIRI(document),
              rdf.createIRI(RDFS_LABEL),
              rdf.createLiteral("Co narizatie", "nl"));
          graph.add(
              rdf.createIRI(document + "#term1"),
              rdf.createIRI(RDFS_LABEL),
              rdf.createLiteral("Term een", "nl"));
          graph.add(
              rdf.createIRI(document + "#term2"),
              rdf.createIRI(RDFS_LABEL),
              rdf.createLiteral("Term twee", "nl"));
          // FR-URI-09: a withdrawn term stays in the document with its status, and a moved term
          // likewise — the server never receives the fragment, so no per-fragment 410 or 301 is
          // attempted.
          graph.add(
              rdf.createIRI(document + "#old"),
              rdf.createIRI(RemovedException.REMOVED_PREDICATE),
              rdf.createLiteral("2026-01-01"));
          graph.add(
              rdf.createIRI(document + "#old"),
              rdf.createIRI(RDFS_LABEL),
              rdf.createLiteral("Oude term", "nl"));
          graph.add(
              rdf.createIRI(document + "#moved"),
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI(document + "#term1"));
        }
        return Optional.of(graph);
      };
    }

    @Bean
    GetResourceUseCase getResourceUseCase(ResourceRepository resourceRepository) {
      return new GetResourceService(resourceRepository);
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
  void allFragmentsModeReturnsTheDocumentAndItsTermsInRdf() throws Exception {
    mockMvc
        .perform(get("/ns/co").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/turtle"))
        .andExpect(content().string(containsString(BASE + "/ns/co")))
        .andExpect(content().string(containsString(BASE + "/ns/co#term1")))
        .andExpect(content().string(containsString(BASE + "/ns/co#term2")));
    // The mode and the document URI travel with the resource to the repository (ADR 0089).
    assertThat(TestApp.LAST_RESOURCE.get().variables())
        .containsEntry("describes", "document-and-fragments")
        .containsEntry("document", BASE + "/ns/co");
  }

  @Test
  void allFragmentsModeListsTheFragmentsWithTheirLabelsInHtml() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/ns/cb").with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    // Feature 078 (ADR 0106): the fragments heading is an interface text of the page language, so
    // the default language renders the Dutch word on purpose.
    assertThat(body)
        .contains("<h2>Fragmenten</h2>")
        .contains(BASE + "/ns/cb#term1")
        .contains("Term een")
        .contains(BASE + "/ns/cb#term2")
        .contains("Term twee");
  }

  @Test
  void defaultModeIsUnchanged() throws Exception {
    mockMvc
        .perform(get("/doc/42").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/turtle"))
        .andExpect(content().string(containsString(BASE + "/id/42")))
        .andExpect(content().string(not(containsString("#term1"))));
    assertThat(TestApp.LAST_RESOURCE.get().variables()).containsEntry("describes", "resource");

    MvcResult result =
        mockMvc
            .perform(
                get("/doc/42").with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    // No fragments block on an ordinary document page — neither the Dutch heading of the default
    // language (feature 078, ADR 0106) nor the base bundle's.
    assertThat(body).doesNotContain("<h2>Fragmenten</h2>").doesNotContain("#term1");
  }

  @Test
  void noPerFragmentLifecycleAnswerIsAttempted() throws Exception {
    // The description holds a withdrawn term (#old, with its removal status) and a moved term
    // (#moved, with dct:isReplacedBy) next to the ordinary terms. The server never receives the
    // fragment, so it cannot answer 404, 301 or 410 for a single one: the document answers 200
    // and every term stays in it with its status (FR-URI-09, FR-URI-12).
    mockMvc
        .perform(get("/ns/cc").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString(BASE + "/ns/cc#old")))
        .andExpect(content().string(containsString(BASE + "/ns/cc#moved")))
        .andExpect(content().string(containsString(BASE + "/ns/cc#term1")));

    mockMvc
        .perform(get("/ns/cc").with(serverName("data.example.org")).header("Accept", "text/html"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString(BASE + "/ns/cc#old")))
        .andExpect(content().string(containsString("Oude term")));
  }
}
