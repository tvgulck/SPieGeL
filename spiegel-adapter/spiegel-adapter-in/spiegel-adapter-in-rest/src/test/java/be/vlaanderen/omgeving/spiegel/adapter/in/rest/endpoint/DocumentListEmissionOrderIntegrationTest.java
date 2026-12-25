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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.RdfGraphToJenaMapper;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ContentNegotiationProblemHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import be.vlaanderen.omgeving.spiegel.model.ListPageGraph;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.rdf.api.BlankNode;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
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
 * Integration tests for emission B1 (design analysis "Emission order beyond query collections",
 * §2.1): the verified, opt-in emission order of feature 099 (ADR 0127) extended from query
 * collections to the paged document lists ({@code _property}/{@code _inverse} on a document
 * endpoint). The shipped list page queries emit one {@code hydra:member} triple per member, so the
 * existing {@link ListPageGraph} carrier captures their emission order unchanged; this class pins
 * the consumer seam of {@link DocumentEndpointHandler}: the captured order, intersected with the
 * actual named page members, orders the HTML member list and the framed JSON-LD member array, while
 * an absent or empty carrier, the over-ceiling rebuild and the description path keep the previous
 * output equal under the comparison's two normalisations — fresh view blank-node labels and
 * top-level {@code @graph} subject order. That comparison is canonicalised, not raw byte identity,
 * and the {@code hydra:member} arrays themselves are deliberately left uncanonicalised.
 *
 * <p>The test double is the same stub-use-case pattern as the feature 099 tests of {@link
 * QueryCollectionFilterSortIntegrationTest}: a plain delegate graph gives the observed baseline,
 * and a {@link ListPageGraph} wrapped around the same delegate supplies the captured order, so the
 * expected change never depends on hash iteration order.
 */
