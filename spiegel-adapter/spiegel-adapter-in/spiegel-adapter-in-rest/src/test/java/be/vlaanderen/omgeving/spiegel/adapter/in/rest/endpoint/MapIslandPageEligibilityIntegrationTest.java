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
 * Integration tests of the page-eligibility decision for the interactive map island of feature 053
 * (ADR 0081, decisions 1 and 4, and the 2026-12-24 amendment, decision 3), under the 2026-12-25
 * product decision recorded in the ADR 0081 amendment of 2026-12-25: an ALLOW-LIST, fail-closed
 * reading — ONLY the ordinary document template {@link PageLayouts#DEFAULT_TEMPLATE} may build the
 * map model, render the island and receive the island-only Content-Security-Policy hosts. List
 * pages, the shipped compact layout of ADR 0055, every other shipped template and every
 * tenant-supplied custom template get no map model and no island CSP; unknown and custom templates
 * fail closed to no-island. A future explicit capability contract may add templates later; it is
 * deliberately not built now. Denied pages keep the map model null, so their policy and body stay
 * byte-identical to a page without a supported geometry.
 *
 * <p>The tenants below pin the template cases: the shipped default {@code description} template
 * keeps the island (preservation, also when a layout rule explicitly selects it), the shipped
 * {@code description-compact} layout gets none — byte-for-byte equal to the same page of a tenant
 * with the interactive map disabled —, a list request whose collection root carries a supported
 * geometry gets none, a tenant-supplied custom template ({@code description-custom}, a test-only
 * template) fails closed to no-island, and another shipped template ({@code portal}) selected
 * through a layout rule likewise gets no island eligibility — shipped templates other than {@code
 * description} are not island templates (some render only their own chrome with the document view,
 * others are unsupported as document layouts), and no implicit eligibility applies. The unit-level
 * invariant and the model-level byte-for-byte controls live in {@link
 * MapIslandPageEligibilityTest}.
 */
@SpringBootTest(
    classes = MapIslandPageEligibilityIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class MapIslandPageEligibilityIntegrationTest {

  private static final String MAPS_BASE = "https://maps.example.org";
  private static final String COMPACT_BASE = "https://compact.example.org";
  private static final String CUSTOM_BASE = "https://custom.example.org";
  private static final String LIST_BASE = "https://list.example.org";
  private static final String EXPLICIT_BASE = "https://explicit.example.org";
  private static final String OTHER_BASE = "https://other.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String POINT = "POINT(1 2)";
  private static final String TILE_HOST = "https://tile.openstreetmap.org";
  private static final String LIBRARY_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js";
  private static final String STYLESHEET_URL = "https://unpkg.com/leaflet@1.9.4/dist/leaflet.css";

  /** The policy of every page that carries no map island, exactly as before feature 053. */
  private static final String PLAIN_CSP =
      "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'";

  /** The policy of a page that carries the map island (default pins, the tile host configured). */
  private static final String ISLAND_CSP =
      "default-src 'self'; script-src 'unsafe-inline' https://unpkg.com;"
          + " style-src 'self' https://unpkg.com;"
          + " img-src 'self' "
          + TILE_HOST
          + " https://unpkg.com";

  /** The layout rule selecting the shipped compact layout for the compact tenants' pages. */
  private static final TenantConfiguration.Layouts COMPACT_LAYOUT =
      new TenantConfiguration.Layouts(
          List.of(
              new TenantConfiguration.LayoutRule(
                  "description-compact",
                  null,
                  "https://compact\\.example\\.org/id/organisatie/.*")));

  /** The layout rule selecting the test-only custom template for the custom tenant's pages. */
  private static final TenantConfiguration.Layouts CUSTOM_LAYOUT =
      new TenantConfiguration.Layouts(
          List.of(
              new TenantConfiguration.LayoutRule(
                  "description-custom", null, "https://custom\\.example\\.org/id/organisatie/.*")));

  /**
   * A layout rule explicitly selecting the ordinary document template — the one template the
   * 2026-12-25 allow-list admits — proving eligibility follows the template name, not the presence
   * of a layout rule.
   */
  private static final TenantConfiguration.Layouts EXPLICIT_DESCRIPTION_LAYOUT =
      new TenantConfiguration.Layouts(
          List.of(
              new TenantConfiguration.LayoutRule(
                  PageLayouts.DEFAULT_TEMPLATE,
                  null,
                  "https://explicit\\.example\\.org/id/organisatie/.*")));

  /**
   * A layout rule selecting another SHIPPED template ({@code portal}) — not an island template:
   * under the 2026-12-25 allow-list it gets no island eligibility (fail-closed, no implicit
   * eligibility), whether it renders the document view (portal tolerates absent keys) or not.
   */
  private static final TenantConfiguration.Layouts OTHER_SHIPPED_LAYOUT =
      new TenantConfiguration.Layouts(
          List.of(
              new TenantConfiguration.LayoutRule(
                  "portal", null, "https://other\\.example\\.org/id/organisatie/.*")));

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
      // Seven tenants. "maps" renders the shipped default description template with the interactive
      // map enabled. "compact" and "compactplain" share ONE base and ONE compact layout rule and
      // differ only in the interactive flag and the match host, so their pages are comparable
      // byte-for-byte: every URI in the body derives from the tenant base, not the request host.
      // "custom" selects the test-only custom template. "list" declares a large property, so a
      // list request is answered on its document endpoint. "explicit" selects the ordinary document
      // template through a layout rule. "other" selects another shipped template (portal), an
      // unsupported document layout.
      return new WebAdapterConfiguration(
          List.of(
              tenant("maps", MAPS_BASE, "maps.example.org", null, List.of(), true),
              tenant(
                  "compact", COMPACT_BASE, "compact.example.org", COMPACT_LAYOUT, List.of(), true),
              tenant(
                  "compactplain",
                  COMPACT_BASE,
                  "compactplain.example.org",
                  COMPACT_LAYOUT,
                  List.of(),
                  false),
              tenant("custom", CUSTOM_BASE, "custom.example.org", CUSTOM_LAYOUT, List.of(), true),
              tenant("list", LIST_BASE, "list.example.org", null, List.of("ex:geometry"), true),
              tenant(
                  "explicit",
                  EXPLICIT_BASE,
                  "explicit.example.org",
                  EXPLICIT_DESCRIPTION_LAYOUT,
                  List.of(),
                  true),
              tenant(
                  "other", OTHER_BASE, "other.example.org", OTHER_SHIPPED_LAYOUT, List.of(), true)),
          List.of());
    }

    private static TenantConfiguration tenant(
        String id,
        String base,
        String host,
        TenantConfiguration.Layouts layouts,
        List<String> largeProperties,
        boolean interactive) {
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
          largeProperties,
          List.of(),
          TenantConfiguration.DEFAULT_PAGE_SIZE,
          Map.of(
              "ex", "http://example.org/",
              "geo", "http://www.opengis.net/ont/geosparql#"),
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          List.of(),
          null,
          List.of(),
          null,
          layouts,
          null,
          null,
          new TenantConfiguration.MapSettings(
              null, List.of("ex:geometry"), TILE_HOST, null, interactive, null),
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
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        IRI asWkt = rdf.createIRI("http://www.opengis.net/ont/geosparql#asWKT");
        IRI wktLiteral = rdf.createIRI("http://www.opengis.net/ont/geosparql#wktLiteral");
        if ("list".equals(profile.name())) {
          // The raw page graph of a list whose collection root carries a supported geometry: the
          // handler re-roots the members at the collection URI and marks it a hydra:Collection.
          // On HEAD the island pre-pass would find the geometry on the collection root and put an
          // island plus the island-only CSP hosts on the list page.
          IRI collection = rdf.createIRI(spResource.variables().get("collection"));
          graph.add(collection, asWkt, rdf.createLiteral(POINT, wktLiteral));
          IRI member = rdf.createIRI("https://list.example.org/id/organisatie/43");
          graph.add(
              rdf.createIRI("https://store.example.org/page"),
              rdf.createIRI("http://www.w3.org/ns/hydra/core#member"),
              member);
          graph.add(member, label, rdf.createLiteral("Organisatie 43"));
          return graph;
        }
        // The root URI is rebuilt from the resource's parts, so every tenant's base matches.
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        IRI root = rdf.createIRI(rootUri);
        switch (spResource.localid()) {
          case "42" -> {
            graph.add(root, label, rdf.createLiteral("Organisatie 42"));
            graph.add(root, asWkt, rdf.createLiteral(POINT, wktLiteral));
          }
          case "7" -> graph.add(root, label, rdf.createLiteral("Organisatie 7"));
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

  /** The body of a response as text, decoded as UTF-8 (see InteractiveMapsIntegrationTest). */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  @Test
  void aDefaultDescriptionPageWithASupportedGeometryKeepsTheIslandAndItsCspHosts()
      throws Exception {
    // Shipped description template, preservation: the default layout keeps the island, the
    // GeoJSON, the library and stylesheet links and the island-only CSP hosts.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("maps.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    assertThat(bodyOf(result))
        .contains("id=\"map\"")
        .contains("class=\"map-island\"")
        .contains("id=\"map-geojson\"")
        .contains(LIBRARY_URL)
        .contains("<link rel=\"stylesheet\" href=\"" + STYLESHEET_URL + "\">");
  }

  @Test
  void aCompactLayoutPageIsByteIdenticalToTheSamePageOfADisabledTenant() throws Exception {
    // The compact layout is denied the island. The strongest control: "compact" (interactive map
    // enabled) and "compactplain" (disabled) share one base and one layout rule, so every URI in
    // the body is the same — the two bodies must be byte-for-byte equal, both with the plain
    // policy and without one byte of the island.
    MvcResult enabled =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("compact.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    MvcResult disabled =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("compactplain.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String enabledBody = bodyOf(enabled);
    String disabledBody = bodyOf(disabled);
    // The compact layout rendered on both, with the geometry as readable text.
    assertThat(enabledBody).contains("class=\"description-compact\"").contains(POINT);
    assertThat(disabledBody).contains("class=\"description-compact\"").contains(POINT);
    // Byte-for-byte: enabling the interactive map adds not one byte on the compact layout.
    assertThat(enabledBody).isEqualTo(disabledBody);
    assertThat(enabledBody)
        .doesNotContain("id=\"map\"")
        .doesNotContain("class=\"map-island\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("rel=\"stylesheet\"");
  }

  @Test
  void aListRequestWhoseCollectionRootCarriesASupportedGeometryGetsNoIsland() throws Exception {
    // The non-list invariant: the list page's collection root carries a supported POINT geometry,
    // yet the list page gets no island, no GeoJSON and no island-only CSP host — on HEAD the
    // pre-pass would find the geometry on the collection root and put all of them on the page.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("list.example.org"))
                    .queryParam("_property", "ex:geometry")
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    // The list page rendered, with its member.
    assertThat(body).contains("Organisatie 43");
    assertThat(body)
        .doesNotContain("id=\"map\"")
        .doesNotContain("class=\"map-island\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("rel=\"stylesheet\"");
  }

  @Test
  void anExplicitLayoutRuleSelectingTheDefaultDescriptionTemplateKeepsTheIsland() throws Exception {
    // Positive control for the name-based allow-list: a layout rule that explicitly selects the
    // ordinary document template is admitted exactly like no rule at all — eligibility follows the
    // template name, not the presence of a rule.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("explicit.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", ISLAND_CSP))
            .andReturn();
    assertThat(bodyOf(result))
        .contains("id=\"map\"")
        .contains("id=\"map-geojson\"")
        .contains(LIBRARY_URL);
  }

  @Test
  void aCustomTemplateFailsClosedToNoIslandAndNoIslandCspHosts() throws Exception {
    // 2026-12-25 allow-list decision: a tenant-supplied custom template is not the ordinary
    // document template, so it fails closed — no map model, no island, no library or stylesheet
    // bytes and no island-only CSP host, even though the interactive map is enabled and the
    // resource carries a supported geometry. The custom template still renders its own markup.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("custom.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("class=\"description-custom\"").contains(POINT);
    assertThat(body)
        .doesNotContain("id=\"map\"")
        .doesNotContain("class=\"map-island\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("rel=\"stylesheet\"");
  }

  @Test
  void anotherShippedTemplateSelectedThroughALayoutRuleGetsNoIslandEligibility() throws Exception {
    // 2026-12-25 allow-list decision, other shipped templates: a layout rule selecting the shipped
    // "portal" template gets no island eligibility — no implicit eligibility for any template other
    // than the ordinary document template. The page renders (portal.html tolerates the document
    // view's absent keys), but with the plain policy and without one byte of the island: no map
    // model, no island markup, no island-only CSP host.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("other.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Security-Policy", PLAIN_CSP))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("Organisatie 42");
    assertThat(body)
        .doesNotContain("id=\"map\"")
        .doesNotContain("class=\"map-island\"")
        .doesNotContain("map-geojson")
        .doesNotContain("data-tiles")
        .doesNotContain(LIBRARY_URL)
        .doesNotContain(STYLESHEET_URL)
        .doesNotContain("rel=\"stylesheet\"")
        .doesNotContain("style-src");
  }
}
