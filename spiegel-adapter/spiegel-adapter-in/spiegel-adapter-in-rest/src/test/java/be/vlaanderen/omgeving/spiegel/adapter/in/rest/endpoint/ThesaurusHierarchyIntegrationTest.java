package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.BeforeEach;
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
 * Integration tests for feature 030 (FR-HTML-05, ADR 0057): the thesaurus hierarchy on concept
 * scheme pages. Three tenants share one store: {@code example} (host data.example.org) enables the
 * hierarchy, {@code disabled} (host disabled.example.org) configures none — the default is disabled
 * — and {@code nods} (host nods.example.org) enables it but has no default data source. The stub
 * store answers the one bounded hierarchy query with two top concepts, one child and one unlabelled
 * concept; the stub use case describes {@code thes} and {@code thes2} as {@code
 * skos:ConceptScheme}, {@code c1} as a {@code skos:Concept}, and knows nothing else.
 *
 * <p>Feature 078 (ADR 0106) ships the nl interface-texts bundle, so the hierarchy block's heading —
 * an interface text of the page language since feature 074 — reads "Hiërarchie" on the
 * default-language pages on purpose; the HTML pins below assert the Dutch word, decoded as UTF-8.
 */
@SpringBootTest(
    classes = ThesaurusHierarchyIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class ThesaurusHierarchyIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String RDF_TYPE = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type";
  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String TOP1 = BASE + "/id/concept/top1";
  private static final String CHILD1 = BASE + "/id/concept/child1";
  private static final String TOP2 = BASE + "/id/concept/top2";
  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

  /** The number of queries the stub store answered, and the last query text it saw. */
  private static final AtomicInteger queryCalls = new AtomicInteger();

  private static final AtomicReference<String> lastQuery = new AtomicReference<>();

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
      return new WebAdapterConfiguration(
          List.of(
              tenant("example", BASE, "data.example.org", "store", true),
              tenant(
                  "disabled",
                  "https://disabled.example.org",
                  "disabled.example.org",
                  "store",
                  false),
              tenant("nods", "https://nods.example.org", "nods.example.org", null, true)),
          List.of());
    }

    /**
     * One tenant with a document endpoint; {@code hierarchyEnabled} switches the hierarchy section
     * on (with the shared defaults for depth and nodes), {@code dataSource} names the default data
     * source ({@code null} for none).
     */
    private static TenantConfiguration tenant(
        String id, String base, String host, String dataSource, boolean hierarchyEnabled) {
      return new TenantConfiguration(
          id,
          URI.create(base),
          host,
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
          Map.of(),
          null,
          dataSource,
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
          hierarchyEnabled ? new TenantConfiguration.Hierarchy(true, 3, 100) : null,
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
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            queryCalls.incrementAndGet();
            lastQuery.set(query);
            if (!query.contains("topConceptOf")) {
              return QueryResult.select(List.of());
            }
            SimpleRDF rdf = new SimpleRDF();
            IRI prefLabel = rdf.createIRI(SKOS + "prefLabel");
            List<Map<String, RDFTerm>> rows = new ArrayList<>();
            // Two labels for the top concept: the nl one wins by the tenant's language priority.
            rows.add(row(rdf, TOP1, prefLabel, rdf.createLiteral("Top concept", "en"), null));
            rows.add(row(rdf, TOP1, prefLabel, rdf.createLiteral("Topconcept", "nl"), null));
            rows.add(row(rdf, CHILD1, prefLabel, rdf.createLiteral("Child concept", "nl"), TOP1));
            // No label for the second top concept: the label falls back to its IRI.
            rows.add(row(rdf, TOP2, null, null, null));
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
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        String localid = spResource.localid();
        if (!List.of("thes", "thes2", "c1").contains(localid)) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        IRI resource = rdf.createIRI(resourceUri);
        Graph graph = rdf.createGraph();
        graph.add(
            resource,
            rdf.createIRI(RDF_TYPE),
            rdf.createIRI(SKOS + ("c1".equals(localid) ? "Concept" : "ConceptScheme")));
        graph.add(
            resource,
            rdf.createIRI(RDFS_LABEL),
            rdf.createLiteral("c1".equals(localid) ? "Concept one" : "Thesaurus", "nl"));
        return graph;
      };
    }
  }

  @BeforeEach
  void resetStubs() {
    queryCalls.set(0);
    lastQuery.set(null);
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /**
   * The body of an HTML response as text, decoded as UTF-8: the HTML answers are written as UTF-8
   * bytes while the content type carries no charset parameter, so the mock response's default
   * {@code getContentAsString()} would decode them as ISO-8859-1 and mojibake the non-ASCII Dutch
   * word "Hiërarchie" — the pattern feature 074 introduced and feature 078 (ADR 0106) follows.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  private String htmlOf(String path, String host) throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(path).with(serverName(host)).accept("text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    return bodyOf(result);
  }

  @Test
  void schemePageShowsTopConceptsAndTheirChildrenAsANestedList() throws Exception {
    // FR-HTML-05 (feature 030): the HTML document page of a skos:ConceptScheme shows the hierarchy
    // section — the top concepts and their narrower descendants as a nested list of links, each
    // labelled by its label resolved like any label on the page.
    String body = htmlOf("/doc/scheme/thes", "data.example.org");
    // Feature 078 (ADR 0106): the heading is an interface text of the page language, so the
    // default language renders the Dutch word on purpose.
    assertThat(body).contains("<h2>Hiërarchie</h2>").doesNotContain("<h2>Hierarchy</h2>");
    // The nl label wins over the en one by the tenant's language priority.
    assertThat(body)
        .contains("href=\"" + TOP1 + "\"")
        .contains(">Topconcept</a>")
        .doesNotContain(">Top concept</a>");
    // The child is nested in a list of its own under its top concept.
    assertThat(body)
        .contains("href=\"" + CHILD1 + "\"")
        .contains(">Child concept</a>")
        .containsPattern("(?s)Topconcept</a>\\s*<ul>\\s*<li>\\s*<a href=\"" + CHILD1 + "\"");
    // A concept without a label is labelled by its IRI.
    assertThat(body).contains("href=\"" + TOP2 + "\">" + TOP2 + "</a>");
    // The hierarchy came from ONE bounded query on the tenant's default data source: depth 3 and
    // 100 nodes are the configured bounds, embedded in the query text — the depth as a sequence
    // path of exact length (the strict SPARQL 1.1 of the query policy has no {n,m} modifier).
    assertThat(queryCalls.get()).isEqualTo(1);
    assertThat(lastQuery.get())
        .contains("topConceptOf")
        .contains("LIMIT 100")
        .contains("<" + SKOS + "narrower>/<" + SKOS + "narrower>/<" + SKOS + "narrower>")
        .contains(BASE + "/id/scheme/thes");
  }

  @Test
  void hierarchyIsCachedPerBootPerResource() throws Exception {
    // NFR-OPS-03: the hierarchy of a scheme is fetched once per boot; a second request for the
    // same page is served from the cache without another query.
    htmlOf("/doc/scheme/thes2", "data.example.org");
    htmlOf("/doc/scheme/thes2", "data.example.org");
    assertThat(queryCalls.get()).isEqualTo(1);
  }

  @Test
  void disabledTenantShowsNoHierarchyAndQueriesNothing() throws Exception {
    // The default of the hierarchy settings is disabled: the page is unchanged and the store is
    // never queried for a hierarchy.
    String body = htmlOf("/doc/scheme/thes", "disabled.example.org");
    assertThat(body).contains("Thesaurus").doesNotContain("Hiërarchie").doesNotContain(TOP1);
    assertThat(queryCalls.get()).isZero();
  }

  @Test
  void tenantWithoutDataSourceShowsNoHierarchyAndQueriesNothing() throws Exception {
    // Without a default data source there is no hierarchy section, even when enabled, and no
    // query is sent anywhere.
    String body = htmlOf("/doc/scheme/thes", "nods.example.org");
    assertThat(body).contains("Thesaurus").doesNotContain("Hiërarchie").doesNotContain(TOP1);
    assertThat(queryCalls.get()).isZero();
  }

  @Test
  void nonSchemeResourceShowsNoHierarchy() throws Exception {
    // The section belongs to concept schemes only: a skos:Concept page is unchanged and the store
    // is not queried for a hierarchy.
    String body = htmlOf("/doc/concept/c1", "data.example.org");
    assertThat(body).contains("Concept one").doesNotContain("Hiërarchie");
    assertThat(queryCalls.get()).isZero();
  }

  @Test
  void rdfAnswersAreUnchanged() throws Exception {
    // The hierarchy is HTML-only: the Turtle answer of the same scheme page carries the plain
    // description and no hierarchy is fetched for it.
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/scheme/thes").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("ConceptScheme").doesNotContain("Hierarchy").doesNotContain(TOP1);
    assertThat(queryCalls.get()).isZero();
  }

  @Test
  void unknownResourceStillGivesThe404Problem() throws Exception {
    // A resource the use case does not know is still a 404 problem, before any hierarchy query.
    mockMvc
        .perform(
            get("/doc/scheme/unknown").with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE));
    assertThat(queryCalls.get()).isZero();
  }
}
