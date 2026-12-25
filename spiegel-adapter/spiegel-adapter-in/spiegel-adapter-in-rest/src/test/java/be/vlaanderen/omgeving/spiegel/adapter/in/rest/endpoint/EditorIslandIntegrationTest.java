package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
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
 * Feature 096, phase 1 (ADR 0124, spec 096): the SPARQL editor island — a self-built, progressively
 * enhanced editor on a pinned, self-hosted CodeMirror 6 bundle, served from SPieGeL's own host
 * through the existing {@code static} endpoint machinery, with a strict CSP and a documented
 * Esc-then-Tab keyboard escape hatch.
 *
 * <p>These tests pin the phase-1 contract: the vendored island script and its licence notice are
 * served per tenant with immutable caching (AC-2.1, AC-3.1); the {@code /sparql} page references
 * exactly one external island script and no inline executable script, carries the island markup
 * (label id, hidden escape-hatch help, hidden prefix-insertion control, inert JSON data blocks for
 * prefixes and examples) and keeps its no-JavaScript form byte-compatible (AC-1.1, AC-2.1, AC-3.3,
 * AC-3.5, AC-6.1); the island chrome texts resolve through the {@link InterfaceTexts} bundles in
 * the negotiated language (AC-4.3, AC-5.3, RP-12); running a query keeps the server-side contract
 * (AC-7.1–7.3); and the {@code /editor} page loses its inline wiring script and its {@code
 * 'unsafe-inline'} CSP deviation while keeping its no-JavaScript contract (AC-3.2, AC-3.3, AC-8.3).
 */