@SpringBootTest(
    classes = DocumentListEmissionOrderIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class DocumentListEmissionOrderIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOC = "/doc/organisatie/42";
  private static final String DOCUMENT_URI = BASE + DOC;
  private static final String RESOURCE = BASE + "/id/organisatie/42";
  private static final String LIST_URL = DOC + "?_property=co:element";
  private static final String HYDRA = "http://www.w3.org/ns/hydra/core#";
  private static final String RDFS = "http://www.w3.org/2000/01/rdf-schema#";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";

  private static final String MEMBER_A = BASE + "/id/element/a";
  private static final String MEMBER_B = BASE + "/id/element/b";
  private static final String MEMBER_C = BASE + "/id/element/c";
  private static final String MEMBER_D = BASE + "/id/element/d";
  private static final String MEMBER_ABSENT = BASE + "/id/element/absent";

  /** Optional graph fixtures for the emission-order tests; null keeps the default fixtures. */
  private static final AtomicReference<Graph> listGraphOverride = new AtomicReference<>();

  private static final AtomicReference<Graph> descriptionGraphOverride = new AtomicReference<>();

  /** Routes only the genuine ceiling test through the real application service. */
  private static final AtomicReference<GetResourceUseCase> useCaseOverride =
      new AtomicReference<>();

  /** The in-memory cache the document handler serves from. */
  private static final StubDescriptionCache cache = new StubDescriptionCache();

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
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
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}")),
              "/context/v1.jsonld",
              List.of("co:element"),
              List.of("imjv:stof"),
              10,
              Map.of(
                  "co", "https://data.example.org/ns/co#",
                  "imjv", "https://data.example.org/ns/imjv#"));
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return cache;
    }

    /**
     * Stub that answers the profile {@code list} with the page graph of the test (the raw page
     * graph of the contracted list queries: {@code hydra:member} triples under an arbitrary
     * subject, which the handler re-roots at the list URI) and any other profile with the
     * description graph of the resource.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        GetResourceUseCase override = useCaseOverride.get();
        if (override != null) {
          return override.getResourceDescription(userContext, spResource, profile);
        }
        if ("list".equals(profile.name())) {
          Graph graph = listGraphOverride.get();
          return graph != null ? graph : pageGraph(namedMembers(MEMBER_A, MEMBER_B));
        }
        Graph graph = descriptionGraphOverride.get();
        return graph != null ? graph : descriptionGraph();
      };
    }
  }

  @BeforeEach
  void resetStubs() {
    listGraphOverride.set(null);
    descriptionGraphOverride.set(null);
    useCaseOverride.set(null);
    cache.clear();
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  private MvcResult getHtml(String url) throws Exception {
    return mockMvc
        .perform(get(url).with(serverName("data.example.org")).accept("text/html"))
        .andExpect(status().isOk())
        .andReturn();
  }

  private MvcResult getJsonLd(String url) throws Exception {
    return mockMvc
        .perform(get(url).with(serverName("data.example.org")).accept("application/ld+json"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
        .andReturn();
  }

  private static List<RDFTerm> namedMembers(String... iris) {
    SimpleRDF rdf = new SimpleRDF();
    List<RDFTerm> members = new ArrayList<>();
    for (String iri : iris) {
      members.add(rdf.createIRI(iri));
    }
    return members;
  }

  /** The raw page graph of a document list: the members with their labels. */
  private static Graph pageGraph(List<RDFTerm> members) {
    SimpleRDF rdf = new SimpleRDF();
    Graph graph = rdf.createGraph();
    IRI page = rdf.createIRI("https://store.example.org/page");
    for (RDFTerm member : members) {
      graph.add(page, rdf.createIRI(HYDRA + "member"), member);
      if (member instanceof IRI iri) {
        graph.add(
            iri,
            rdf.createIRI(RDFS + "label"),
            rdf.createLiteral("Label " + iri.getIRIString(), "nl"));
      }
    }
    return graph;
  }

  /** The description graph of the resource: a label and one ordinary property. */
  private static Graph descriptionGraph() {
    SimpleRDF rdf = new SimpleRDF();
    Graph graph = rdf.createGraph();
    IRI resource = rdf.createIRI(RESOURCE);
    graph.add(resource, rdf.createIRI(RDFS + "label"), rdf.createLiteral("Organisatie 42", "nl"));
    graph.add(
        resource, rdf.createIRI("https://data.example.org/ns/co#element"), rdf.createIRI(MEMBER_A));
    return graph;
  }

  private static List<String> reversed(List<String> order) {
    List<String> reversed = new ArrayList<>(order);
    Collections.reverse(reversed);
    return reversed;
  }

  /** The member URIs of the HTML list page, in the order the page lists them. */
  private static List<String> htmlMemberUris(MvcResult result) {
    return HtmlStructureAsserts.parse(result).select("main ul li a").eachAttr("href");
  }

  /** The member ids of the framed JSON-LD member array, in the order the document lists them. */
  private static List<String> jsonLdMemberIds(MvcResult result) throws Exception {
    JsonObject document =
        Json.createReader(new StringReader(result.getResponse().getContentAsString())).readObject();
    JsonObject collection =
        document.getJsonArray("@graph").stream()
            .map(value -> value.asJsonObject())
            .filter(node -> node.containsKey(HYDRA + "member"))
            .findFirst()
            .orElseThrow();
    return collection.getJsonArray(HYDRA + "member").stream()
        .map(value -> value.asJsonObject().getString("@id"))
        .toList();
  }

  private static void useRealService(Graph graph, int ceiling) {
    useCaseOverride.set(
        new GetResourceService((userContext, resource, profile) -> Optional.of(graph), ceiling));
  }

  private static boolean lastTripleIsAMember(Graph graph) {
    Triple last = null;
    for (Triple triple : graph.iterate()) {
      last = triple;
    }
    return last != null && (HYDRA + "member").equals(last.getPredicate().getIRIString());
  }

  /**
   * Keeps every member triple below the real ceiling by making the dropped triple a non-member.
   * This fixture depends on SimpleRDF iteration order and fails loudly if no suffix is found within
   * 20 additions; re-pin it on every JDK/Jena upgrade rather than treating it as portable.
   */
  private static void ensureLastTripleIsNotAMember(Graph graph) {
    SimpleRDF rdf = new SimpleRDF();
    int extra = 0;
    while (lastTripleIsAMember(graph)) {
      graph.add(
          rdf.createIRI("https://store.example.org/page"),
          rdf.createIRI(RDFS + "comment"),
          rdf.createLiteral("extra-" + extra++));
      assertThat(extra).as("a non-member suffix triple is found").isLessThan(20);
    }
  }

  private static final Pattern FRESH_BLANK_NODE = Pattern.compile("_:[0-9a-fA-F-]{36}");

  /**
   * Fresh view blank-node labels and top-level {@code @graph} subject order are not emission order
   * and can differ between otherwise equal requests. Canonicalise only those two dimensions; the
   * {@code hydra:member} arrays themselves are deliberately never sorted. More than one distinct
   * blank-node label fails loudly rather than risking that different nodes are collapsed together.
   */
  private static String canonicaliseResponse(String body) {
    Matcher matcher = FRESH_BLANK_NODE.matcher(body);
    Set<String> distinctLabels = new HashSet<>();
    while (matcher.find()) {
      distinctLabels.add(matcher.group());
    }
    assertThat(distinctLabels.size())
        .as("response canonicalisation supports at most one fresh blank-node label")
        .isLessThanOrEqualTo(1);
    String normalised = body.replaceAll(FRESH_BLANK_NODE.pattern(), "_:blank");
    String script = "<script type=\"application/ld+json\">";
    int start = normalised.indexOf(script);
    if (start < 0) {
      return normalised.trim().startsWith("{") ? canonicaliseJson(normalised) : normalised;
    }
    int contentStart = start + script.length();
    int end = normalised.indexOf("</script>", contentStart);
    if (end < 0) {
      return normalised;
    }
    return normalised.substring(0, contentStart)
        + canonicaliseJson(normalised.substring(contentStart, end))
        + normalised.substring(end);
  }

  private static String canonicaliseJson(String json) {
    JsonObject document = Json.createReader(new StringReader(json)).readObject();
    if (!document.containsKey("@graph")) {
      return json;
    }
    List<JsonValue> nodes =
        new ArrayList<>(document.getJsonArray("@graph").getValuesAs(JsonValue.class));
    nodes.sort(
        (left, right) ->
            left.asJsonObject()
                .getString("@id", "")
                .compareTo(right.asJsonObject().getString("@id", "")));
    JsonArrayBuilder graph = Json.createArrayBuilder();
    nodes.forEach(graph::add);
    JsonObjectBuilder canonical = Json.createObjectBuilder();
    document.forEach(
        (key, value) -> canonical.add(key, "@graph".equals(key) ? graph.build() : value));
    return canonical.build().toString();
  }

  @Test
  void theHtmlMembersFollowTheCapturedOrderAndIgnoreAnAbsentMember() throws Exception {
    // Behavioural RED pre-fix: the handler never reads a carrier, so the members keep their
    // baseline order. The absent entry also exercises the required actual-page-member intersection
    // at the rendering seam.
    Graph delegate = pageGraph(namedMembers(MEMBER_A, MEMBER_B, MEMBER_C));
    listGraphOverride.set(delegate);
    List<String> baseline = htmlMemberUris(getHtml(LIST_URL));
    assertThat(baseline).containsExactlyInAnyOrder(MEMBER_A, MEMBER_B, MEMBER_C);
    List<String> expected = reversed(baseline);

    cache.clear();
    List<String> captured = new ArrayList<>();
    captured.add(MEMBER_ABSENT);
    captured.addAll(expected);
    listGraphOverride.set(new ListPageGraph(delegate, captured));

    assertThat(htmlMemberUris(getHtml(LIST_URL))).containsExactlyElementsOf(expected);
  }

  @Test
  void theHtmlSuffixKeepsUnlistedMembersInTheirExistingOrder() throws Exception {
    // Behavioural RED pre-fix: no carrier is read. Two of the four members stay unlisted, and
    // their existing relative order is derived from the observed baseline and asserted to differ
    // from URI order — so an unwanted new baseline URI sort would reorder them and fail here,
    // which a single unlisted member could not detect. The pair search fails loudly (re-pin on
    // JDK/Jena upgrades) if the fixture ever stops providing such a pair.
    Graph delegate = pageGraph(namedMembers(MEMBER_A, MEMBER_B, MEMBER_C, MEMBER_D));
    listGraphOverride.set(delegate);
    List<String> baseline = htmlMemberUris(getHtml(LIST_URL));
    assertThat(baseline).hasSize(4);

    int earlier = -1;
    int later = -1;
    for (int i = 0; i < baseline.size() && earlier < 0; i++) {
      for (int j = i + 1; j < baseline.size(); j++) {
        if (baseline.get(i).compareTo(baseline.get(j)) > 0) {
          earlier = i;
          later = j;
          break;
        }
      }
    }
    assertThat(earlier)
        .as(
            "fixture: two members whose existing relative order differs from URI order — re-pin on"
                + " JDK/Jena upgrades")
        .isGreaterThanOrEqualTo(0);
    String earlierInBaseline = baseline.get(earlier);
    String laterInBaseline = baseline.get(later);
    assertThat(earlierInBaseline.compareTo(laterInBaseline))
        .as("the unlisted pair's existing relative order is the reverse of URI order")
        .isGreaterThan(0);

    List<String> listed = new ArrayList<>(baseline);
    listed.remove(earlierInBaseline);
    listed.remove(laterInBaseline);
    List<String> captured = reversed(listed);

    cache.clear();
    listGraphOverride.set(new ListPageGraph(delegate, captured));

    List<String> expected = new ArrayList<>(captured);
    expected.add(earlierInBaseline);
    expected.add(laterInBaseline);
    List<String> actual = htmlMemberUris(getHtml(LIST_URL));
    assertThat(actual).containsExactlyElementsOf(expected);
    assertThat(actual.indexOf(earlierInBaseline))
        .as("the unlisted members keep their existing relative order, not a URI sort")
        .isLessThan(actual.indexOf(laterInBaseline));
  }

  @Test
  void theJsonLdMembersFollowTheCapturedOrder() throws Exception {
    // Behavioural RED pre-fix: the three-argument writer retains model iteration order. Reversing
    // the observed baseline makes the expected change independent of hash order.
    Graph delegate = pageGraph(namedMembers(MEMBER_A, MEMBER_B, MEMBER_C));
    listGraphOverride.set(delegate);
    List<String> baseline = jsonLdMemberIds(getJsonLd(LIST_URL));
    assertThat(baseline).hasSize(3);
    List<String> expected = reversed(baseline);

    cache.clear();
    listGraphOverride.set(new ListPageGraph(delegate, expected));

    assertThat(jsonLdMemberIds(getJsonLd(LIST_URL))).containsExactlyElementsOf(expected);
  }

  @Test
  void theJsonLdSuffixKeepsUnlistedAndBlankNodeMembersInTheirExistingOrder() throws Exception {
    // Behavioural RED pre-fix: no carrier is read. The expected suffix is derived from the real
    // three-argument baseline, not from a newly imposed sort.
    SimpleRDF rdf = new SimpleRDF();
    BlankNode blank = rdf.createBlankNode();
    List<RDFTerm> members = new ArrayList<>(namedMembers(MEMBER_A, MEMBER_B, MEMBER_C));
    members.add(1, blank);
    Graph delegate = pageGraph(members);
    listGraphOverride.set(delegate);
    List<String> baseline = jsonLdMemberIds(getJsonLd(LIST_URL));
    assertThat(baseline).hasSize(4);
    assertThat(baseline.stream().filter(id -> id.startsWith("_:"))).isNotEmpty();

    String listed = null;
    for (int index = 1; index < baseline.size(); index++) {
      if (!baseline.get(index).startsWith("_:")) {
        listed = baseline.get(index);
        break;
      }
    }
    assertThat(listed).as("a named member outside the baseline prefix").isNotNull();
    List<String> expected = new ArrayList<>();
    expected.add(listed);
    for (String id : baseline) {
      if (!id.equals(listed)) {
        expected.add(id);
      }
    }

    cache.clear();
    listGraphOverride.set(new ListPageGraph(delegate, List.of(listed)));

    List<String> actual = jsonLdMemberIds(getJsonLd(LIST_URL));
    assertThat(actual).containsExactlyElementsOf(expected);
    assertThat(actual.stream().filter(id -> id.startsWith("_:"))).isNotEmpty();
  }

  @Test
  void theDocumentCallSiteIntersectsTheCapturedOrderWithTheActualPageMembers() {
    // Independent seam observation (feature 099 pattern): rank rendering ignores an absent IRI
    // either way, so the actual-member intersection must be asserted directly, not through the
    // rendered output. The actual members are derived the way the document call site derives them
    // — the hydra:member objects at the list URI after HydraListPage.render, through the real
    // mapper — including a blank-node member, which the intersection must exclude, next to a
    // captured IRI that is absent from the page.
    SimpleRDF rdf = new SimpleRDF();
    Graph delegate = pageGraph(namedMembers(MEMBER_A, MEMBER_B));
    delegate.add(
        rdf.createIRI("https://store.example.org/page"),
        rdf.createIRI(HYDRA + "member"),
        rdf.createBlankNode());
    Graph carrier = new ListPageGraph(delegate, List.of(MEMBER_ABSENT, MEMBER_B, MEMBER_A));

    Model model = new RdfGraphToJenaMapper().toJenaModel(carrier);
    String collectionUri = DOCUMENT_URI + "?_property=co:element";
    HydraListPage.render(
        model,
        collectionUri,
        new ListRequest("co:element", null, 1, null, null, Map.of()),
        DOCUMENT_URI);
    List<Resource> actual = new ArrayList<>();
    for (Statement statement :
        model
            .listStatements(
                model.createResource(collectionUri),
                model.createProperty(HYDRA + "member"),
                (RDFNode) null)
            .toList()) {
      if (statement.getObject().isResource()) {
        actual.add(statement.getObject().asResource());
      }
    }
    assertThat(actual).hasSize(3);

    // The seam the document call site invokes: the captured order intersected with the actual
    // named page members — the absent IRI and the blank-node member are removed.
    assertThat(CollectionEndpointHandler.memberOrderOf(carrier, actual))
        .containsExactly(MEMBER_B, MEMBER_A);
    assertThat(CollectionEndpointHandler.memberOrderOf(delegate, actual)).isEmpty();
  }

  @Test
  void anAbsentOrEmptyCarrierKeepsTheUngatedOutput() throws Exception {
    // Preservation pin: passed pre-fix and must remain green. Plain and empty-carrier graphs are
    // compared through both candidate formats modulo the two normalisations — fresh view blank-node
    // labels and top-level @graph subject order; the hydra:member arrays are never canonicalised.
    Graph delegate = pageGraph(namedMembers(MEMBER_A, MEMBER_B));
    listGraphOverride.set(delegate);
    MvcResult plainHtml = getHtml(LIST_URL);
    MvcResult plainJson = getJsonLd(LIST_URL);

    cache.clear();
    listGraphOverride.set(new ListPageGraph(delegate, List.of()));
    MvcResult emptyHtml = getHtml(LIST_URL);
    MvcResult emptyJson = getJsonLd(LIST_URL);

    assertThat(canonicaliseResponse(emptyHtml.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainHtml.getResponse().getContentAsString()));
    assertThat(canonicaliseResponse(emptyJson.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainJson.getResponse().getContentAsString()));
  }

  @Test
  void aDescriptionIgnoresEvenAnEmissionOrderCarrier() throws Exception {
    // Preservation pin: passed pre-fix and must remain green. The description path (no list
    // request) is out of scope for emission B1, so even a synthetic carrier on this path may not
    // change either HTML or framed JSON-LD.
    Graph delegate = descriptionGraph();
    descriptionGraphOverride.set(delegate);
    MvcResult plainHtml = getHtml(DOC);
    MvcResult plainJson = getJsonLd(DOC);

    cache.clear();
    descriptionGraphOverride.set(new ListPageGraph(delegate, List.of(MEMBER_B, MEMBER_A)));
    MvcResult carrierHtml = getHtml(DOC);
    MvcResult carrierJson = getJsonLd(DOC);

    assertThat(canonicaliseResponse(carrierHtml.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainHtml.getResponse().getContentAsString()));
    assertThat(canonicaliseResponse(carrierJson.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(plainJson.getResponse().getContentAsString()));
  }

  @Test
  void aRealOverCeilingServiceDropsTheCarrierAndFallsBack() throws Exception {
    // Uses the real GetResourceService.capAtCeiling, not a simulated graph. The within-ceiling
    // half is behavioural RED pre-fix; the over-ceiling half is a preservation pin made
    // non-vacuous by choosing the captured order as the reverse of the observed fallback order,
    // so a surviving carrier would demonstrably change the output.
    Graph delegate = pageGraph(namedMembers(MEMBER_A, MEMBER_B));
    ensureLastTripleIsNotAMember(delegate);
    int size = Math.toIntExact(delegate.size());

    // Within the ceiling the carrier survives the real service and the captured order is applied.
    useRealService(delegate, size);
    List<String> baseline = htmlMemberUris(getHtml(LIST_URL));
    assertThat(baseline).hasSize(2);
    List<String> captured = reversed(baseline);
    assertThat(captured).isNotEqualTo(baseline);

    cache.clear();
    useRealService(new ListPageGraph(delegate, captured), size);
    assertThat(htmlMemberUris(getHtml(LIST_URL))).containsExactlyElementsOf(captured);

    // Over the ceiling the existing plain-graph rebuild drops the carrier. The plain fallback is
    // observed first and the captured order chosen as its reverse, so the comparison below cannot
    // pass vacuously.
    cache.clear();
    useRealService(delegate, size - 1);
    MvcResult overPlainHtml = getHtml(LIST_URL);
    MvcResult overPlainJson = getJsonLd(LIST_URL);
    List<String> fallbackOrder = htmlMemberUris(overPlainHtml);
    assertThat(fallbackOrder).hasSize(2);
    List<String> overCaptured = reversed(fallbackOrder);
    assertThat(overCaptured).isNotEqualTo(fallbackOrder);

    cache.clear();
    useRealService(new ListPageGraph(delegate, overCaptured), size - 1);
    MvcResult overCarrierHtml = getHtml(LIST_URL);
    MvcResult overCarrierJson = getJsonLd(LIST_URL);
    assertThat(overCarrierHtml.getResponse().getContentAsString())
        .contains(GetResourceService.INCOMPLETE_PREDICATE);
    // The fallback order, not the captured order: the carrier was dropped over the ceiling.
    assertThat(htmlMemberUris(overCarrierHtml)).containsExactlyElementsOf(fallbackOrder);
    assertThat(htmlMemberUris(overCarrierHtml)).isNotEqualTo(overCaptured);
    assertThat(canonicaliseResponse(overCarrierHtml.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(overPlainHtml.getResponse().getContentAsString()));
    assertThat(canonicaliseResponse(overCarrierJson.getResponse().getContentAsString()))
        .isEqualTo(canonicaliseResponse(overPlainJson.getResponse().getContentAsString()));
  }
}
