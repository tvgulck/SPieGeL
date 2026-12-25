package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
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
 * Feature 074 (FR-HTML-12, interface texts phase 2, ADR 0102): the remaining fixed labels of the
 * description templates — {@code Type:}, {@code View on map}, {@code Collection}, {@code Search
 * this list:}, {@code Search}, {@code Lists}, {@code Incoming relations}, {@code Hierarchy}, {@code
 * Also available as}, {@code Fragments} and {@code Licence:} — follow the negotiated page language
 * ({@code ?lang=}, then {@code Accept-Language}, then the tenant's default) through the same
 * module-local resource bundles as the interface texts of feature 072, carried on the view as the
 * {@code texts} map that {@link HtmlView} builds.
 *
 * <p>The tenant offers {@code nl, en, fr, de}; bundles ship for {@code fr}, {@code de} and — since
 * feature 078 (ADR 0106) — {@code nl}. The data labels keep following the tenant's language
 * priority (ADR 0039) — only the interface texts follow the page language. Feature 078 decided by
 * the product owner that the default language renders Dutch on purpose, so the pins of the default
 * language assert the exact byte sequences of the Dutch words; a page in a language without a
 * bundle still renders the base bundle's words, byte-identical to before feature 074. The pages
 * exercise every block that carries a localised label: the plain document page (types, map link,
 * lists, incoming relations, distributions, licence), a list page (collection heading and search
 * form), a concept scheme page (hierarchy), the hash-URI documents (fragments, in both layouts) and
 * the compact layout.
 */
@SpringBootTest(
    classes = InterfaceTextsPhase2IntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class InterfaceTextsPhase2IntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String COMPACT_DOCUMENT = "/doc/organisatie/43";
  private static final String SCHEME_DOCUMENT = "/doc/schema/scheme";
  private static final String NS_DOCUMENT = "/ns/co";
  private static final String COMPACT_NS_DOCUMENT = "/ns/compact";
  private static final String ROOT_42 = BASE + "/id/organisatie/42";
  private static final String LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String RDF_TYPE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type";
  private static final String EX = "https://example.org/ns/ex#";
  private static final String EX_ORGANISATION = EX + "Organisation";
  private static final String EX_GEOMETRY = EX + "geometry";
  private static final String CO_ELEMENT = "https://example.org/ns/co#element";
  private static final String IMJV_STOF = "https://example.org/ns/imjv#stof";
  private static final String WKT = "http://www.opengis.net/ont/geosparql#wktLiteral";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String HYDRAC = "http://www.w3.org/ns/hydra/core#";
  private static final String XSD = "http://www.w3.org/2001/XMLSchema#";
  private static final String OWL_DEPRECATED = "http://www.w3.org/2002/07/owl#deprecated";
  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";
  private static final String LICENCE = "https://example.org/licence";
  private static final String MAP_VIEWER = "https://maps.example.org/?uri=";
  private static final String TOP = BASE + "/id/concept/top";
  private static final String CHILD = BASE + "/id/concept/child";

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
                  // The ordinary document endpoint (default describes mode, default template).
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  // FR-URI-12 phase 2: the ns pages describe the document and all its fragments.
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
              // One large property, so the document page links to its list and the list page
              // renders the collection heading and the search form.
              List.of("co:element"),
              // One inverse-able predicate, so the document page renders the incoming-relations
              // block from the bare _inverse overview graph.
              List.of("imjv:stof"),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(
                  "co", "https://example.org/ns/co#",
                  "ex", EX,
                  "imjv", "https://example.org/ns/imjv#",
                  "owl", "http://www.w3.org/2002/07/owl#",
                  "adms", "http://www.w3.org/ns/adms#",
                  "prov", "http://www.w3.org/ns/prov#",
                  "dct", "http://purl.org/dc/terms/",
                  "skos", SKOS),
              // The licence of the dataset, shown in the footer of every HTML page (FR-META-02).
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  "An example dataset",
                  URI.create("https://example.org/publisher"),
                  URI.create(LICENCE),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of(),
              // The tenant offers four languages; interface-texts bundles ship for fr and de.
              List.of("nl", "en", "fr", "de"),
              List.of(),
              List.of(),
              List.of(),
              null,
              null,
              List.of(),
              null,
              List.of(),
              null,
              // FR-HTML-03 (feature 028): the compact layout for two resources, so both
              // description templates are exercised — one plain document and one hash-URI
              // document with its fragments block.
              new TenantConfiguration.Layouts(
                  List.of(
                      new TenantConfiguration.LayoutRule(
                          "description-compact",
                          null,
                          "https://data\\.example\\.org/id/organisatie/43"),
                      new TenantConfiguration.LayoutRule(
                          "description-compact", null, "https://data\\.example\\.org/ns/compact"))),
              // FR-HTML-05 (feature 030): the hierarchy block on concept scheme pages.
              new TenantConfiguration.Hierarchy(true, 3, 100),
              null,
              // FR-HTML-07 (feature 032): the map viewer link on geometry values.
              new TenantConfiguration.MapSettings(
                  MAP_VIEWER + "{uri}", List.of(), null, null, false, null),
              null,
              // FR-HTML-13 (feature 036): one distribution rule matching the document page.
              new TenantConfiguration.Distributions(
                  List.of(
                      new TenantConfiguration.DistributionRule(
                          "CSV",
                          BASE + "/csv?uri={uri}",
                          null,
                          null,
                          "https://data\\.example\\.org/id/organisatie/42"))),
              null,
              null,
              null,
              null,
              null,
              // FR-URI-09: the withdrawn-status settings, so the hash-URI documents show the
              // per-term status banner of feature 068 next to the localised labels.
              TenantConfiguration.WithdrawnStatus.DEFAULT,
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

    /**
     * The hierarchy query of feature 030 runs on the tenant's default data source; this stub
     * answers it with one top concept and one child.
     */
    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            if (!query.contains("topConceptOf")) {
              return QueryResult.select(List.of());
            }
            SimpleRDF rdf = new SimpleRDF();
            IRI prefLabel = rdf.createIRI(SKOS + "prefLabel");
            List<Map<String, RDFTerm>> rows = new ArrayList<>();
            rows.add(row(rdf, TOP, prefLabel, rdf.createLiteral("Topconcept", "nl"), null));
            rows.add(row(rdf, CHILD, prefLabel, rdf.createLiteral("Kindconcept", "nl"), TOP));
            return QueryResult.select(rows);
          };
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
    }

    private static Map<String, RDFTerm> row(
        SimpleRDF rdf, String concept, IRI labelProperty, Literal label, String parent) {
      Map<String, RDFTerm> row = new LinkedHashMap<>();
      row.put("concept", rdf.createIRI(concept));
      if (labelProperty != null) {
        row.put("labelProperty", labelProperty);
      }
      if (label != null) {
        row.put("label", label);
      }
      if (parent != null) {
        row.put("parent", rdf.createIRI(parent));
      }
      return row;
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        SimpleRDF rdf = new SimpleRDF();
        if ("list".equals(profile.name())) {
          return listGraph(rdf, spResource);
        }
        Graph graph = rdf.createGraph();
        IRI label = rdf.createIRI(LABEL);
        if (EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS.equals(
            spResource.variables().get("describes"))) {
          // The ns pages (ADR 0089): the document resource and its hash-URI terms. #old is
          // withdrawn with a successor in the same document; #term1 is a plain term.
          String document = spResource.variables().get("document");
          IRI doc = rdf.createIRI(document);
          graph.add(doc, label, rdf.createLiteral("Vocabulaire", "nl"));
          graph.add(doc, rdf.createIRI(RDF_TYPE), rdf.createIRI(EX_ORGANISATION));
          graph.add(rdf.createIRI(EX_ORGANISATION), label, rdf.createLiteral("Organisatie", "nl"));
          graph.add(rdf.createIRI(document + "#old"), label, rdf.createLiteral("Oude term", "nl"));
          graph.add(
              rdf.createIRI(document + "#old"),
              rdf.createIRI(OWL_DEPRECATED),
              rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
          graph.add(
              rdf.createIRI(document + "#old"),
              rdf.createIRI(DCT_IS_REPLACED_BY),
              rdf.createIRI(document + "#term1"));
          graph.add(rdf.createIRI(document + "#term1"), label, rdf.createLiteral("Term een", "nl"));
          return graph;
        }
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        IRI root = rdf.createIRI(rootUri);
        switch (spResource.localid()) {
          case "42", "43" -> {
            // A resource with a type, a geometry value, a value of the large property and labels
            // in two languages, so the page shows every localised block.
            graph.add(root, rdf.createIRI(RDF_TYPE), rdf.createIRI(EX_ORGANISATION));
            graph.add(
                rdf.createIRI(EX_ORGANISATION), label, rdf.createLiteral("Organisatie", "nl"));
            graph.add(root, label, rdf.createLiteral("Organisatie " + spResource.localid(), "nl"));
            graph.add(root, label, rdf.createLiteral("Organisation " + spResource.localid(), "en"));
            graph.add(
                root,
                rdf.createIRI(EX_GEOMETRY),
                rdf.createLiteral("POINT(1 2)", rdf.createIRI(WKT)));
            graph.add(root, rdf.createIRI(CO_ELEMENT), rdf.createIRI(BASE + "/id/element/1"));
            graph.add(
                rdf.createIRI(BASE + "/id/element/1"),
                label,
                rdf.createLiteral("Element een", "nl"));
          }
          case "scheme" -> {
            // A concept scheme, so the page shows the thesaurus hierarchy block.
            graph.add(root, rdf.createIRI(RDF_TYPE), rdf.createIRI(SKOS + "ConceptScheme"));
            graph.add(root, label, rdf.createLiteral("Begrippenkader", "nl"));
          }
          default -> throw new ResourceNotFoundException(spResource);
        }
        return graph;
      };
    }

    /**
     * The raw page graph of a list: for a {@code _property} list the members of the page with their
     * labels under an arbitrary subject (the handler re-roots them at the collection URI); for the
     * bare {@code _inverse} overview, per incoming predicate a member with its exact {@code
     * hydra:totalItems} count.
     */
    private static Graph listGraph(SimpleRDF rdf, SpResource spResource) {
      Graph graph = rdf.createGraph();
      IRI page = rdf.createIRI("https://store.example.org/page");
      IRI member = rdf.createIRI(HYDRAC + "member");
      if (spResource.variables().get("property") != null) {
        graph.add(page, member, rdf.createIRI(BASE + "/id/element/1"));
        graph.add(
            rdf.createIRI(BASE + "/id/element/1"),
            rdf.createIRI(LABEL),
            rdf.createLiteral("Element een", "nl"));
        graph.add(page, member, rdf.createIRI(BASE + "/id/element/2"));
        graph.add(
            rdf.createIRI(BASE + "/id/element/2"),
            rdf.createIRI(LABEL),
            rdf.createLiteral("Element twee", "nl"));
      } else {
        IRI stof = rdf.createIRI(IMJV_STOF);
        graph.add(page, member, stof);
        graph.add(
            stof,
            rdf.createIRI(HYDRAC + "totalItems"),
            rdf.createLiteral("3", rdf.createIRI(XSD + "integer")));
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
   * The body of a response as text. The HTML answers are written as UTF-8 bytes (the templates
   * declare {@code <meta charset="utf-8">}) while the content type carries no charset parameter, so
   * the mock response's default {@code getContentAsString()} would decode them as ISO-8859-1 and
   * mojibake every non-ASCII translation — the bytes are decoded as UTF-8 here.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  private String htmlOf(String url) throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(url).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    return bodyOf(result);
  }

  private String htmlOfList(String language) throws Exception {
    var request =
        get(DOCUMENT)
            .with(serverName("data.example.org"))
            .queryParam("_property", "co:element")
            .header("Accept", "text/html");
    if (language != null) {
      request = request.queryParam("lang", language);
    }
    MvcResult result =
        mockMvc
            .perform(request)
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    return bodyOf(result);
  }

  /**
   * The pins of the current words on the plain document page: the exact byte sequences the template
   * produced before feature 074, which the base bundle reproduces. Used for the languages without
   * their own bundle ({@code es}, {@code en}).
   */
  private static void assertCurrentWords(String body) {
    assertThat(body)
        .contains("<p>\n        Type: <span>Organisatie</span>\n      </p>")
        .contains("<a href=\"" + MAP_VIEWER + ROOT_42 + "\">View on map</a>")
        .contains("<h2>Lists</h2>")
        .contains("<h2>Incoming relations</h2>")
        .contains("<h2>Also available as</h2>")
        .contains("Licence: <a href=\"" + LICENCE + "\">" + LICENCE + "</a>")
        .doesNotContain("Voir sur la carte")
        .doesNotContain("<h2>Listes</h2>")
        .doesNotContain("<h2>Relations entrantes</h2>")
        .doesNotContain("<h2>Hiérarchie</h2>")
        .doesNotContain("<h2>Également disponible en</h2>")
        .doesNotContain("Typ:")
        .doesNotContain("Auf der Karte anzeigen")
        .doesNotContain("<h2>Listen</h2>")
        .doesNotContain("<h2>Eingehende Beziehungen</h2>")
        .doesNotContain("<h2>Hierarchie</h2>")
        .doesNotContain("<h2>Auch verfügbar als</h2>")
        .doesNotContain("Lizenz:");
  }

  /**
   * The pins of the Dutch words on the plain document page (feature 078, ADR 0106): the exact byte
   * sequences of the nl bundle, which the default language renders on purpose since feature 078.
   * "Type:" is identical in Dutch; the other labels are translated.
   */
  private static void assertDutchWords(String body) {
    assertThat(body)
        .contains("<p>\n        Type: <span>Organisatie</span>\n      </p>")
        .contains("<a href=\"" + MAP_VIEWER + ROOT_42 + "\">Bekijk op kaart</a>")
        .contains("<h2>Lijsten</h2>")
        .contains("<h2>Inkomende relaties</h2>")
        .contains("<h2>Ook beschikbaar als</h2>")
        .contains("Licentie: <a href=\"" + LICENCE + "\">" + LICENCE + "</a>")
        .doesNotContain("View on map")
        .doesNotContain("<h2>Lists</h2>")
        .doesNotContain("<h2>Incoming relations</h2>")
        .doesNotContain("<h2>Also available as</h2>")
        .doesNotContain("Licence:")
        .doesNotContain("Voir sur la carte")
        .doesNotContain("<h2>Listes</h2>")
        .doesNotContain("<h2>Relations entrantes</h2>")
        .doesNotContain("<h2>Hiérarchie</h2>")
        .doesNotContain("<h2>Également disponible en</h2>")
        .doesNotContain("Typ:")
        .doesNotContain("Auf der Karte anzeigen")
        .doesNotContain("<h2>Listen</h2>")
        .doesNotContain("<h2>Eingehende Beziehungen</h2>")
        .doesNotContain("<h2>Hierarchie</h2>")
        .doesNotContain("<h2>Auch verfügbar als</h2>")
        .doesNotContain("Lizenz:");
  }

  @Test
  void theDefaultLanguageRendersTheDutchWords() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("lang=\"nl\"");
    // Feature 078 (ADR 0106): the nl bundle ships, so the default language renders the Dutch words
    // on purpose — the product owner's decision.
    assertDutchWords(body);
  }

  @Test
  void theLangParameterTranslatesTheRemainingTexts() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "?lang=fr")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "fr"))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("lang=\"fr\"");
    // "Type:" and "Licence:" are the same words in French; the other labels are translated.
    assertThat(body)
        .contains("<p>\n        Type: <span>Organisatie</span>\n      </p>")
        .contains(">Voir sur la carte</a>")
        .contains("<h2>Listes</h2>")
        .contains("<h2>Relations entrantes</h2>")
        .contains("<h2>Également disponible en</h2>")
        .contains("Licence: <a href=\"" + LICENCE + "\">")
        .doesNotContain("View on map")
        .doesNotContain("<h2>Lists</h2>")
        .doesNotContain("<h2>Incoming relations</h2>")
        .doesNotContain("<h2>Also available as</h2>")
        .doesNotContain("Typ:")
        .doesNotContain("Lizenz:");
    // The data labels keep following the tenant's language priority (ADR 0039): nl comes first,
    // so the visible title and the type label stay Dutch — only the interface texts follow the
    // page language.
    assertThat(body).contains("<h1>Organisatie 42</h1>");
  }

  @Test
  void theGermanBundleTranslatesTheRemainingTexts() throws Exception {
    String body = htmlOf(DOCUMENT + "?lang=de");
    assertThat(body)
        .contains("lang=\"de\"")
        .contains("<p>\n        Typ: <span>Organisatie</span>\n      </p>")
        .contains(">Auf der Karte anzeigen</a>")
        .contains("<h2>Listen</h2>")
        .contains("<h2>Eingehende Beziehungen</h2>")
        .contains("<h2>Auch verfügbar als</h2>")
        .contains("Lizenz: <a href=\"" + LICENCE + "\">")
        .doesNotContain("View on map")
        .doesNotContain("<h2>Lists</h2>")
        .doesNotContain("<h2>Incoming relations</h2>")
        .doesNotContain("<h2>Also available as</h2>")
        .doesNotContain("Type: <span>")
        .doesNotContain("Licence: <a");
  }

  @Test
  void aLanguageWithoutABundleKeepsTheCurrentWords() throws Exception {
    // Feature 089 (ADR 0117, decision 3; AC-1.5): ?lang= is validated against the tenant's offered
    // languages. en is offered but ships no bundle, so it falls back to the base bundle and its
    // page carries the current words, byte-identical to before. (es is well-formed but not offered
    // by this tenant, so it is ignored and falls back to the default — pinned in
    // LanguageNegotiatorTest and MultilingualInterfaceTextsIntegrationTest.)
    for (String language : new String[] {"en"}) {
      MvcResult result =
          mockMvc
              .perform(
                  get(DOCUMENT + "?lang=" + language)
                      .with(serverName("data.example.org"))
                      .header("Accept", "text/html"))
              .andExpect(status().isOk())
              .andExpect(header().string("Content-Language", language))
              .andReturn();
      String body = bodyOf(result);
      assertThat(body).contains("lang=\"" + language + "\"");
      assertCurrentWords(body);
    }
  }

  @Test
  void theAcceptLanguageHeaderNegotiatesTheRemainingTexts() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .header("Accept-Language", "fr-BE, nl;q=0.5"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "fr"))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains(">Voir sur la carte</a>").contains("<h2>Listes</h2>");
    // A header-negotiated language adds Vary: Accept-Language, as in ADR 0039.
    assertThat(result.getResponse().getHeaderValues("Vary").toString()).contains("Accept-Language");
  }

  @Test
  void theListPageRendersTheDutchWords() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch words on purpose.
    String body = htmlOfList(null);
    assertThat(body)
        .contains("<h2>Collectie</h2>")
        .contains("Doorzoek deze lijst: <input type=\"search\" name=\"_search\"")
        .contains("<button type=\"submit\">Zoeken</button>")
        .doesNotContain("<h2>Collection</h2>")
        .doesNotContain("Search this list:")
        .doesNotContain(">Search</button>")
        .doesNotContain("Rechercher")
        .doesNotContain("Kollektion")
        .doesNotContain("Suchen");
  }

  @Test
  void theListPageTranslatesItsTexts() throws Exception {
    String french = htmlOfList("fr");
    assertThat(french)
        .contains("lang=\"fr\"")
        // "Collection" is the same word in French.
        .contains("<h2>Collection</h2>")
        .contains("Rechercher dans cette liste: <input type=\"search\" name=\"_search\"")
        .contains("<button type=\"submit\">Rechercher</button>")
        .doesNotContain("Search this list:")
        .doesNotContain(">Search</button>");

    String german = htmlOfList("de");
    assertThat(german)
        .contains("lang=\"de\"")
        .contains("<h2>Kollektion</h2>")
        .contains("Diese Liste durchsuchen: <input type=\"search\" name=\"_search\"")
        .contains("<button type=\"submit\">Suchen</button>")
        .doesNotContain("<h2>Collection</h2>")
        .doesNotContain("Search this list:");

    // A language without a bundle falls back to the current words. Feature 089 (AC-1.5): en is
    // offered but ships no bundle; es is not offered and would fall back to the default instead.
    assertThat(htmlOfList("en"))
        .contains("<h2>Collection</h2>")
        .contains("Search this list: <input type=\"search\" name=\"_search\"")
        .contains("<button type=\"submit\">Search</button>");
  }

  @Test
  void theHierarchyBlockTranslatesItsHeading() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch word on purpose — "Hiërarchie"
    // is the one non-ASCII Dutch word, decoded as UTF-8 by bodyOf.
    String dutch = htmlOf(SCHEME_DOCUMENT);
    assertThat(dutch)
        .contains("<h2>Hiërarchie</h2>")
        .contains("Topconcept")
        .doesNotContain("<h2>Hierarchy</h2>");

    String french = htmlOf(SCHEME_DOCUMENT + "?lang=fr");
    assertThat(french)
        .contains("<h2>Hiérarchie</h2>")
        .contains("Topconcept")
        .doesNotContain("<h2>Hierarchy</h2>");

    String german = htmlOf(SCHEME_DOCUMENT + "?lang=de");
    assertThat(german)
        .contains("<h2>Hierarchie</h2>")
        .contains("Topconcept")
        .doesNotContain("<h2>Hierarchy</h2>");

    // Feature 089 (AC-1.5): en is offered but ships no bundle, so it renders the base word.
    assertThat(htmlOf(SCHEME_DOCUMENT + "?lang=en")).contains("<h2>Hierarchy</h2>");
  }

  @Test
  void theFragmentsBlockTranslatesItsHeading() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch words on purpose.
    String dutch = htmlOf(NS_DOCUMENT);
    assertThat(dutch)
        .contains("<h2>Fragmenten</h2>")
        // The per-term banner of features 068/072 follows the page language too.
        .contains(" (Status: <span><span>ja</span></span>")
        .contains("; Opvolger: <a href=\"" + BASE + "/ns/co#term1\">Term een</a>")
        .doesNotContain("<h2>Fragments</h2>")
        .doesNotContain("<span>yes</span>");

    String french = htmlOf(NS_DOCUMENT + "?lang=fr");
    assertThat(french)
        // "Fragments" is the same word in French; the per-term banner follows the page language.
        .contains("<h2>Fragments</h2>")
        .contains(" (Statut: <span><span>oui</span></span>")
        .contains("; Successeur: <a href=\"" + BASE + "/ns/co#term1\">Term een</a>")
        .doesNotContain(" (Status: ");

    String german = htmlOf(NS_DOCUMENT + "?lang=de");
    assertThat(german)
        .contains("<h2>Fragmente</h2>")
        .contains(" (Status: <span><span>Ja</span></span>")
        .contains("; Nachfolger: <a href=\"" + BASE + "/ns/co#term1\">Term een</a>")
        .doesNotContain("<h2>Fragments</h2>");

    // Feature 089 (AC-1.5): en is offered but ships no bundle, so it renders the base words.
    assertThat(htmlOf(NS_DOCUMENT + "?lang=en"))
        .contains("<h2>Fragments</h2>")
        .contains(" (Status: ");
  }

  @Test
  void theCompactLayoutTranslatesItsTexts() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch words on purpose; "Type:" is
    // identical in Dutch, "Licence:" becomes "Licentie:".
    String dutch = htmlOf(COMPACT_DOCUMENT);
    assertThat(dutch)
        .contains("class=\"description-compact\"")
        .contains("<p>\n        Type: <span>Organisatie</span>\n      </p>")
        .contains("Licentie: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Licence: <a");

    // The compact labels are the same words in French as in the base bundle; the page language
    // still shows in the lang attribute and the Content-Language header.
    MvcResult frenchResult =
        mockMvc
            .perform(
                get(COMPACT_DOCUMENT + "?lang=fr")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "fr"))
            .andReturn();
    String french = bodyOf(frenchResult);
    assertThat(french)
        .contains("lang=\"fr\"")
        .contains("class=\"description-compact\"")
        .contains("<p>\n        Type: <span>Organisatie</span>\n      </p>")
        .contains("Licence: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Typ:")
        .doesNotContain("Lizenz:");

    String german = htmlOf(COMPACT_DOCUMENT + "?lang=de");
    assertThat(german)
        .contains("class=\"description-compact\"")
        .contains("<p>\n        Typ: <span>Organisatie</span>\n      </p>")
        .contains("Lizenz: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Type: <span>")
        .doesNotContain("Licence: <a");
  }

  @Test
  void theCompactLayoutTranslatesTheFragmentsHeading() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch word on purpose.
    assertThat(htmlOf(COMPACT_NS_DOCUMENT))
        .contains("class=\"description-compact\"")
        .contains("<h2>Fragmenten</h2>")
        .contains(" (Status: ")
        .doesNotContain("<h2>Fragments</h2>");

    assertThat(htmlOf(COMPACT_NS_DOCUMENT + "?lang=fr"))
        .contains("class=\"description-compact\"")
        .contains("<h2>Fragments</h2>")
        .contains(" (Statut: ")
        .doesNotContain(" (Status: ");

    assertThat(htmlOf(COMPACT_NS_DOCUMENT + "?lang=de"))
        .contains("class=\"description-compact\"")
        .contains("<h2>Fragmente</h2>")
        .contains(" (Status: ")
        .contains("; Nachfolger: ")
        .doesNotContain("<h2>Fragments</h2>");
  }

  @Test
  void rdfResponsesAreUnaffected() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/turtle"))
            .andExpect(status().isOk())
            .andExpect(header().doesNotExist("Content-Language"))
            .andReturn();
    String body = bodyOf(result);
    // The RDF answer keeps the data as it is: the lexical forms and every language tag, no
    // interface texts.
    assertThat(body).contains("Organisatie 42").contains("POINT(1 2)");
    assertThat(body)
        .doesNotContain("View on map")
        .doesNotContain("Voir sur la carte")
        .doesNotContain("Listes")
        .doesNotContain("Typ:")
        .doesNotContain("Lizenz:")
        .doesNotContain("Rechercher");
  }
}