@SpringBootTest(
    classes = EditorIslandIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class EditorIslandIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String FEDERATED_BASE = "https://federated.example.org";
  private static final String SPARQL = "/sparql";
  private static final String ISLAND_PATH = "/editor-island/1.0.1/sparql-editor-island.js";
  private static final String ISLAND_URL = BASE + ISLAND_PATH;
  private static final String NOTICE_PATH = "/editor-island/1.0.1/NOTICE.txt";
  private static final String EXAMPLE_QUERY = "SELECT ?s WHERE { ?s a ?type } LIMIT 10";
  private static final String NASTY_QUERY =
      "SELECT ?s WHERE { ?s <http://example.org/p> \"quoted\" }\nLIMIT 5";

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
      // A tenant with a SPARQL endpoint, prefixes and example queries, but no query-editor.
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of("skos", "http://www.w3.org/2004/02/skos/core#"),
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
              List.of("nl", "en", "fr", "de"),
              List.of(
                  new TenantConfiguration.ExampleQuery(
                      "Count by type", "Count the resources per type.", EXAMPLE_QUERY),
                  new TenantConfiguration.ExampleQuery(
                      "Nasty <example> & \"quotes\"", "Escaping check.", NASTY_QUERY)),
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
      // A tenant that enables the federated query editor with the pinned default Comunica version.
      TenantConfiguration federated =
          new TenantConfiguration(
              "federated",
              URI.create(FEDERATED_BASE),
              "federated.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Federated domain", null, null, null, null, null, null, null),
              "store",
              Map.of(),
              List.of("nl", "en"),
              List.of(
                  new TenantConfiguration.ExampleQuery(
                      "All triples",
                      "Every triple, 25 at a time",
                      "SELECT ?s ?p ?o WHERE { ?s ?p ?o } LIMIT 25"),
                  new TenantConfiguration.ExampleQuery(
                      "Classes", null, "SELECT DISTINCT ?class WHERE { ?s a ?class }")),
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
              new TenantConfiguration.QueryEditor(true, null, null),
              null,
              null);
      return new WebAdapterConfiguration(List.of(example, federated), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            if (query.contains("ASK")) {
              return QueryResult.ask(true);
            }
            SimpleRDF rdf = new SimpleRDF();
            Map<String, org.apache.commons.rdf.api.RDFTerm> row = new java.util.LinkedHashMap<>();
            row.put("s", rdf.createIRI(BASE + "/id/organisatie/42"));
            row.put("label", rdf.createLiteral("Organisatie 42", "nl"));
            return QueryResult.select(List.of(row));
          };
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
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
    be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        throw new be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException(
            spResource);
      };
    }
  }

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  private String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  // --- The vendored island script and its licence notice (AC-2.1, ADR 0124 decision 6) ---

  @Test
  void islandScriptIsServedFromTheTenantsOwnHostWithImmutableCaching() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(ISLAND_PATH).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/javascript"))
            .andExpect(header().string("Cache-Control", "public, max-age=31536000, immutable"))
            .andReturn();
    // The vendored, pinned bundle: one self-hosted file, no CDN.
    assertThat(bodyOf(result))
        .contains("editor-island-host")
        .contains("aria-labelledby")
        // CodeMirror 6's native Escape-then-Tab hatch (WCAG 2.1.2), verified in the browser
        // evidence; the minified bundle keeps the behaviour, not the import names.
        .contains("tabFocusMode")
        .doesNotContain("https://esm.sh")
        .doesNotContain("prefix.cc");
  }

  @Test
  void islandScriptIsServedOnEveryTenant() throws Exception {
    mockMvc
        .perform(get(ISLAND_PATH).with(serverName("federated.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/javascript"));
  }

  @Test
  void islandLicenceNoticeIsServedNextToTheScript() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(NOTICE_PATH).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(result)).contains("MIT").contains("CodeMirror").contains("1.0.1");
  }

  @Test
  void unknownIslandFileAnswers404() throws Exception {
    mockMvc
        .perform(get("/editor-island/1.0.1/missing.js").with(serverName("data.example.org")))
        .andExpect(status().isNotFound());
  }

  @Test
  void previousIslandPinIsNotServed() throws Exception {
    // A clean artifact must not retain the superseded immutable bundle in target/classes.
    mockMvc
        .perform(
            get("/editor-island/1.0.0/sparql-editor-island.js")
                .with(serverName("data.example.org")))
        .andExpect(status().isNotFound());
  }

  @Test
  void islandPathEscapeIsRefused() throws Exception {
    // The same refusal the existing static endpoint gives (FramedJsonLdIntegrationTest pattern):
    // with the security filter chain on the classpath, the StrictHttpFirewall rejects the
    // non-normalised path with 400 before it reaches the app; the handler-level directory-escape
    // check of StaticEndpointHandler applies to the island route unchanged.
    mockMvc
        .perform(get("/editor-island/..%2F..%2Fsecret.txt").with(serverName("data.example.org")))
        .andExpect(status().isBadRequest());
  }

  @Test
  void islandScriptAnswersHeadWithTheGetContentLengthAndAnEmptyBody() throws Exception {
    MvcResult get =
        mockMvc.perform(get(ISLAND_PATH).with(serverName("data.example.org"))).andReturn();
    MvcResult head =
        mockMvc
            .perform(head(ISLAND_PATH).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(head.getResponse().getContentAsString()).isEmpty();
    assertThat(head.getResponse().getHeader("Content-Length"))
        .isEqualTo(get.getResponse().getHeader("Content-Length"));
  }

  // --- The /sparql page: island markup, strict CSP, no-JavaScript baseline (Stories 1–3, 6) ---

  @Test
  void sparqlPageReferencesExactlyOneExternalIslandScriptAndNoInlineExecutableScript()
      throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    Document document = HtmlStructureAsserts.parse(result);
    // AC-2.1: exactly one external script, the pinned island URL on SPieGeL's own host.
    List<Element> external = document.select("script[src]");
    assertThat(external).as("exactly one external script").hasSize(1);
    assertThat(external.get(0).attr("src")).isEqualTo(ISLAND_URL);
    // AC-3.3/AC-3.5: every other script is an inert JSON data island, and the post-089 guard
    // (with its shrunk exception list) finds no inline executable script.
    for (Element script : document.select("script:not([src])")) {
      assertThat(script.attr("type")).as("inert data island").isEqualTo("application/json");
    }
    HtmlStructureAsserts.assertNoNewInlineScripts(result);
  }

  @Test
  void sparqlPageCarriesTheIslandMarkupFromThePageModel() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    Document document = HtmlStructureAsserts.parse(result);
    // The visible query label carries the id the editor's aria-labelledby references; its text is
    // the bundle word, identical to the word the page showed before feature 096.
    Element label = document.getElementById("query-label");
    assertThat(label).as("the query label carries an id").isNotNull();
    assertThat(label.tagName()).isEqualTo("label");
    assertThat(label.attr("for")).isEqualTo("query");
    assertThat(label.text()).isEqualTo("Query");
    // The escape-hatch help and the prefix-insertion control are server-rendered hidden, so the
    // no-JavaScript page shows no broken controls (AC-2.5); the island reveals and wires them.
    Element help = document.getElementById("editor-help");
    assertThat(help).as("the escape-hatch help exists").isNotNull();
    assertThat(help.hasAttr("hidden")).as("the help is hidden without JavaScript").isTrue();
    assertThat(help.text()).contains("Escape");
    Element prefixButton = document.getElementById("insert-prefixes");
    assertThat(prefixButton).as("the prefix-insertion control exists").isNotNull();
    assertThat(prefixButton.hasAttr("hidden"))
        .as("the prefix control is hidden without JavaScript")
        .isTrue();
    // AC-6.1: prefixes and examples arrive as inert JSON data blocks from the page model.
    Element prefixesData = document.getElementById("prefixes-data");
    assertThat(prefixesData).as("the prefixes JSON data block exists").isNotNull();
    assertThat(prefixesData.attr("type")).isEqualTo("application/json");
    assertThat(prefixesData.data())
        .contains("\"line\":\"PREFIX skos: \\u003Chttp://www.w3.org/2004/02/skos/core#\\u003E\"");
    Element examplesSection = document.getElementById("examples");
    assertThat(examplesSection).as("the examples section carries an id").isNotNull();
    assertThat(document.select("#examples a[data-example]")).hasSize(2);
    Element examplesData = document.getElementById("example-queries");
    assertThat(examplesData).as("the examples JSON data block exists").isNotNull();
    assertThat(examplesData.data()).contains("\"name\":\"Count by type\"");
    // The no-JavaScript form control is untouched.
    Element textarea = document.getElementById("query");
    assertThat(textarea).as("the textarea is still server-rendered").isNotNull();
    assertThat(textarea.attr("name")).isEqualTo("query");
    assertThat(textarea.text()).contains("SELECT ?s WHERE");
  }

  @Test
  void sparqlPageDataBlocksEscapeLikeTheExistingPattern() throws Exception {
    // AC-3.5: literal < and > leave the data block as \u003C/\u003E, quotes and newlines are
    // escaped, so a nasty example cannot break out of its <script> element.
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("Nasty \\u003Cexample\\u003E & \\\"quotes\\\"")
        .contains("\\u003Chttp://example.org/p\\u003E")
        .contains("\\\"quoted\\\"")
        .contains("\\nLIMIT 5")
        .doesNotContain("</script>\" \"");
    Document document = HtmlStructureAsserts.parse(result);
    assertThat(document.getElementById("example-queries").data())
        .doesNotContain("<http://example.org/p>");
  }

  @Test
  void sparqlPageCspIsDefaultSrcSelfPlusScriptSrcSelf() throws Exception {
    // AC-3.1: default-src 'self' plus at most script-src 'self' — no 'unsafe-inline' anywhere.
    mockMvc
        .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isOk())
        .andExpect(
            header().string("Content-Security-Policy", "default-src 'self'; script-src 'self'"));
  }

  @Test
  void sparqlPageKeepsItsNoJavaScriptFormByteCompatible() throws Exception {
    // AC-1.1–1.3: the server-rendered form, prefix list and example links are exactly what
    // feature 014 delivered; the island only adds to them.
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body)
        .contains("<form")
        .contains("name=\"query\"")
        .contains("SELECT ?s WHERE")
        .contains("PREFIX skos: &lt;http://www.w3.org/2004/02/skos/core#&gt;")
        .contains("Count by type")
        .contains(SPARQL + "?query=")
        .contains("<button type=\"submit\">Run</button>");
  }

  @Test
  void sparqlPageIslandTextsFollowTheNegotiatedLanguage() throws Exception {
    // AC-4.3/AC-5.3/RP-12: the island chrome texts come from the InterfaceTexts bundles. The
    // default language nl renders Dutch on purpose; en renders the base bundle; fr and de fall
    // back per key — and island.queryLabel deliberately carries only the word the page already
    // showed, so the visible label stays "Query" in every language (byte-compatible).
    MvcResult dutch = mockMvc.perform(get(SPARQL).with(serverName("data.example.org"))).andReturn();
    assertThat(dutch.getResponse().getHeader("Content-Language")).isEqualTo("nl");
    assertThat(bodyOf(dutch))
        .contains(">Query</label>")
        .contains("Prefixen invoegen")
        .contains("Toetsenbord: druk op Escape")
        .doesNotContain("Insert prefixes");

    MvcResult english =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).param("lang", "en"))
            .andExpect(header().string("Content-Language", "en"))
            .andReturn();
    assertThat(bodyOf(english))
        .contains(">Query</label>")
        .contains("Insert prefixes")
        .contains("Keyboard: press Escape, then Tab")
        .doesNotContain("Prefixen invoegen");

    for (String language : new String[] {"fr", "de"}) {
      MvcResult fallback =
          mockMvc
              .perform(get(SPARQL).with(serverName("data.example.org")).param("lang", language))
              .andExpect(header().string("Content-Language", language))
              .andReturn();
      assertThat(bodyOf(fallback))
          .as("the visible label stays byte-identical in %s", language)
          .contains(">Query</label>")
          .doesNotContain(">Requête</label>")
          .doesNotContain(">Abfrage</label>")
          // the new chrome keys fall back to the base bundle per key
          .contains("Insert prefixes");
    }
  }

  @Test
  void sparqlPageKeepsItsStructuralAccessibility() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    HtmlStructureAsserts.assertAccessiblePage(result);
  }

  // --- Running a query keeps the server-side contract (Story 7) ---

  @Test
  void runningAQueryKeepsTheServerSideContract() throws Exception {
    // AC-7.2: a SELECT run with Accept: text/html answers the editor page with the results as a
    // table with clickable IRIs — and the island script reference rides along.
    MvcResult select =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "SELECT ?s ?label WHERE { ?s ?p ?label }")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    assertThat(bodyOf(select))
        .contains("<table")
        .contains("href=\"" + BASE + "/id/organisatie/42\"")
        .contains("Organisatie 42")
        .contains(ISLAND_URL);

    // AC-7.2: an ASK answers the boolean.
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "ASK { ?s ?p ?o }")
                .accept("text/html"))
        .andExpect(status().isOk())
        .andExpect(content().string(org.hamcrest.Matchers.containsString("true")));

    // AC-7.1: the query policy check still refuses SERVICE before anything runs.
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT * { SERVICE <http://internal/sparql> { ?s ?p ?o } }")
                .accept("text/html"))
        .andExpect(status().isBadRequest());

    // AC-7.3: the shareable URL opens the same query in the editor, with or without JavaScript.
    MvcResult shared =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .param("query", "SELECT ?s WHERE { ?s a ?type } LIMIT 10")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(shared)).contains(">SELECT ?s WHERE { ?s a ?type } LIMIT 10</textarea>");

    // AC-1.4: without an Accept header the SPARQL JSON default is unchanged.
    mockMvc
        .perform(
            get(SPARQL)
                .with(serverName("data.example.org"))
                .param("query", "SELECT ?s ?label WHERE { ?s ?p ?label }"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/sparql-results+json"));
  }

  // --- The /editor page: inline-script extraction and CSP deviation resolved (Story 3) ---

  @Test
  void editorPageCspNoLongerContainsUnsafeInline() throws Exception {
    // AC-3.2: the wiring script is external, so 'unsafe-inline' leaves the policy; the Comunica
    // host allowed by the policy still follows the configured script URL (the pinned CDN host
    // here, ADR 0083).
    mockMvc
        .perform(get("/editor").with(serverName("federated.example.org")).accept("text/html"))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Security-Policy",
                    "default-src 'self'; script-src 'self' https://rdf.js.org; connect-src 'self'"
                        + " https:; img-src 'self'"));
  }

  @Test
  void editorPageReferencesTheExternalIslandScriptAndHasNoInlineWiring() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/editor").with(serverName("federated.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    Document document = HtmlStructureAsserts.parse(result);
    List<Element> external = document.select("script[src]");
    assertThat(external).as("the Comunica build and the island script, both external").hasSize(2);
    assertThat(external.get(0).attr("src"))
        .isEqualTo(
            "https://rdf.js.org/comunica-browser/versions/v5.2.0/engines/query-sparql/comunica-browser.js");
    assertThat(external.get(1).attr("src")).isEqualTo(FEDERATED_BASE + ISLAND_PATH);
    // AC-3.3: no inline executable script remains; the guard's exception list no longer names
    // editor.html.
    HtmlStructureAsserts.assertNoNewInlineScripts(result);
    assertThat(document.select("script:not([src])"))
        .as("only inert JSON data islands remain")
        .allMatch(script -> script.attr("type").equals("application/json"));
    // The inline onsubmit handler attribute cannot survive the strict CSP either; the island
    // script wires the submit prevention instead.
    Element form = document.getElementById("editor-form");
    assertThat(form).as("the editor form exists").isNotNull();
    assertThat(form.hasAttr("onsubmit")).as("no inline handler attribute").isFalse();
  }

  @Test
  void editorPageKeepsItsNoJavaScriptContract() throws Exception {
    // The server-rendered example links, JSON data blocks and query-parameter prefill are
    // unchanged by the extraction (AC-1.3, AC-8.2 for this page's no-JS path).
    MvcResult result =
        mockMvc
            .perform(get("/editor").with(serverName("federated.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(result))
        .contains("{\"type\":\"sparql\",\"value\":\"" + FEDERATED_BASE + "/sparql\"}")
        .contains(
            "{\"name\":\"All triples\",\"query\":\"SELECT ?s ?p ?o WHERE { ?s ?p ?o } LIMIT 25\"}")
        .contains("/editor?query=SELECT%20")
        .contains("data-example=\"0\"")
        .contains("data-example=\"1\"")
        .contains("id=\"results\" aria-live=\"polite\"");

    MvcResult prefilled =
        mockMvc
            .perform(
                get("/editor")
                    .with(serverName("federated.example.org"))
                    .param("query", "SELECT ?s WHERE { ?s ?p ?o } LIMIT 5")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(prefilled)).contains(">SELECT ?s WHERE { ?s ?p ?o } LIMIT 5</textarea>");
  }

  @Test
  void editorPageKeepsItsStructuralAccessibility() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/editor").with(serverName("federated.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    HtmlStructureAsserts.assertAccessiblePage(result);
  }

  @Test
  void disabledTenantStillAnswers404OnTheEditorPath() throws Exception {
    // AC-8.3: a tenant that does not enable query-editor gets no /editor route; the island route
    // exists but changes nothing else.
    mockMvc
        .perform(get("/editor").with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isNotFound());
  }
}
