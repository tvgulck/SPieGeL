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
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * Feature 060 (FR-URI-09, phase 2, ADR 0088): a withdrawn or ended resource — a dissolved
 * organisation, a deprecated concept — keeps its URI and its description, answered with {@code
 * 200}. The HTML document page shows a status banner at the top when the description carries one of
 * the tenant's status predicates ({@code owl:deprecated}, {@code adms:status}, {@code
 * prov:invalidatedAtTime} by default), with the status value and, when a successor triple ({@code
 * dct:isReplacedBy} by default) is present, a link to the successor; the RDF answers keep the
 * status and successor triples from the store. A page without a status triple renders unchanged, a
 * tenant with custom status predicates gets its own banner, and a move marker on an otherwise empty
 * description still answers {@code 301} (FR-URI-08, ADR 0088 amending ADR 0038: the lifecycle scan
 * fires only when the resource's own description is empty apart from the marker).
 *
 * <p>The test wires the <em>real</em> {@link GetResourceService} on a stub repository, so the
 * interplay between the lifecycle scan and the banner is tested end to end: with the scan of ADR
 * 0038 (which fired on every description) the deprecated resource of story 1 would answer {@code
 * 301} and never reach the page.
 *
 * <p>Feature 078 (ADR 0106) ships the nl interface-texts bundle, so the banner's labels and the
 * boolean status word — interface texts of the page language since feature 072 — render Dutch on
 * the default-language pages on purpose; the HTML pins below assert the Dutch words.
 */
@SpringBootTest(
    classes = WithdrawnResourcesIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class WithdrawnResourcesIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String CUSTOM_BASE = "https://custom.example.org";
  private static final String OWL_DEPRECATED = "http://www.w3.org/2002/07/owl#deprecated";
  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";
  private static final String PROV_INVALIDATED = "http://www.w3.org/ns/prov#invalidatedAtTime";
  private static final String XSD = "http://www.w3.org/2001/XMLSchema#";
  private static final String LABEL = "http://www.w3.org/2000/01/rdf-schema#label";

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
      // The default tenant configures no withdrawn status: the shipped defaults apply
      // (owl:deprecated,
      // adms:status, prov:invalidatedAtTime and dct:isReplacedBy), expanded with its prefix map.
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
                  "owl", "http://www.w3.org/2002/07/owl#",
                  "adms", "http://www.w3.org/ns/adms#",
                  "prov", "http://www.w3.org/ns/prov#",
                  "dct", "http://purl.org/dc/terms/",
                  "ex", "http://example.org/ns/"),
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
      // A tenant with custom status predicates: its own status and successor predicates replace the
      // shipped defaults.
      TenantConfiguration custom =
          new TenantConfiguration(
              "custom",
              URI.create(CUSTOM_BASE),
              "custom.example.org",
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
                  "owl", "http://www.w3.org/2002/07/owl#",
                  "dct", "http://purl.org/dc/terms/",
                  "ex", "http://example.org/ns/"),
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
              new TenantConfiguration.WithdrawnStatus(List.of("ex:status"), "ex:successor"),
              null);
      return new WebAdapterConfiguration(List.of(example, custom), List.of());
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
      ResourceRepository repository =
          (userContext, spResource, profile) -> Optional.ofNullable(descriptionOf(spResource));
      return new GetResourceService(repository);
    }

    /**
     * The description of a resource, rebuilt from its parts so both tenants' bases match; {@code
     * null} when the store does not have the resource. The graphs mimic what the shipped default
     * queries fetch: the resource's own triples and the label of a linked IRI.
     */
    private static Graph descriptionOf(be.vlaanderen.omgeving.spiegel.model.SpResource spResource) {
      String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
      String successorUri = spResource.namespace() + spResource.pad() + "/44";
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      IRI root = rdf.createIRI(rootUri);
      IRI label = rdf.createIRI(LABEL);
      switch (spResource.localid()) {
        case "42" -> graph.add(root, label, rdf.createLiteral("Organisatie 42", "nl"));
        case "43" -> {
          // A deprecated organisation with a successor: owl:deprecated true and dct:isReplacedBy.
          graph.add(root, label, rdf.createLiteral("Organisatie 43", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(root, rdf.createIRI(DCT_IS_REPLACED_BY), rdf.createIRI(successorUri));
          graph.add(rdf.createIRI(successorUri), label, rdf.createLiteral("Organisatie 44", "nl"));
        }
        case "44" -> graph.add(root, label, rdf.createLiteral("Organisatie 44", "nl"));
        case "45" -> {
          // An ended designation without a successor: an end date, no dct:isReplacedBy.
          graph.add(root, label, rdf.createLiteral("Aanduiding 45", "nl"));
          graph.add(
              root,
              rdf.createIRI(PROV_INVALIDATED),
              rdf.createLiteral("2026-01-01", rdf.createIRI(XSD + "date")));
        }
        case "47" -> {
          // A moved resource whose data is gone: the move marker is the only own triple.
          graph.add(root, rdf.createIRI(DCT_IS_REPLACED_BY), rdf.createIRI(successorUri));
        }
        case "48" -> {
          // A resource with the custom tenant's own status and successor predicates.
          graph.add(root, label, rdf.createLiteral("Organisatie 48", "nl"));
          graph.add(
              root, rdf.createIRI("http://example.org/ns/status"), rdf.createLiteral("withdrawn"));
          graph.add(
              root,
              rdf.createIRI("http://example.org/ns/successor"),
              rdf.createIRI(spResource.namespace() + spResource.pad() + "/49"));
          graph.add(
              rdf.createIRI(spResource.namespace() + spResource.pad() + "/49"),
              label,
              rdf.createLiteral("Organisatie 49", "nl"));
        }
        default -> {
          return null;
        }
      }
      return graph;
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
  void aDeprecatedResourceWithASuccessorShowsTheBannerAndTheLinkInHtml() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/43")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("class=\"status-banner\"")
        .contains("Status:")
        // owl:deprecated true renders through the shipped boolean rule of feature 031, in the
        // interface texts of the page language: feature 078 (ADR 0106) ships the nl bundle, so the
        // default language renders the Dutch words on purpose. "Status:" is identical in Dutch.
        .contains("<span>ja</span>")
        .contains("Opvolger:")
        .contains("href=\"" + BASE + "/id/organisatie/44\"")
        .contains("Organisatie 44");
    // The banner stands at the top of the page, before the property table.
    assertThat(body.indexOf("status-banner")).isLessThan(body.indexOf("<table>"));
  }

  @Test
  void aDeprecatedResourceKeepsItsStatusAndSuccessorTriplesInRdf() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/43")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("deprecated")
        .contains("isReplacedBy")
        .contains(BASE + "/id/organisatie/44");
  }

  @Test
  void aResourceWithoutAStatusTripleRendersUnchanged() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/42")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("Organisatie 42")
        .doesNotContain("status-banner")
        .doesNotContain("Status:")
        .doesNotContain("Opvolger:")
        .doesNotContain("Successor:")
        // The banner sits flush against <main> and keeps the original whitespace before <table>,
        // so a page without a status triple adds not one byte where the banner would stand.
        // Feature 089 (ADR 0117, decision 4) deliberately moved the baseline — the skip link, the
        // <main id> and the table <caption> — but the banner still adds no bytes of its own.
        .contains("<main id=\"main-content\">\n      <table>");
  }

  @Test
  void anEndedResourceWithoutASuccessorShowsOnlyTheStatus() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/45")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("class=\"status-banner\"")
        // prov:invalidatedAtTime renders through the shipped date rule of feature 031.
        .contains("2026-01-01")
        .doesNotContain("Opvolger:")
        .doesNotContain("Successor:");
  }

  @Test
  void aMoveMarkerOnAnOtherwiseEmptyDescriptionStillAnswers301() throws Exception {
    mockMvc
        .perform(
            get("/doc/organisatie/47").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isMovedPermanently())
        .andExpect(header().string("Location", BASE + "/doc/organisatie/44"));
  }

  @Test
  void aTenantWithCustomStatusPredicatesGetsItsOwnBanner() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/48")
                    .with(serverName("custom.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("class=\"status-banner\"")
        .contains("withdrawn")
        // The successor label is an interface text of the page language: feature 078 (ADR 0106)
        // ships the nl bundle, so this tenant's default-language page renders "Opvolger:".
        .contains("Opvolger:")
        .contains("href=\"" + CUSTOM_BASE + "/id/organisatie/49\"")
        .contains("Organisatie 49");
  }

  @Test
  void theShippedDefaultsDoNotApplyOnATenantWithCustomPredicates() throws Exception {
    // owl:deprecated is not one of this tenant's status predicates, so no banner shows — and the
    // resource keeps its 200 because its own description is not empty (ADR 0088).
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/43")
                    .with(serverName("custom.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Organisatie 43").doesNotContain("status-banner");
  }

  @Test
  void aCustomStatusPredicateDoesNotApplyOnTheDefaultTenant() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/48")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Organisatie 48").doesNotContain("status-banner");
  }
}
