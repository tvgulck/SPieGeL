package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
 * Feature 068 (FR-URI-09, phase 3, ADR 0096): the three non-goals of feature 060. (a) The
 * withdrawn-status settings are wired into the views that kept {@code WithdrawnStatus.EMPTY} in
 * phase 2 — the compact layout (ADR 0055), the dataset description and the SPARQL result pages — so
 * a withdrawn resource shows its status banner there too, while pages without status triples stay
 * byte-identical. (b) A hash-URI document that describes all its fragments (FR-URI-12 phase 2,
 * feature 061) shows each withdrawn term's status and successor with the term, not only in the
 * document-level description. (c) The successor link is mapped to the successor's document URL with
 * the serving endpoint's URI and path templates — the same mapping a move's {@code Location} uses
 * (FR-URI-08, ADR 0038) — and a successor that matches no template keeps its own URI.
 *
 * <p>The test wires the <em>real</em> {@link GetResourceService} on a stub repository, like the
 * feature 060 and 061 tests, so the lifecycle scan and the banner are tested end to end. The stub
 * mirrors the repository contract: in the all-fragments mode it returns the document plus its
 * terms, among them a withdrawn term whose successor is another term of the same document, a
 * withdrawn term whose successor matches no template of the endpoint, and a moved term (a successor
 * triple without a status triple, which shows no per-term banner — the successor lives inside the
 * banner, as on the document page).
 *
 * <p>Feature 078 (ADR 0106) ships the nl interface-texts bundle, so the banner's labels, the
 * boolean status word and the fragments heading — interface texts of the page language since
 * features 072 and 074 — render Dutch on the default-language pages on purpose, on the document
 * pages, the compact layout, the dataset description, the SPARQL result pages and the per-term
 * banners alike; the HTML pins below assert the Dutch words.
 */
