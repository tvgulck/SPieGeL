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
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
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
 * Feature 085 (FR-URI-09, ADR 0113): the cross-endpoint successor document-URL mapping — the later
 * refinement ADR 0096 named. Where feature 068 mapped the successor link of the status banner with
 * the serving endpoint's templates only, the link now maps through the serving endpoint first and
 * then through every other endpoint of the tenant that carries a resource URI template, in
 * configuration order: a successor that lives under another endpoint's pattern, or on another host,
 * leads to that endpoint's document URL instead of keeping its raw URI. A successor that no
 * endpoint matches keeps its raw URI; the RDF answers and the ordinary property rows are untouched.
 *
 * <p>The test wires the <em>real</em> {@link GetResourceService} on a stub repository, like the
 * feature 060 and 068 tests. The tenant configures, next to the serving document endpoint {@code
 * /doc/{concept}/{id}} (resource template {@code {base}/id/{concept}/{id}}): an alias endpoint with
 * the same resource template but another path (the serving endpoint must win), a unique {@code
 * zaak} pattern, the same {@code persoon} resource template on two endpoints (configuration order
 * decides), an endpoint whose resource template is absolute on another host, and an {@code ns}
 * endpoint in the all-fragments mode whose mapping is the identity.
 *
 * <p>Feature 078 (ADR 0106) ships the nl interface-texts bundle, so the banner's labels render
 * Dutch on the default-language pages on purpose, like in the feature 068 test; the assertions pin
 * the hrefs, not the words.
 */
