package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchHit;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed texts of the remaining
 * templates — the collection, front page, portal, search, editor and error pages — follow the
 * negotiated page language ({@code ?lang=}, then {@code Accept-Language}, then the tenant's
 * default) through the same module-local resource bundles as the interface texts of features 072
 * and 074, carried on each handler's model as the {@code texts} map.
 *
 * <p>The tenant offers {@code nl, en, fr, de}; bundles ship for {@code fr}, {@code de} and — since
 * feature 078 (ADR 0106) — {@code nl}. The data labels keep following the tenant's language
 * priority (ADR 0039) — only the interface texts follow the page language. Feature 078 decided by
 * the product owner that the default language renders Dutch on purpose, so the pins of the default
 * language assert the Dutch words; a page in a language without a bundle still renders the base
 * bundle's words, byte-identical to before feature 084 — pinned here on the exact byte sequences,
 * and verified directly by rendering every page before and after the change and diffing the output.
 *
 * <p>Feature 089 (ADR 0117, decision 3; AC-1.5) validates {@code ?lang=} against the tenant's
 * offered languages, so the base-fallback pins below use {@code en} — offered but shipping no
 * bundle — instead of {@code es}: {@code es} is well-formed but not offered by this tenant, so it
 * is now ignored and falls back to the default language instead of reaching the page. The {@code
 * es}/{@code en}/{@code qaa} pins on a tenant that offers no languages are unaffected (AC-1.6).
 *
 * <p>The editor's multi-line introduction paragraph, its sources-list item (its word holds an
 * apostrophe, which {@code th:text} escapes) and its client-side script strings stay fixed in this
 * phase (ADR 0112, decision 4); the tests pin that they stay English in every language. The error
 * page newly negotiates the page language — its template hardcoded {@code lang="nl"} before — so
 * its {@code lang} attribute follows the negotiated language while its words render byte-identical
 * for a language without a bundle.
 */
