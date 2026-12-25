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
 * Feature 072 (FR-HTML-12, phase 2, ADR 0100): the interface texts of the HTML pages — the {@code
 * boolean} renderer's yes/no and the status and successor labels of the status banner, on the
 * document-level banner and on the per-term banner of a hash-URI document — follow the negotiated
 * page language ({@code ?lang=}, then {@code Accept-Language}, then the tenant's default) instead
 * of being fixed. The texts come from the module-local resource bundles {@code
 * interface-texts*.properties}; the base bundle holds the words the pages showed before feature
 * 072.
 *
 * <p>The tenant offers {@code nl, en, fr, de}; bundles ship for {@code fr}, {@code de} and — since
 * feature 078 (ADR 0106) — {@code nl}. The data labels keep following the tenant's language
 * priority (ADR 0039) — only the interface texts follow the page language. Feature 078 decided by
 * the product owner that the default language renders Dutch on purpose, so the pins of the default
 * language assert the exact byte sequences of the Dutch words; a page in a language without a
 * bundle still renders the base bundle's words, byte-identical to before feature 072.
 */
@SpringBootTest(
    classes = MultilingualInterfaceTextsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class MultilingualInterfaceTextsIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String COMPACT_DOCUMENT = "/doc/organisatie/43";
  private static final String NS_DOCUMENT = "/ns/co";
  private static final String LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String OWL_DEPRECATED = "http://www.w3.org/2002/07/owl#deprecated";
  private static final String DCT_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";
  private static final String EX_ACTIVE = "https://example.org/ns/active";
  private static final String XSD = "http://www.w3.org/2001/XMLSchema#";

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
                      null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              // The prefix map expands the shipped default status predicates (owl:deprecated,
              // adms:status, prov:invalidatedAtTime) and the successor predicate
              // (dct:isReplacedBy).
              Map.of(
                  "owl", "http://www.w3.org/2002/07/owl#",
                  "adms", "http://www.w3.org/ns/adms#",
                  "prov", "http://www.w3.org/ns/prov#",
                  "dct", "http://purl.org/dc/terms/",
                  "ex", "https://example.org/ns/"),
              null,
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
              // FR-HTML-03 (feature 028): the compact layout for one resource, so both description
              // templates are exercised.
              new TenantConfiguration.Layouts(
                  List.of(
                      new TenantConfiguration.LayoutRule(
                          "description-compact",
                          null,
                          "https://data\\.example\\.org/id/organisatie/43"))),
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
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI label = rdf.createIRI(LABEL);
        if (EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS.equals(
            spResource.variables().get("describes"))) {
          // The all-fragments mode (ADR 0089): the document resource and its hash-URI terms. #old
          // is withdrawn with a successor in the same document; #term1 is a plain term.
          String document = spResource.variables().get("document");
          graph.add(rdf.createIRI(document), label, rdf.createLiteral("Vocabulaire", "nl"));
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
            // A resource with a boolean value, a status triple and a successor, so the page shows
            // the boolean renderer's word and the status banner in every language.
            graph.add(root, label, rdf.createLiteral("Organisatie " + spResource.localid(), "nl"));
            graph.add(root, label, rdf.createLiteral("Organisation " + spResource.localid(), "en"));
            graph.add(
                root,
                rdf.createIRI(EX_ACTIVE),
                rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
            graph.add(
                root,
                rdf.createIRI(OWL_DEPRECATED),
                rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
            String successorUri = BASE + "/id/organisatie/44";
            graph.add(root, rdf.createIRI(DCT_IS_REPLACED_BY), rdf.createIRI(successorUri));
            graph.add(
                rdf.createIRI(successorUri), label, rdf.createLiteral("Organisatie 44", "nl"));
          }
          case "44" -> graph.add(root, label, rdf.createLiteral("Organisatie 44", "nl"));
          default -> throw new ResourceNotFoundException(spResource);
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
   * The body of a response as text. The HTML answers are written as UTF-8 bytes (the templates
   * declare {@code <meta charset="utf-8">}) while the content type carries no charset parameter, so
   * the mock response's default {@code getContentAsString()} would decode them as ISO-8859-1 and
   * mojibake every non-ASCII translation — the bytes are decoded as UTF-8 here, the pattern feature
   * 074 introduced and feature 078 follows for its Dutch assertions.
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
    // on purpose — the product owner's decision. The boolean renderer's word, in the property row
    // and inside the status banner; "Status:" is identical in Dutch.
    assertThat(body).contains("<span>ja</span>");
    // The exact byte sequences of the Dutch words, pinned like the base-bundle words were before
    // feature 078: the th:block that carries the label adds not one byte around them.
    assertThat(body).contains("<p>Status: <span><span>ja</span></span></p>");
    assertThat(body)
        .contains(
            "<p>Opvolger: <a href=\"" + BASE + "/doc/organisatie/44\">Organisatie 44</a></p>");
    assertThat(body)
        .doesNotContain("<span>yes</span>")
        .doesNotContain("<p>Successor:")
        .doesNotContain("Statut:")
        .doesNotContain("Successeur:")
        .doesNotContain("Nachfolger:")
        .doesNotContain(">oui<")
        .doesNotContain(">Ja<");
  }

  @Test
  void theLangParameterNlRendersTheDutchWords() throws Exception {
    // Feature 078 (ADR 0106): an explicit ?lang=nl negotiates the same language as the default and
    // renders the same Dutch words — the negotiation itself is unchanged.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT + "?lang=nl")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("lang=\"nl\"");
    assertThat(body).contains("<span>ja</span>");
    assertThat(body).contains("<p>Status: <span><span>ja</span></span></p>");
    assertThat(body)
        .contains(
            "<p>Opvolger: <a href=\"" + BASE + "/doc/organisatie/44\">Organisatie 44</a></p>");
  }

  @Test
  void theLangParameterTranslatesTheInterfaceTexts() throws Exception {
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
    // The boolean renderer's word and the banner labels are French.
    assertThat(body).contains("<span>oui</span>");
    assertThat(body).contains("<p>Statut: <span><span>oui</span></span></p>");
    assertThat(body)
        .contains(
            "<p>Successeur: <a href=\"" + BASE + "/doc/organisatie/44\">Organisatie 44</a></p>");
    assertThat(body).doesNotContain("<span>yes</span>").doesNotContain("<p>Status:");
    // The data labels keep following the tenant's language priority (ADR 0039): nl comes first,
    // so the visible title stays Dutch — only the interface texts follow the page language.
    assertThat(body).contains("<h1>Organisatie 42</h1>");
  }

  @Test
  void theGermanBundleTranslatesTheInterfaceTexts() throws Exception {
    String body = htmlOf(DOCUMENT + "?lang=de");
    assertThat(body).contains("lang=\"de\"");
    assertThat(body).contains("<span>Ja</span>");
    // "Status:" is the same word in German; it comes from the de bundle all the same.
    assertThat(body).contains("<p>Status: <span><span>Ja</span></span></p>");
    assertThat(body)
        .contains(
            "<p>Nachfolger: <a href=\"" + BASE + "/doc/organisatie/44\">Organisatie 44</a></p>");
    assertThat(body).doesNotContain("<span>yes</span>").doesNotContain("Statut:");
  }

  @Test
  void theAcceptLanguageHeaderNegotiatesTheInterfaceTexts() throws Exception {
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
    assertThat(body).contains("<span>oui</span>").contains("<p>Statut: ");
    // A header-negotiated language adds Vary: Accept-Language, as in ADR 0039.
    assertThat(result.getResponse().getHeaderValues("Vary").toString()).contains("Accept-Language");
  }

  @Test
  void aLanguageWithoutABundleKeepsTheCurrentWords() throws Exception {
    // Feature 089 (ADR 0117, decision 3; AC-1.5): ?lang= is now validated against the tenant's
    // offered languages. en is offered but ships no bundle, so it falls back to the base bundle
    // and its page carries the current words, byte-identical to before. (es is well-formed but not
    // offered by this tenant, so it no longer reaches the page — see the validation test below.)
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
      assertThat(body).contains("<span>yes</span>");
      assertThat(body).contains("<p>Status: <span><span>yes</span></span></p>");
      assertThat(body)
          .contains(
              "<p>Successor: <a href=\"" + BASE + "/doc/organisatie/44\">Organisatie 44</a></p>");
      assertThat(body).doesNotContain("Statut:").doesNotContain("Nachfolger:");
    }
  }

  @Test
  void theLangParameterIsValidatedBeforeItIsReflected() throws Exception {
    // AC-1.5: es is well-formed but not offered by this tenant (nl,en,fr,de), so it is ignored and
    // negotiation falls back to the tenant's default nl — the value never reaches lang or
    // Content-Language, and the page renders the default language's Dutch words.
    MvcResult unoffered =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .param("lang", "es"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    assertThat(bodyOf(unoffered)).contains("lang=\"nl\"").contains("<span>ja</span>");

    // AC-1.5: a regional tag resolves to its offered base language — nl-BE falls back to nl.
    MvcResult regional =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .param("lang", "nl-BE"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    assertThat(bodyOf(regional)).contains("lang=\"nl\"");

    // AC-1.4: an ill-formed tag is ignored and negotiation continues with the tenant's default.
    MvcResult illFormed =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .param("lang", "<script>"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    assertThat(bodyOf(illFormed)).contains("lang=\"nl\"").doesNotContain("<script>");
  }

  @Test
  void theCompactLayoutTranslatesTheInterfaceTextsToo() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch words on purpose.
    String defaultBody = htmlOf(COMPACT_DOCUMENT);
    assertThat(defaultBody).contains("class=\"description-compact\"");
    assertThat(defaultBody).contains("<p>Status: <span><span>ja</span></span></p>");
    assertThat(defaultBody)
        .contains(
            "<p>Opvolger: <a href=\"" + BASE + "/doc/organisatie/44\">Organisatie 44</a></p>");

    String frenchBody = htmlOf(COMPACT_DOCUMENT + "?lang=fr");
    assertThat(frenchBody).contains("class=\"description-compact\"");
    assertThat(frenchBody).contains("<p>Statut: <span><span>oui</span></span></p>");
    assertThat(frenchBody)
        .contains(
            "<p>Successeur: <a href=\"" + BASE + "/doc/organisatie/44\">Organisatie 44</a></p>");
    assertThat(frenchBody).doesNotContain("<p>Status:");
  }

  @Test
  void thePerTermBannerRendersTheDutchWordsByDefault() throws Exception {
    String body = htmlOf(NS_DOCUMENT);
    // Feature 078 (ADR 0106): the withdrawn term #old shows its per-term banner with the Dutch
    // words; the exact bytes around the labels are pinned like the base-bundle words were before
    // feature 078. "Status:" is identical in Dutch.
    assertThat(body)
        .contains("class=\"fragment-status\"> (Status: <span><span>ja</span></span>")
        .contains("; Opvolger: <a href=\"" + BASE + "/ns/co#term1\">Term een</a>");
    // The plain term #term1 carries no banner and renders byte-identical: not one byte added.
    assertThat(body)
        .contains(
            "<li>\n            <a href=\"" + BASE + "/ns/co#term1\">Term een</a>\n          </li>");
  }

  @Test
  void thePerTermBannerFollowsTheNegotiatedLanguage() throws Exception {
    String body = htmlOf(NS_DOCUMENT + "?lang=fr");
    assertThat(body).contains("lang=\"fr\"");
    assertThat(body)
        .contains("class=\"fragment-status\"> (Statut: <span><span>oui</span></span>")
        .contains("; Successeur: <a href=\"" + BASE + "/ns/co#term1\">Term een</a>");
    // The term's own label keeps following the tenant's language priority (ADR 0039).
    assertThat(body).contains("<a href=\"" + BASE + "/ns/co#old\">Oude term</a>");
    assertThat(body).doesNotContain(" (Status: ");
  }

  @Test
  void theDescriptionPageNamesItsNavigationLandmarks() throws Exception {
    // Feature 089 (ADR 0117, decision 4; AC-3.2/AC-3.3, AC-4.1): a page with a navigation landmark
    // names it, so the landmark is distinguishable to assistive technology. The hash-URI document
    // renders the fragments landmark; the shared jsoup assertions verify it carries an accessible
    // name (and that the page otherwise satisfies the structural rules).
    MvcResult result =
        mockMvc
            .perform(
                get(NS_DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    // A landmark is actually rendered, so the naming assertion is not vacuous.
    assertThat(bodyOf(result)).contains("<nav");
    HtmlStructureAsserts.assertAccessiblePage(result);
    HtmlStructureAsserts.assertNamedLandmarks(result);
    HtmlStructureAsserts.assertTableStructure(result);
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
    String body = result.getResponse().getContentAsString();
    // The RDF answer keeps the data as it is: the lexical forms and every language tag, no
    // interface texts.
    assertThat(body).contains("Organisatie 42").contains("true");
    assertThat(body)
        .doesNotContain("Statut:")
        .doesNotContain("Successeur:")
        .doesNotContain("oui")
        .doesNotContain(">yes<");
  }
}