@SpringBootTest(
    classes = CrossEndpointSuccessorIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class CrossEndpointSuccessorIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String OWL_DEPRECATED = "http://www.w3.org/2002/07/owl#deprecated";
  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";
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
      // The tenant configures no withdrawn status: the shipped defaults apply (owl:deprecated,
      // adms:status, prov:invalidatedAtTime and dct:isReplacedBy), expanded with its prefix map.
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  // The serving document endpoint of every /doc/… request in this test.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  // The same resource template on another path, later in configuration order: the
                  // serving endpoint must win over it.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/alias/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  // A pattern no other endpoint matches.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/zaak/{id}",
                      null,
                      0,
                      "{base}/zaak/{id}"),
                  // The same resource template on two endpoints: the first in configuration order
                  // must win, deterministically.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/persoon/{id}",
                      null,
                      0,
                      "{base}/persoon/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/dubbel/{id}",
                      null,
                      0,
                      "{base}/persoon/{id}"),
                  // A resource template absolute on another host than the tenant's base.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/x/{id}",
                      null,
                      0,
                      "https://other.example.org/x/{id}"),
                  // FR-URI-12 phase 2: the ns page describes the document and all its fragments;
                  // its resource template and path template have the same shape, so its mapping is
                  // the identity for matching URIs.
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
                      null)),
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
              null,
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
    GetResourceUseCase getResourceUseCase() {
      ResourceRepository repository =
          (userContext, spResource, profile) -> Optional.ofNullable(descriptionOf(spResource));
      return new GetResourceService(repository);
    }

    /**
     * The description of a resource, rebuilt from its parts so the tenant's base matches; {@code
     * null} when the store does not have the resource. The graphs mimic what the shipped default
     * queries fetch: the resource's own triples and the label of a linked IRI. Every withdrawn
     * resource carries a status triple next to its successor triple, so the lifecycle scan does not
     * fire and the page answers 200 with the banner (ADR 0088).
     */
    private static Graph descriptionOf(SpResource spResource) {
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      IRI label = rdf.createIRI(LABEL);
      if (EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS.equals(
          spResource.variables().get("describes"))) {
        // The shipped fragment query of the all-fragments mode (ADR 0089): the document resource's
        // own triples and every resource whose URI starts with the document URI plus '#'.
        String document = spResource.variables().get("document");
        graph.add(rdf.createIRI(document), label, rdf.createLiteral("Vocabulaire", "nl"));
        graph.add(rdf.createIRI(document + "#term1"), label, rdf.createLiteral("Term een", "nl"));
        // A withdrawn term whose successor lives under another endpoint's pattern: the per-term
        // banner maps it cross-endpoint too.
        graph.add(rdf.createIRI(document + "#old"), label, rdf.createLiteral("Oude term", "nl"));
        graph.add(
            rdf.createIRI(document + "#old"),
            rdf.createIRI(OWL_DEPRECATED),
            rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
        graph.add(
            rdf.createIRI(document + "#old"),
            rdf.createIRI(DCT_IS_REPLACED_BY),
            rdf.createIRI(BASE + "/zaak/3"));
        graph.add(rdf.createIRI(BASE + "/zaak/3"), label, rdf.createLiteral("Zaak 3", "nl"));
        // A withdrawn term whose successor is another term of the same document: the serving ns
        // endpoint maps it to itself, so the anchor in the same document keeps working.
        graph.add(rdf.createIRI(document + "#anchor"), label, rdf.createLiteral("Ankerterm", "nl"));
        graph.add(
            rdf.createIRI(document + "#anchor"),
            rdf.createIRI(OWL_DEPRECATED),
            rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
        graph.add(
            rdf.createIRI(document + "#anchor"),
            rdf.createIRI(DCT_IS_REPLACED_BY),
            rdf.createIRI(document + "#term1"));
        return graph;
      }
      String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
      IRI root = rdf.createIRI(rootUri);
      switch (spResource.localid()) {
        case "43" -> {
          // A deprecated organisation whose successor matches the serving endpoint's template (and
          // the alias endpoint's too: the serving endpoint must win).
          graph.add(root, label, rdf.createLiteral("Organisatie 43", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(
              root, rdf.createIRI(DCT_IS_REPLACED_BY), rdf.createIRI(BASE + "/id/organisatie/44"));
          graph.add(
              rdf.createIRI(BASE + "/id/organisatie/44"),
              label,
              rdf.createLiteral("Organisatie 44", "nl"));
        }
        case "44" -> graph.add(root, label, rdf.createLiteral("Organisatie 44", "nl"));
        case "46" -> {
          // A deprecated organisation whose successor matches no template of the serving endpoint
          // but the zaak endpoint's.
          graph.add(root, label, rdf.createLiteral("Organisatie 46", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(root, rdf.createIRI(DCT_IS_REPLACED_BY), rdf.createIRI(BASE + "/zaak/3"));
          graph.add(rdf.createIRI(BASE + "/zaak/3"), label, rdf.createLiteral("Zaak 3", "nl"));
        }
        case "47" -> {
          // A deprecated organisation whose successor lives on another host: only the endpoint
          // whose resource template is absolute on that host matches it.
          graph.add(root, label, rdf.createLiteral("Organisatie 47", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(
              root,
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI("https://other.example.org/x/9"));
          graph.add(
              rdf.createIRI("https://other.example.org/x/9"),
              label,
              rdf.createLiteral("Externe 9", "nl"));
        }
        case "48" -> {
          // A deprecated organisation whose successor matches no endpoint at all.
          graph.add(root, label, rdf.createLiteral("Organisatie 48", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(
              root,
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI("https://elsewhere.example.org/y/1"));
        }
        case "49" -> {
          // A deprecated organisation whose successor matches two endpoints with the same resource
          // template: the first in configuration order must win.
          graph.add(root, label, rdf.createLiteral("Organisatie 49", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(root, rdf.createIRI(DCT_IS_REPLACED_BY), rdf.createIRI(BASE + "/persoon/7"));
          graph.add(
              rdf.createIRI(BASE + "/persoon/7"), label, rdf.createLiteral("Persoon 7", "nl"));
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

  /** The rendered status banner section of a page, without the surrounding markup. */
  private static String bannerSection(String body) {
    int start = body.indexOf("<section class=\"status-banner\">");
    assertThat(start).as("the page carries a status banner").isGreaterThanOrEqualTo(0);
    int end = body.indexOf("</section>", start);
    assertThat(end).isGreaterThan(start);
    return body.substring(start, end);
  }

  /** The number of occurrences of a marker in the rendered page. */
  private static int occurrences(String body, String marker) {
    int count = 0;
    for (int at = body.indexOf(marker); at >= 0; at = body.indexOf(marker, at + 1)) {
      count++;
    }
    return count;
  }

  /**
   * The body of a response as text, decoded as UTF-8: the HTML answers are written as UTF-8 bytes
   * while the content type carries no charset parameter, so the mock response's default {@code
   * getContentAsString()} would decode them as ISO-8859-1 — the pattern feature 074 introduced.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  private String htmlOf(String path) throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(path).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    return bodyOf(result);
  }

  @Test
  void successorUnderTheSameEndpointMapsWithTheServingEndpointFirst() throws Exception {
    String body = htmlOf("/doc/organisatie/43");
    // The successor matches the serving endpoint's resource template — and the alias endpoint's
    // too — so the banner links to the serving endpoint's document URL, not the alias endpoint's.
    assertThat(bannerSection(body))
        .contains("href=\"" + BASE + "/doc/organisatie/44\"")
        .contains("Organisatie 44")
        .doesNotContain("/doc/alias/")
        .doesNotContain("/id/organisatie/44");
    // The successor triple keeps its ordinary row with the raw URI (an addition, not a
    // replacement).
    assertThat(body).contains("href=\"" + BASE + "/id/organisatie/44\"");
  }

  @Test
  void successorUnderAnotherEndpointsPatternMapsToThatEndpointsDocumentUrl() throws Exception {
    String body = htmlOf("/doc/organisatie/46");
    // The successor matches no template of the serving endpoint, but the zaak endpoint's: the
    // banner links to that endpoint's document URL instead of the raw URI.
    assertThat(bannerSection(body))
        .contains("href=\"" + BASE + "/doc/zaak/3\"")
        .contains("Zaak 3")
        .doesNotContain("href=\"" + BASE + "/zaak/3\"");
    // The ordinary property row keeps the raw URI.
    assertThat(body).contains("href=\"" + BASE + "/zaak/3\"");
  }

  @Test
  void successorOnAnotherHostMapsToTheMatchingEndpointsDocumentUrl() throws Exception {
    String body = htmlOf("/doc/organisatie/47");
    // The successor lives on another host: no {base} template matches it, but the endpoint whose
    // resource template is absolute on that host does — and its document URL is formed on the
    // tenant's base, like every document URL (ADR 0038's arithmetic).
    assertThat(bannerSection(body))
        .contains("href=\"" + BASE + "/doc/x/9\"")
        .contains("Externe 9")
        .doesNotContain("href=\"https://other.example.org/x/9\"");
  }

  @Test
  void successorMatchingNoEndpointKeepsItsRawUri() throws Exception {
    String body = htmlOf("/doc/organisatie/48");
    // No endpoint of the tenant matches the successor: the raw-URI fallback of ADR 0096 holds,
    // exactly like a move's Location (ADR 0038).
    assertThat(bannerSection(body))
        .contains("href=\"https://elsewhere.example.org/y/1\"")
        .doesNotContain("/doc/");
  }

  @Test
  void severalCandidateEndpointsChooseTheFirstInConfigurationOrder() throws Exception {
    String body = htmlOf("/doc/organisatie/49");
    // The successor matches two endpoints with the same resource template: the first in
    // configuration order wins, deterministically — not the later dubbel endpoint.
    assertThat(bannerSection(body))
        .contains("href=\"" + BASE + "/doc/persoon/7\"")
        .contains("Persoon 7")
        .doesNotContain("/doc/dubbel/");
  }

  @Test
  void rdfAnswerKeepsTheRawSuccessorTriple() throws Exception {
    // The mapping is a rendering concern of the HTML banner only: the RDF answer carries the
    // successor triple from the store untouched.
    mockMvc
        .perform(
            get("/doc/organisatie/46")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/turtle"))
        .andExpect(content().string(org.hamcrest.Matchers.containsString(BASE + "/zaak/3")))
        .andExpect(
            content()
                .string(
                    org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(BASE + "/doc/zaak/3"))));
  }

  @Test
  void perTermBannerInAHashUriDocumentUsesTheSameCrossEndpointMapping() throws Exception {
    String body = htmlOf("/ns/co");
    // The document itself carries no status triple, so no document-level banner shows …
    assertThat(body).doesNotContain("class=\"status-banner\"");
    // … but each withdrawn term shows its status and successor with the term: exactly the two
    // withdrawn terms (#old and #anchor), not the plain term.
    assertThat(occurrences(body, "class=\"fragment-status\"")).isEqualTo(2);
    // #old's successor lives under another endpoint's pattern: the per-term banner maps it
    // cross-endpoint too, with the same mapper the document-level banner uses.
    assertThat(body)
        .contains(
            "<a href=\"" + BASE + "/ns/co#old\">Oude term</a><span class=\"fragment-status\">")
        .contains("; Opvolger: <a href=\"" + BASE + "/doc/zaak/3\">Zaak 3</a>");
    // #anchor's successor is another term of the same document: the serving ns endpoint maps it to
    // itself, so the anchor in the same document keeps working (ADR 0096).
    assertThat(body).contains("; Opvolger: <a href=\"" + BASE + "/ns/co#term1\">Term een</a>");
  }
}