@SpringBootTest(
    classes = InterfaceTextsRemainingTemplatesIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class InterfaceTextsRemainingTemplatesIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String LICENCE = "https://example.org/licence";
  private static final String COLLECTION = "/collection/skos/test";
  private static final String EMPTY_COLLECTION = "/collection/skos/empty";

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
                  new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.PORTAL, "/portal", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      "/collection/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SEARCH, "/search", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of("skos", SKOS),
              // The licence of the dataset, shown in the footer of the HTML pages (FR-META-02).
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  "An example dataset",
                  null,
                  URI.create(LICENCE),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of(),
              // The tenant offers four languages; interface-texts bundles ship for fr, de and nl.
              List.of("nl", "en", "fr", "de"),
              List.of(
                  new TenantConfiguration.ExampleQuery(
                      "Count by type",
                      "Count all types",
                      "SELECT ?type (COUNT(*) AS ?n) WHERE { ?s a ?type } GROUP BY ?type")),
              // One front-page block; the stub query port fails every query, so the block shows
              // its failure note while the links still render.
              List.of(
                  new TenantConfiguration.Block(
                      "Catalogues", "SELECT * WHERE { ?s ?p ?o } LIMIT 5", 5)),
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
              new TenantConfiguration.SearchSettings(null, 50, List.of(), 10),
              null,
              null,
              new TenantConfiguration.QueryEditor(true, null, null),
              null,
              null);
      // A tenant with a search endpoint but no data source and no search port: search is
      // unavailable and the page says so (feature 035, ADR 0062).
      TenantConfiguration withoutStore =
          new TenantConfiguration(
              "empty",
              URI.create("https://empty.example.org"),
              "empty.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SEARCH, "/search", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              null,
              null,
              Map.of(),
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
      return new WebAdapterConfiguration(List.of(example, withoutStore), List.of());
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
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            throw new UnsupportedOperationException("stub: no query answers");
          };
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
    }

    @Bean
    Map<String, SearchPort> searchPorts() {
      SearchPort port =
          (userContext, keyword, timeout, maxResults) -> {
            if (keyword.contains("broken")) {
              throw new RuntimeException("store exploded");
            }
            if (!keyword.contains("catalogue")) {
              return List.of();
            }
            return List.of(
                new SearchHit(BASE + "/id/catalogus/1", "Catalogue one"),
                new SearchHit(BASE + "/id/catalogus/2", null));
          };
      return Map.of("example:/search", port);
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        SimpleRDF rdf = new SimpleRDF();
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        if (spResource.localid().equals("test") || spResource.localid().equals("empty")) {
          Graph graph = rdf.createGraph();
          IRI root = rdf.createIRI(rootUri);
          IRI label = rdf.createIRI(LABEL);
          graph.add(root, label, rdf.createLiteral("Testcollectie", "nl"));
          if (spResource.localid().equals("test")) {
            IRI member = rdf.createIRI(SKOS + "member");
            graph.add(root, member, rdf.createIRI(BASE + "/id/concept/a"));
            graph.add(
                rdf.createIRI(BASE + "/id/concept/a"), label, rdf.createLiteral("Lid A", "nl"));
            graph.add(root, member, rdf.createIRI(BASE + "/id/concept/b"));
            graph.add(
                rdf.createIRI(BASE + "/id/concept/b"), label, rdf.createLiteral("Lid B", "nl"));
          }
          return graph;
        }
        throw new ResourceNotFoundException(spResource);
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
   * mojibake every non-ASCII translation — the bytes are decoded as UTF-8 here.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  private String htmlOf(String url) throws Exception {
    return htmlOf(url, "data.example.org", null);
  }

  private String htmlOf(String url, String host, String language) throws Exception {
    MockHttpServletRequestBuilder request =
        get(url).with(serverName(host)).header("Accept", "text/html");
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

  @Test
  void theCollectionPageTranslatesItsTexts() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch words on purpose.
    String dutch = htmlOf(COLLECTION);
    assertThat(dutch)
        .contains("lang=\"nl\"")
        .contains("        <h2>Leden</h2>")
        .contains("      Licentie: <a href=\"" + LICENCE + "\">")
        .doesNotContain("<h2>Members</h2>")
        .doesNotContain("Licence:")
        .doesNotContain("Membres")
        .doesNotContain("Mitglieder");

    String french = htmlOf(COLLECTION, "data.example.org", "fr");
    assertThat(french)
        .contains("lang=\"fr\"")
        .contains("        <h2>Membres</h2>")
        // "Licence:" is the same word in French as in the base bundle.
        .contains("      Licence: <a href=\"" + LICENCE + "\">")
        .doesNotContain("<h2>Members</h2>")
        .doesNotContain("Leden")
        .doesNotContain("Mitglieder")
        .doesNotContain("Licentie:")
        .doesNotContain("Lizenz:");

    String german = htmlOf(COLLECTION, "data.example.org", "de");
    assertThat(german)
        .contains("lang=\"de\"")
        .contains("        <h2>Mitglieder</h2>")
        .contains("      Lizenz: <a href=\"" + LICENCE + "\">")
        .doesNotContain("<h2>Members</h2>")
        .doesNotContain("Leden")
        .doesNotContain("Membres");

    // A language without a bundle falls back to the base bundle: the current words, byte-identical
    // to before feature 084.
    String english = htmlOf(COLLECTION, "data.example.org", "en");
    assertThat(english)
        .contains("lang=\"en\"")
        .contains("        <h2>Members</h2>")
        .contains("      Licence: <a href=\"" + LICENCE + "\">" + LICENCE + "</a>")
        .doesNotContain("Leden")
        .doesNotContain("Membres")
        .doesNotContain("Mitglieder")
        .doesNotContain("Licentie:")
        .doesNotContain("Lizenz:");
  }

  @Test
  void theEmptyCollectionPageTranslatesItsNote() throws Exception {
    assertThat(htmlOf(EMPTY_COLLECTION))
        .contains("        <p>Deze collectie heeft geen leden.</p>")
        .doesNotContain("This collection has no members.");
    assertThat(htmlOf(EMPTY_COLLECTION, "data.example.org", "fr"))
        .contains("        <p>Cette collection n’a pas de membres.</p>")
        .doesNotContain("This collection has no members.");
    assertThat(htmlOf(EMPTY_COLLECTION, "data.example.org", "de"))
        .contains("        <p>Diese Kollektion hat keine Mitglieder.</p>")
        .doesNotContain("This collection has no members.");
    // The base fallback keeps the current word, byte-identical.
    assertThat(htmlOf(EMPTY_COLLECTION, "data.example.org", "en"))
        .contains("        <p>This collection has no members.</p>")
        .doesNotContain("geen leden");
  }

  @Test
  void theFrontPageTranslatesItsTexts() throws Exception {
    String dutch = htmlOf("/");
    assertThat(dutch)
        .contains("lang=\"nl\"")
        .contains(">Datasetbeschrijving</a>")
        .contains(">Documenten</a>")
        .contains(">SPARQL-endpoint</a>")
        // The example's own name is tenant data and stays as configured.
        .contains(">Voorbeeld: Count by type</a>")
        .contains("        <p>Kon niet worden geladen.</p>")
        .contains("      Licentie: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Dataset description")
        .doesNotContain(">Documents</a>")
        .doesNotContain("SPARQL endpoint")
        .doesNotContain("Example: Count by type")
        .doesNotContain("Could not be loaded")
        .doesNotContain("Licence:");

    String french = htmlOf("/", "data.example.org", "fr");
    assertThat(french)
        .contains("lang=\"fr\"")
        .contains(">Description du jeu de données</a>")
        // "Documents" is the same word in French as in the base bundle.
        .contains(">Documents</a>")
        .contains(">Point d’accès SPARQL</a>")
        .contains(">Exemple: Count by type</a>")
        .contains("        <p>N’a pas pu être chargé.</p>")
        .contains("      Licence: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Datasetbeschrijving")
        .doesNotContain("Documenten")
        .doesNotContain("Kon niet worden geladen")
        .doesNotContain("Konnte nicht geladen")
        .doesNotContain("Licentie:")
        .doesNotContain("Lizenz:");

    String german = htmlOf("/", "data.example.org", "de");
    assertThat(german)
        .contains("lang=\"de\"")
        .contains(">Datasetbeschreibung</a>")
        .contains(">Dokumente</a>")
        .contains(">SPARQL-Endpunkt</a>")
        .contains(">Beispiel: Count by type</a>")
        .contains("        <p>Konnte nicht geladen werden.</p>")
        .contains("      Lizenz: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Dataset description")
        .doesNotContain("Could not be loaded")
        .doesNotContain("Licence:");

    // The base fallback keeps the current words, byte-identical to before feature 084.
    String english = htmlOf("/", "data.example.org", "en");
    assertThat(english)
        .contains("lang=\"en\"")
        .contains(">Dataset description</a>")
        .contains(">Documents</a>")
        .contains(">SPARQL endpoint</a>")
        .contains(">Example: Count by type</a>")
        .contains("        <p>Could not be loaded.</p>")
        .contains("      Licence: <a href=\"" + LICENCE + "\">" + LICENCE + "</a>")
        .doesNotContain("Datasetbeschrijving")
        .doesNotContain("Description du jeu de données")
        .doesNotContain("Kon niet worden geladen")
        .doesNotContain("Konnte nicht geladen");
  }

  @Test
  void thePortalPageTranslatesItsNote() throws Exception {
    assertThat(htmlOf("/portal"))
        .contains(
            "      <p>De domeincatalogus kon niet worden geladen; de geconfigureerde domeinen"
                + " worden getoond.</p>")
        .doesNotContain("The domain catalogue could not be loaded");
    assertThat(htmlOf("/portal", "data.example.org", "fr"))
        .contains(
            "      <p>Le catalogue de domaines n’a pas pu être chargé ; les domaines configurés"
                + " sont affichés.</p>")
        .doesNotContain("The domain catalogue could not be loaded");
    assertThat(htmlOf("/portal", "data.example.org", "de"))
        .contains(
            "      <p>Der Domänenkatalog konnte nicht geladen werden; die konfigurierten Domänen"
                + " werden angezeigt.</p>")
        .doesNotContain("The domain catalogue could not be loaded");
    // The base fallback keeps the current words, byte-identical.
    assertThat(htmlOf("/portal", "data.example.org", "en"))
        .contains(
            "      <p>The domain catalogue could not be loaded; showing the configured domains.</p>")
        .doesNotContain("domeincatalogus")
        .doesNotContain("Domänenkatalog");
  }

  @Test
  void theSearchPageTranslatesItsTexts() throws Exception {
    String dutch = htmlOf("/search?q=catalogue");
    assertThat(dutch)
        .contains("lang=\"nl\"")
        .contains("  <title>Zoeken — Example domain</title>")
        .contains("        <label for=\"q\">Zoeken</label>")
        .contains("        <button type=\"submit\">Zoeken</button>")
        .contains("        <h2>Resultaten voor &quot;catalogue&quot;</h2>")
        .doesNotContain("Search — ")
        .doesNotContain(">Search</")
        .doesNotContain("Results for");

    String french = htmlOf("/search?q=catalogue", "data.example.org", "fr");
    assertThat(french)
        .contains("lang=\"fr\"")
        .contains("  <title>Rechercher — Example domain</title>")
        .contains("        <label for=\"q\">Rechercher</label>")
        .contains("        <button type=\"submit\">Rechercher</button>")
        .contains("        <h2>Résultats pour &quot;catalogue&quot;</h2>")
        .doesNotContain("Zoeken")
        .doesNotContain("Suchen")
        .doesNotContain("Results for");

    String german = htmlOf("/search?q=catalogue", "data.example.org", "de");
    assertThat(german)
        .contains("lang=\"de\"")
        .contains("  <title>Suchen — Example domain</title>")
        .contains("        <label for=\"q\">Suchen</label>")
        .contains("        <button type=\"submit\">Suchen</button>")
        .contains("        <h2>Ergebnisse für &quot;catalogue&quot;</h2>")
        .doesNotContain("Zoeken")
        .doesNotContain("Rechercher")
        .doesNotContain("Results for");

    // The base fallback keeps the current words, byte-identical to before feature 084.
    String english = htmlOf("/search?q=catalogue", "data.example.org", "en");
    assertThat(english)
        .contains("lang=\"en\"")
        .contains("  <title>Search — Example domain</title>")
        .contains("        <label for=\"q\">Search</label>")
        .contains("        <button type=\"submit\">Search</button>")
        .contains("        <h2>Results for &quot;catalogue&quot;</h2>")
        .doesNotContain("Zoeken")
        .doesNotContain("Rechercher")
        .doesNotContain("Suchen");
  }

  @Test
  void theSearchPageTranslatesItsNotes() throws Exception {
    // A failed search.
    assertThat(htmlOf("/search?q=broken"))
        .contains("        <p>De zoekopdracht kon niet worden voltooid.</p>")
        .doesNotContain("Search could not be completed");
    assertThat(htmlOf("/search?q=broken", "data.example.org", "fr"))
        .contains("        <p>La recherche n’a pas pu aboutir.</p>")
        .doesNotContain("Search could not be completed");
    assertThat(htmlOf("/search?q=broken", "data.example.org", "de"))
        .contains("        <p>Die Suche konnte nicht abgeschlossen werden.</p>")
        .doesNotContain("Search could not be completed");
    assertThat(htmlOf("/search?q=broken", "data.example.org", "en"))
        .contains("        <p>Search could not be completed.</p>")
        .doesNotContain("zoekopdracht");

    // A keyword without hits.
    assertThat(htmlOf("/search?q=nothing"))
        .contains("        <p>Geen resultaten.</p>")
        .doesNotContain("No results.");
    assertThat(htmlOf("/search?q=nothing", "data.example.org", "fr"))
        .contains("        <p>Aucun résultat.</p>")
        .doesNotContain("No results.");
    assertThat(htmlOf("/search?q=nothing", "data.example.org", "de"))
        .contains("        <p>Keine Ergebnisse.</p>")
        .doesNotContain("No results.");
    assertThat(htmlOf("/search?q=nothing", "data.example.org", "en"))
        .contains("        <p>No results.</p>")
        .doesNotContain("Geen resultaten");

    // A tenant without a data source: search is unavailable.
    assertThat(htmlOf("/search?q=catalogue", "empty.example.org", null))
        .contains("      <p>Zoeken is niet beschikbaar voor dit domein.</p>")
        .doesNotContain("Search is unavailable");
    assertThat(htmlOf("/search?q=catalogue", "empty.example.org", "fr"))
        .contains("      <p>La recherche n’est pas disponible pour ce domaine.</p>")
        .doesNotContain("Search is unavailable");
    assertThat(htmlOf("/search?q=catalogue", "empty.example.org", "de"))
        .contains("      <p>Die Suche ist für diese Domäne nicht verfügbar.</p>")
        .doesNotContain("Search is unavailable");
    assertThat(htmlOf("/search?q=catalogue", "empty.example.org", "en"))
        .contains("      <p>Search is unavailable for this domain.</p>")
        .doesNotContain("Zoeken is niet");
  }

  @Test
  void theEditorPageTranslatesItsLabels() throws Exception {
    String dutch = htmlOf("/editor");
    assertThat(dutch)
        .contains("lang=\"nl\"")
        .contains("  <title>SPARQL-editor — Example domain</title>")
        .contains("      <h1>Federatieve SPARQL-editor — Example domain</h1>")
        // "Query" is the same word in Dutch as in the base bundle.
        .contains("        <label for=\"query\">Query</label>")
        .contains("        <button id=\"run\" type=\"button\">Uitvoeren</button>")
        .contains("        <h2>Voorbeeldquery’s</h2>")
        .contains("        <p>Kies een voorbeeld om het queryveld in te vullen:</p>")
        .contains("        <h2>Bronnen</h2>")
        .contains(
            "        <p>De query wordt gefedereerd uitgevoerd over deze gepubliceerde bronnen van"
                + " dit domein:</p>")
        .contains("        <h2>Resultaten</h2>")
        .contains("          <p id=\"results-status\">Nog geen query uitgevoerd.</p>")
        .doesNotContain("SPARQL editor — ")
        .doesNotContain("Federated SPARQL editor")
        .doesNotContain(">Run</button>")
        .doesNotContain("Example queries")
        .doesNotContain("No query run yet.");

    String french = htmlOf("/editor", "data.example.org", "fr");
    assertThat(french)
        .contains("lang=\"fr\"")
        .contains("  <title>Éditeur SPARQL — Example domain</title>")
        .contains("      <h1>Éditeur SPARQL fédéré — Example domain</h1>")
        .contains("        <label for=\"query\">Requête</label>")
        .contains("        <button id=\"run\" type=\"button\">Exécuter</button>")
        .contains("        <h2>Exemples de requêtes</h2>")
        .contains("        <p>Choisissez un exemple pour remplir le champ de requête:</p>")
        // "Sources" is the same word in French as in the base bundle.
        .contains("        <h2>Sources</h2>")
        .contains("        <p>La requête est fédérée sur les sources publiées de ce domaine:</p>")
        .contains("        <h2>Résultats</h2>")
        .contains("          <p id=\"results-status\">Aucune requête exécutée pour le moment.</p>")
        .doesNotContain("SPARQL-editor")
        .doesNotContain("Uitvoeren")
        .doesNotContain("Beispielabfragen");

    String german = htmlOf("/editor", "data.example.org", "de");
    assertThat(german)
        .contains("lang=\"de\"")
        .contains("  <title>SPARQL-Editor — Example domain</title>")
        .contains("      <h1>Föderierter SPARQL-Editor — Example domain</h1>")
        .contains("        <label for=\"query\">Abfrage</label>")
        .contains("        <button id=\"run\" type=\"button\">Ausführen</button>")
        .contains("        <h2>Beispielabfragen</h2>")
        .contains("        <p>Wählen Sie ein Beispiel, um das Abfragefeld zu füllen:</p>")
        .contains("        <h2>Quellen</h2>")
        .contains(
            "        <p>Die Abfrage wird föderiert über die veröffentlichten Quellen dieser Domäne"
                + " ausgeführt:</p>")
        .contains("        <h2>Ergebnisse</h2>")
        .contains("          <p id=\"results-status\">Noch keine Abfrage ausgeführt.</p>")
        .doesNotContain("SPARQL editor — ")
        .doesNotContain("Uitvoeren")
        .doesNotContain("Exécuter");

    // The base fallback keeps the current words, byte-identical to before feature 084.
    String english = htmlOf("/editor", "data.example.org", "en");
    assertThat(english)
        .contains("lang=\"en\"")
        .contains("  <title>SPARQL editor — Example domain</title>")
        .contains("      <h1>Federated SPARQL editor — Example domain</h1>")
        .contains("        <label for=\"query\">Query</label>")
        .contains("        <button id=\"run\" type=\"button\">Run</button>")
        .contains("        <h2>Example queries</h2>")
        .contains("        <p>Choose an example to fill the query textarea:</p>")
        .contains("        <h2>Sources</h2>")
        .contains("        <p>The query federates over these published sources of this domain:</p>")
        .contains("        <h2>Results</h2>")
        .contains("          <p id=\"results-status\">No query run yet.</p>")
        .doesNotContain("SPARQL-editor")
        .doesNotContain("Éditeur")
        .doesNotContain("Uitvoeren");
  }

  @Test
  void theEditorPageKeepsItsFixedProseAndScriptStringsInEveryLanguage() throws Exception {
    // ADR 0112, decision 4: the multi-line introduction paragraph and the sources-list item (its
    // word holds an apostrophe, which th:text escapes) stay fixed in this phase — they read the
    // same in every language. Feature 096 phase 1 (ADR 0124, decision 7) moved the client-side
    // wiring — and with it its script strings — out of the HTML into the external, pinned island
    // script, so the strings no longer appear in the page; they are pinned on the served island
    // file below, one static file that reads the same for every language.
    for (String language : new String[] {null, "fr", "de", "en"}) {
      String body = htmlOf("/editor", "data.example.org", language);
      assertThat(body)
          .as("editor page in %s", language)
          .contains("This editor runs your query in your browser with")
          .contains("— this domain's SPARQL endpoint(s), see the JSON data block")
          .contains("id=\"results-status\"")
          .doesNotContain("Running…")
          .doesNotContain(" result(s).");
    }
    MvcResult island =
        mockMvc
            .perform(
                get("/editor-island/1.0.1/sparql-editor-island.js")
                    .with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(island))
        .as("the extracted wiring strings live on in the pinned island script")
        .contains("Running…")
        .contains(" result(s).")
        .contains("Only SELECT queries are shown in this phase.");
  }

  @Test
  void theErrorPageTranslatesItsTexts() throws Exception {
    // Feature 078 (ADR 0106): the default language renders the Dutch words on purpose. The problem
    // title and detail are the RFC 9457 data the callers pass, not interface texts — they stay.
    MvcResult dutchResult =
        mockMvc
            .perform(
                get("/doc/organisatie/999")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String dutch = bodyOf(dutchResult);
    assertThat(dutch)
        .contains("lang=\"nl\"")
        .contains("<title>404 Not Found</title>")
        .contains("    <p>Aanvraag-id: <span>urn:uuid:")
        .contains("      Licentie: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Request id:")
        .doesNotContain("Licence:");

    String french = htmlOfError("/doc/organisatie/999", "fr");
    assertThat(french)
        .contains("lang=\"fr\"")
        .contains("    <p>Identifiant de requête: <span>urn:uuid:")
        // "Licence:" is the same word in French as in the base bundle.
        .contains("      Licence: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Aanvraag-id:")
        .doesNotContain("Anfrage-ID:");

    String german = htmlOfError("/doc/organisatie/999", "de");
    assertThat(german)
        .contains("lang=\"de\"")
        .contains("    <p>Anfrage-ID: <span>urn:uuid:")
        .contains("      Lizenz: <a href=\"" + LICENCE + "\">")
        .doesNotContain("Request id:")
        .doesNotContain("Aanvraag-id:");

    // A language without a bundle keeps the current words, byte-identical. The error template
    // hardcoded lang="nl" before feature 084; it now negotiates the page language like any other
    // HTML page, so the lang attribute follows the negotiated language (ADR 0112, decision 5).
    String english = htmlOfError("/doc/organisatie/999", "en");
    assertThat(english)
        .contains("lang=\"en\"")
        .contains("    <p>Request id: <span>urn:uuid:")
        .contains("      Licence: <a href=\"" + LICENCE + "\">" + LICENCE + "</a>")
        .doesNotContain("Aanvraag-id:")
        .doesNotContain("Identifiant de requête")
        .doesNotContain("Anfrage-ID:");
  }

  @Test
  void theMethodNotAllowedErrorPageTranslatesItsTextsToo() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post("/")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .queryParam("lang", "fr"))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    assertThat(bodyOf(result))
        .contains("lang=\"fr\"")
        .contains("<title>405 Method Not Allowed</title>")
        .contains("    <p>Identifiant de requête: <span>urn:uuid:")
        .doesNotContain("Request id:");
  }

  @Test
  void theAcceptLanguageHeaderNegotiatesTheTexts() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(COLLECTION)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .header("Accept-Language", "fr-BE, nl;q=0.5"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "fr"))
            .andReturn();
    assertThat(bodyOf(result)).contains("        <h2>Membres</h2>");
    // A header-negotiated language adds Vary: Accept-Language, as in ADR 0039.
    assertThat(result.getResponse().getHeaderValues("Vary").toString()).contains("Accept-Language");
  }

  @Test
  void rdfResponsesAreUnaffected() throws Exception {
    // The RDF answers carry the data as it is: no interface texts in any language.
    for (String url : new String[] {"/", "/portal", COLLECTION, "/search?q=catalogue"}) {
      MvcResult result =
          mockMvc
              .perform(
                  get(url).with(serverName("data.example.org")).header("Accept", "text/turtle"))
              .andExpect(status().isOk())
              .andExpect(header().doesNotExist("Content-Language"))
              .andReturn();
      String body = bodyOf(result);
      assertThat(body)
          .as("RDF answer of %s", url)
          .doesNotContain("Leden")
          .doesNotContain("Membres")
          .doesNotContain("Mitglieder")
          .doesNotContain("Dataset description")
          .doesNotContain("Datasetbeschrijving")
          .doesNotContain("Results for")
          .doesNotContain("Resultaten voor")
          .doesNotContain("Licentie:")
          .doesNotContain("Lizenz:")
          .doesNotContain("Aanvraag-id:");
    }
  }

  /** The HTML error page of an unknown document, in the given page language. */
  private String htmlOfError(String url, String language) throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(url)
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html")
                    .queryParam("lang", language))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    return bodyOf(result);
  }
}