@SpringBootTest(
    classes = WithdrawnPhase3IntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class WithdrawnPhase3IntegrationTest {

  private static final String BASE = "https://data.example.org";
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
      // The tenant configures no withdrawn status: the shipped defaults apply (owl:deprecated,
      // adms:status, prov:invalidatedAtTime and dct:isReplacedBy), expanded with its prefix map.
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  // The ordinary document endpoint (default describes mode).
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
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
                  // The SPARQL endpoint, whose CONSTRUCT/DESCRIBE result pages render through
                  // HtmlView like the dataset description does.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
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
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  null,
                  null,
                  URI.create("https://example.org/licence"),
                  null,
                  null,
                  null,
                  null),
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
              // FR-HTML-03 (feature 028): the compact layout for the resources under /id/…/9… and
              // for one ns document, so the compact template is exercised next to the default one.
              new TenantConfiguration.Layouts(
                  List.of(
                      new TenantConfiguration.LayoutRule(
                          "description-compact",
                          null,
                          "https://data\\.example\\.org/id/organisatie/9[0-9]+"),
                      new TenantConfiguration.LayoutRule(
                          "description-compact", null, "https://data\\.example\\.org/ns/compact"))),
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

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            if (query.contains("ASK")) {
              return QueryResult.ask(true);
            }
            if (query.toUpperCase().contains("SELECT")) {
              // The derived dataset statistics read a ?count row; no row keeps them absent.
              return QueryResult.select(List.of());
            }
            SimpleRDF rdf = new SimpleRDF();
            Graph graph = rdf.createGraph();
            if (query.contains("deprecated")) {
              // A CONSTRUCT result graph that carries a status triple on the service URI itself —
              // the root of the HTML result page — so the page shows the banner (feature 068).
              IRI service = rdf.createIRI(BASE + "/sparql");
              graph.add(service, rdf.createIRI(LABEL), rdf.createLiteral("SPARQL endpoint", "nl"));
              graph.add(
                  service,
                  rdf.createIRI(OWL_DEPRECATED),
                  rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
              graph.add(
                  service,
                  rdf.createIRI(DCT_IS_REPLACED_BY),
                  rdf.createIRI(BASE + "/id/organisatie/44"));
              graph.add(
                  rdf.createIRI(BASE + "/id/organisatie/44"),
                  rdf.createIRI(LABEL),
                  rdf.createLiteral("Organisatie 44", "nl"));
            } else {
              graph.add(
                  rdf.createIRI(BASE + "/id/organisatie/42"),
                  rdf.createIRI(LABEL),
                  rdf.createLiteral("Organisatie 42", "nl"));
            }
            return QueryResult.graph(QueryResult.Form.CONSTRUCT, graph);
          };
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
    }

    /**
     * The description of a resource, rebuilt from its parts so the tenant's base matches; {@code
     * null} when the store does not have the resource. The graphs mimic what the shipped default
     * queries fetch: the resource's own triples and the label of a linked IRI.
     */
    private static Graph descriptionOf(SpResource spResource) {
      String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      IRI root = rdf.createIRI(rootUri);
      IRI label = rdf.createIRI(LABEL);
      if (EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS.equals(
          spResource.variables().get("describes"))) {
        // The shipped fragment query of the all-fragments mode (ADR 0089): the document resource's
        // own triples and every resource whose URI starts with the document URI plus '#'.
        String document = spResource.variables().get("document");
        graph.add(rdf.createIRI(document), label, rdf.createLiteral("Vocabulaire", "nl"));
        graph.add(rdf.createIRI(document + "#term1"), label, rdf.createLiteral("Term een", "nl"));
        graph.add(rdf.createIRI(document + "#term2"), label, rdf.createLiteral("Term twee", "nl"));
        if (!spResource.localid().equals("plain")) {
          // A withdrawn term whose successor is another term of the same document.
          graph.add(rdf.createIRI(document + "#old"), label, rdf.createLiteral("Oude term", "nl"));
          graph.add(
              rdf.createIRI(document + "#old"),
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(
              rdf.createIRI(document + "#old"),
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI(document + "#term1"));
          // A withdrawn term whose successor matches no template of this endpoint.
          graph.add(
              rdf.createIRI(document + "#ext"), label, rdf.createLiteral("Externe term", "nl"));
          graph.add(
              rdf.createIRI(document + "#ext"),
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(
              rdf.createIRI(document + "#ext"),
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI("https://other.example.org/x/9"));
          // A moved term: a successor triple without a status triple — no per-term banner, because
          // the successor shows inside the banner only (as on the document page, ADR 0088).
          graph.add(
              rdf.createIRI(document + "#moved"),
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI(document + "#term1"));
        }
        return graph;
      }
      String successorUri = spResource.namespace() + spResource.pad() + "/44";
      switch (spResource.localid()) {
        case "42" -> graph.add(root, label, rdf.createLiteral("Organisatie 42", "nl"));
        case "43" -> {
          // A deprecated organisation with a successor under the same endpoint's template.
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
        case "46" -> {
          // A deprecated organisation whose successor lives on another host: it matches no
          // template of this endpoint, so the banner keeps the raw successor URI.
          graph.add(root, label, rdf.createLiteral("Organisatie 46", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(
              root,
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI("https://other.example.org/x/1"));
        }
        case "90" -> {
          // The same withdrawn shape as 43, on a resource the compact layout rule selects.
          graph.add(root, label, rdf.createLiteral("Organisatie 90", "nl"));
          graph.add(
              root,
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(root, rdf.createIRI(DCT_IS_REPLACED_BY), rdf.createIRI(successorUri));
          graph.add(rdf.createIRI(successorUri), label, rdf.createLiteral("Organisatie 44", "nl"));
        }
        case "91" -> graph.add(root, label, rdf.createLiteral("Organisatie 91", "nl"));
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
   * getContentAsString()} would decode them as ISO-8859-1 — the pattern feature 074 introduced and
   * feature 078 (ADR 0106) follows for its Dutch assertions.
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
  void compactLayoutShowsTheStatusBannerForAWithdrawnResource() throws Exception {
    String body = htmlOf("/doc/organisatie/90");
    assertThat(body)
        .contains("class=\"description-compact\"")
        .contains("class=\"status-banner\"")
        .contains("Status:")
        // owl:deprecated true renders through the shipped boolean rule of feature 031, in the
        // interface texts of the page language: feature 078 (ADR 0106) ships the nl bundle, so the
        // default language renders the Dutch words on purpose. "Status:" is identical in Dutch.
        .contains("<span>ja</span>")
        .contains("Opvolger:");
    // The banner stands at the top of the page, before the property table.
    assertThat(body.indexOf("status-banner")).isLessThan(body.indexOf("<table"));
    // Feature 068 (c): the successor link in the banner is mapped to the successor's document URL.
    String banner = bannerSection(body);
    assertThat(banner)
        .contains("href=\"" + BASE + "/doc/organisatie/44\"")
        .contains("Organisatie 44")
        .doesNotContain("/id/organisatie/44");
  }

  @Test
  void compactLayoutWithoutAStatusTripleStaysByteIdentical() throws Exception {
    String body = htmlOf("/doc/organisatie/91");
    assertThat(body)
        .contains("class=\"description-compact\"")
        .contains("Organisatie 91")
        .doesNotContain("status-banner")
        .doesNotContain("Status:")
        .doesNotContain("Opvolger:")
        .doesNotContain("Successor:")
        // The banner sits flush against <main> and keeps the original whitespace before <table>,
        // so a page without a status triple adds not one byte where the banner would stand.
        // Feature 089 (ADR 0117, decision 4) deliberately moved the baseline — the skip link, the
        // <main id> and the table <caption> — but the banner still adds no bytes of its own.
        .contains("<main id=\"main-content\">\n      <table class=\"description-compact\">");
  }

  @Test
  void datasetDescriptionWithoutAStatusTripleStaysByteIdentical() throws Exception {
    String body = htmlOf("/.well-known/void");
    assertThat(body)
        .contains("Example domain")
        .doesNotContain("status-banner")
        .doesNotContain("Status:")
        // The dataset description wires the tenant's withdrawn-status settings since phase 3;
        // without a status triple on the dataset the banner adds no bytes where it would stand.
        // Feature 089 (ADR 0117, decision 4) deliberately moved the baseline — the skip link, the
        // <main id> and the table <caption> — but the banner still adds no bytes of its own.
        .contains("<main id=\"main-content\">\n      <table>");
  }

  @Test
  void sparqlResultPageShowsTheBannerForAWithdrawnService() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/sparql")
                    .with(serverName("data.example.org"))
                    .param(
                        "query",
                        "CONSTRUCT { ?s ?p ?o } WHERE { ?s"
                            + " <http://www.w3.org/2002/07/owl#deprecated> ?o }")
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    // The SPARQL result page hardcodes pageLang "nl", and feature 078 (ADR 0106) ships the nl
    // bundle, so it renders the Dutch words on purpose. "Status:" is identical in Dutch.
    assertThat(body)
        .contains("class=\"status-banner\"")
        .contains("Status:")
        .contains("<span>ja</span>");
    // The SPARQL result page has no document endpoint whose templates could map the successor, so
    // the banner keeps the raw successor URI — the same fallback as a successor that matches no
    // template.
    assertThat(bannerSection(body))
        .contains("Opvolger:")
        .contains("href=\"" + BASE + "/id/organisatie/44\"")
        .doesNotContain("/doc/organisatie/44");
  }

  @Test
  void sparqlResultPageWithoutAStatusTripleStaysByteIdentical() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/sparql")
                    .with(serverName("data.example.org"))
                    .param("query", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }")
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("Organisatie 42")
        .doesNotContain("status-banner")
        .doesNotContain("Status:")
        // Feature 089 (ADR 0117, decision 4) deliberately moved the baseline — the skip link, the
        // <main id> and the table <caption> — but the banner still adds no bytes of its own.
        .contains("<main id=\"main-content\">\n      <table>");
  }

  @Test
  void hashUriDocumentShowsEachWithdrawnTermsStatusAndSuccessorWithTheTerm() throws Exception {
    String body = htmlOf("/ns/co");
    // The document itself carries no status triple, so no document-level banner shows …
    assertThat(body).doesNotContain("class=\"status-banner\"");
    // … but each withdrawn term shows its status and successor with the term: exactly the two
    // withdrawn terms (#old and #ext), not the plain terms and not the moved term (a successor
    // triple without a status triple shows no banner, as on the document page).
    assertThat(occurrences(body, "class=\"fragment-status\"")).isEqualTo(2);
    // The status span sits flush against the term's own link.
    assertThat(body)
        .contains(
            "<a href=\"" + BASE + "/ns/co#old\">Oude term</a><span class=\"fragment-status\">")
        .contains(
            "<a href=\"" + BASE + "/ns/co#ext\">Externe term</a><span class=\"fragment-status\">");
    // Feature 068 (c): #old's successor is another term of the same document — the mapping fills
    // it into the endpoint's path template, which here yields the same anchor URI. The successor
    // label is an interface text of the page language: feature 078 (ADR 0106) ships the nl bundle,
    // so the default language renders "Opvolger:" on purpose.
    assertThat(body).contains("; Opvolger: <a href=\"" + BASE + "/ns/co#term1\">Term een</a>");
    // #ext's successor matches no template of this endpoint, so the raw successor URI is kept.
    assertThat(body)
        .contains(
            "; Opvolger: <a href=\"https://other.example.org/x/9\">https://other.example.org/x/9</a>");
  }

  @Test
  void hashUriDocumentWithoutWithdrawnTermsStaysByteIdentical() throws Exception {
    String body = htmlOf("/ns/plain");
    assertThat(body)
        // Feature 078 (ADR 0106): the fragments heading renders Dutch on the default-language page.
        .contains("<h2>Fragmenten</h2>")
        .contains(BASE + "/ns/plain#term1")
        .contains(BASE + "/ns/plain#term2")
        .doesNotContain("fragment-status")
        .doesNotContain("class=\"status-banner\"")
        // A term without a status triple renders exactly as before phase 3: the status span adds
        // not one byte where it would stand.
        .contains(
            "<li>\n            <a href=\""
                + BASE
                + "/ns/plain#term1\">Term een</a>\n          </li>");
  }

  @Test
  void compactHashUriDocumentShowsThePerTermStatusToo() throws Exception {
    String body = htmlOf("/ns/compact");
    assertThat(body)
        .contains("class=\"description-compact\"")
        .doesNotContain("class=\"status-banner\"");
    assertThat(occurrences(body, "class=\"fragment-status\"")).isEqualTo(2);
    assertThat(body)
        .contains(
            "<a href=\"" + BASE + "/ns/compact#old\">Oude term</a><span class=\"fragment-status\">")
        .contains("; Opvolger: <a href=\"" + BASE + "/ns/compact#term1\">Term een</a>");
  }

  @Test
  void bannerSuccessorLinkIsMappedToTheSuccessorsDocumentUrl() throws Exception {
    String body = htmlOf("/doc/organisatie/43");
    // Feature 068 (c): the banner links to the successor's document URL, mapped with the
    // endpoint's resource and path templates like a move's Location (ADR 0038) …
    assertThat(bannerSection(body))
        .contains("href=\"" + BASE + "/doc/organisatie/44\"")
        .contains("Organisatie 44")
        .doesNotContain("/id/organisatie/44");
    // … while the successor triple keeps its ordinary row with the raw URI (an addition, not a
    // replacement), and the RDF answers are untouched.
    assertThat(body).contains("href=\"" + BASE + "/id/organisatie/44\"");
  }

  @Test
  void successorMatchingNoTemplateKeepsItsRawUri() throws Exception {
    String body = htmlOf("/doc/organisatie/46");
    // The successor lives on another host and matches no template of this endpoint: like a move's
    // Location, the banner keeps the raw successor URI.
    assertThat(bannerSection(body))
        .contains("href=\"https://other.example.org/x/1\"")
        .doesNotContain("/doc/");
  }
}
