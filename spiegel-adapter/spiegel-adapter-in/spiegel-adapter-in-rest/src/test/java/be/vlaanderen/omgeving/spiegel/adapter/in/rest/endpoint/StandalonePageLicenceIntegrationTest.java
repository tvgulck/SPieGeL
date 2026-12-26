package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceLinkFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.DCTerms;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.thymeleaf.context.Context;
import org.thymeleaf.context.IContext;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * ADR 0120 decision-6 amendment (product-owner approval 2026-12-25): the standalone /editor,
 * /events, /portal and /search pages carry the caller-resolved licence in their HTML model and
 * visible footer, with tenant-default fallback and no footer when no licence resolves. Their Link
 * headers are pinned to the measured **HTML GET** baselines before this change, not redesigned
 * here; RDF and HEAD Link variants are outside this evidence and are not claimed measured.
 *
 * <p>The same fixture captures each handler's Thymeleaf context to prove the model attribute and
 * label directly, and guards description/hierarchy against duplicate footer or licence-model
 * regressions. {@code hierarchy.html} remains a fragment of {@code description.html}, not a fifth
 * standalone gap.
 */
@SpringBootTest(
    classes = StandalonePageLicenceIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class StandalonePageLicenceIntegrationTest {

  private static final String OVERRIDE_HOST = "data.example.org";
  private static final String FALLBACK_HOST = "fallback.example.org";
  private static final String NODEFAULT_HOST = "nodefault.example.org";
  private static final String OVERRIDEONLY_HOST = "overrideonly.example.org";
  private static final String LICENCE_DEFAULT = "https://example.org/licence-default";
  private static final String LICENCE_INTERNAL = "https://example.org/licence-internal";
  private static final List<String> PAGES = List.of("/editor", "/events", "/portal", "/search");

  @Autowired private MockMvc mockMvc;
  @Autowired private SpringTemplateEngine templateEngine;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    AuthenticationFilter.class,
    LicenceLinkFilter.class,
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
              tenant(
                  "override",
                  OVERRIDE_HOST,
                  URI.create(LICENCE_DEFAULT),
                  Map.of("INTERNAL", URI.create(LICENCE_INTERNAL))),
              tenant("fallback", FALLBACK_HOST, URI.create(LICENCE_DEFAULT), Map.of()),
              tenant("nodefault", NODEFAULT_HOST, null, Map.of()),
              tenant(
                  "overrideonly",
                  OVERRIDEONLY_HOST,
                  null,
                  Map.of("INTERNAL", URI.create(LICENCE_INTERNAL)))),
          List.of());
    }

    private static TenantConfiguration tenant(
        String id, String host, URI defaultLicence, Map<String, URI> licencePerLevel) {
      return new TenantConfiguration(
          id,
          URI.create("https://" + host),
          host,
          null,
          List.of(
              endpoint(EndpointConfiguration.Kind.EVENTS, "/events"),
              endpoint(EndpointConfiguration.Kind.PORTAL, "/portal"),
              endpoint(EndpointConfiguration.Kind.SEARCH, "/search")),
          null,
          List.of(),
          List.of(),
          TenantConfiguration.DEFAULT_PAGE_SIZE,
          Map.of(),
          new TenantConfiguration.DatasetMetadata(
              id, null, null, defaultLicence, null, null, null, null),
          "store",
          Map.of("beheerder", "INTERNAL"),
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
          new TenantConfiguration.QueryEditor(true, null, null),
          null,
          licencePerLevel);
    }

    private static EndpointConfiguration endpoint(EndpointConfiguration.Kind kind, String path) {
      return new EndpointConfiguration(kind, path, null, 0, null);
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port = (userContext, query, timeout, maxResults) -> QueryResult.select(List.of());
      return Map.of("store", new DataSourceBinding(port, Duration.ofSeconds(10), 1000));
    }

    @Bean
    Map<String, SearchPort> searchPorts() {
      SearchPort port = (userContext, keyword, timeout, maxResults) -> List.of();
      return Map.of(
          "override:/search", port,
          "fallback:/search", port,
          "nodefault:/search", port,
          "overrideonly:/search", port);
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
        throw new be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException(
            spResource);
      };
    }
  }

  private record Scenario(
      String host, boolean internal, String expectedLicence, boolean licenceLinkAfterDescribedby) {}

  private static List<Scenario> scenarios() {
    return List.of(
        new Scenario(OVERRIDE_HOST, false, LICENCE_DEFAULT, false),
        new Scenario(OVERRIDE_HOST, true, LICENCE_INTERNAL, true),
        new Scenario(FALLBACK_HOST, false, LICENCE_DEFAULT, false),
        new Scenario(FALLBACK_HOST, true, LICENCE_DEFAULT, false),
        new Scenario(NODEFAULT_HOST, false, null, false),
        new Scenario(NODEFAULT_HOST, true, null, false),
        new Scenario(OVERRIDEONLY_HOST, false, null, false),
        new Scenario(OVERRIDEONLY_HOST, true, LICENCE_INTERNAL, true));
  }

  private static TenantConfiguration tenantFor(String host) {
    if (OVERRIDE_HOST.equals(host)) {
      return TestApp.tenant(
          "override",
          host,
          URI.create(LICENCE_DEFAULT),
          Map.of("INTERNAL", URI.create(LICENCE_INTERNAL)));
    }
    if (FALLBACK_HOST.equals(host)) {
      return TestApp.tenant("fallback", host, URI.create(LICENCE_DEFAULT), Map.of());
    }
    if (NODEFAULT_HOST.equals(host)) {
      return TestApp.tenant("nodefault", host, null, Map.of());
    }
    if (OVERRIDEONLY_HOST.equals(host)) {
      return TestApp.tenant(
          "overrideonly", host, null, Map.of("INTERNAL", URI.create(LICENCE_INTERNAL)));
    }
    throw new IllegalArgumentException(host);
  }

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  private static RequestPostProcessor internal() {
    return jwt().jwt(j -> j.subject("jane").claim("roles", List.of("beheerder")));
  }

  private MvcResult perform(String host, boolean internal, String path) throws Exception {
    // Full-chain Link evidence is HTML GET only; RDF and HEAD variants are not measured.
    var request = get(path).with(serverName(host)).accept("text/html");
    if (internal) {
      request = request.with(internal());
    }
    return mockMvc.perform(request).andExpect(status().isOk()).andReturn();
  }

  private static String licenceLink(String licence) {
    return "<" + licence + ">; rel=\"license\"";
  }

  /**
   * The HTML GET Link baseline measured before any footer/model edit; RDF and HEAD variants are
   * outside this evidence. In particular, events and portal keep only describedby when the resolved
   * licence equals the default; changing that is outside this approved footer/model scope and is
   * deliberately not smuggled into these tests.
   */
  private static List<String> expectedBaselineLinks(String page, Scenario scenario) {
    if (page.equals("/editor") || page.equals("/search")) {
      return scenario.expectedLicence() == null
          ? List.of()
          : List.of(licenceLink(scenario.expectedLicence()));
    }
    String describedby =
        "<https://"
            + scenario.host()
            + "/.well-known/void>; rel=\"describedby\"; type=\"text/turtle\"";
    return scenario.licenceLinkAfterDescribedby()
        ? List.of(describedby, licenceLink(scenario.expectedLicence()))
        : List.of(describedby);
  }

  private void assertLinkBaseline(String page) throws Exception {
    for (Scenario scenario : scenarios()) {
      MvcResult result = perform(scenario.host(), scenario.internal(), page);
      assertThat(result.getResponse().getHeaders("Link"))
          .as(
              "%s %s INTERNAL=%s keeps its measured Link baseline",
              page, scenario.host(), scenario.internal())
          .containsExactlyElementsOf(expectedBaselineLinks(page, scenario));
    }
  }

  private void assertFooterScenarios(String page) throws Exception {
    for (Scenario scenario : scenarios()) {
      MvcResult result = perform(scenario.host(), scenario.internal(), page);
      String body = result.getResponse().getContentAsString();
      String description = page + " " + scenario.host() + " INTERNAL=" + scenario.internal();
      if (scenario.expectedLicence() == null) {
        assertThat(body)
            .as(description)
            .doesNotContain("<footer", LICENCE_DEFAULT, LICENCE_INTERNAL);
        continue;
      }
      assertThat(countOccurrences(body, "<footer")).as(description).isEqualTo(1);
      String footer = footerOf(body);
      assertThat(footer)
          .as(description)
          .contains(scenario.expectedLicence())
          .contains(InterfaceTexts.of("nl").text(InterfaceTexts.LICENCE_LABEL))
          .contains(
              "<a href=\""
                  + scenario.expectedLicence()
                  + "\">"
                  + scenario.expectedLicence()
                  + "</a>");
      String other =
          LICENCE_DEFAULT.equals(scenario.expectedLicence()) ? LICENCE_INTERNAL : LICENCE_DEFAULT;
      assertThat(footer).as(description).doesNotContain(other);
    }
  }

  private static int countOccurrences(String text, String token) {
    int count = 0;
    for (int at = text.indexOf(token); at >= 0; at = text.indexOf(token, at + token.length())) {
      count++;
    }
    return count;
  }

  private static String footerOf(String html) {
    int start = html.indexOf("<footer");
    int end = html.indexOf("</footer>");
    assertThat(start).as("the page carries a footer").isGreaterThanOrEqualTo(0);
    assertThat(end).as("the footer closes").isGreaterThan(start);
    return html.substring(start, end + "</footer>".length());
  }

  @FunctionalInterface
  private interface HandlerCall {
    ResponseEntity<?> serve(
        TenantConfiguration tenant, SpringTemplateEngine engine, HttpServletRequest request)
        throws Exception;
  }

  private static void assertModelScenarios(String template, HandlerCall call) throws Exception {
    for (Scenario scenario : scenarios()) {
      assertModel(
          template,
          call,
          tenantFor(scenario.host()),
          scenario.internal() ? "INTERNAL" : "public",
          scenario.expectedLicence());
    }
  }

  private static void assertModel(
      String template,
      HandlerCall call,
      TenantConfiguration tenant,
      String level,
      String expectedLicence)
      throws Exception {
    SpringTemplateEngine engine = mock(SpringTemplateEngine.class);
    when(engine.process(anyString(), any(IContext.class))).thenReturn("<html></html>");
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setMethod("GET");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant);
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, level);
    call.serve(tenant, engine, request);
    ArgumentCaptor<IContext> captor = ArgumentCaptor.forClass(IContext.class);
    verify(engine).process(eq(template), captor.capture());
    IContext context = captor.getValue();
    String description = template + " tenant=" + tenant.id() + " level=" + level;
    assertThat(context.containsVariable("licence")).as(description).isTrue();
    assertThat(context.getVariable("licence")).as(description).isEqualTo(expectedLicence);
    Object texts = context.getVariable("texts");
    assertThat(texts).as(description).isInstanceOf(Map.class);
    assertThat(((Map<?, ?>) texts).get("licenceLabel"))
        .as(description)
        .isEqualTo(InterfaceTexts.of("nl").text(InterfaceTexts.LICENCE_LABEL));
  }

  @Test
  void editorFooterMatchesTheResolvedLicenceAndNoLicenceBehaviour() throws Exception {
    assertFooterScenarios("/editor");
  }

  @Test
  void eventsFooterMatchesTheResolvedLicenceAndNoLicenceBehaviour() throws Exception {
    assertFooterScenarios("/events");
  }

  @Test
  void portalFooterMatchesTheResolvedLicenceAndNoLicenceBehaviour() throws Exception {
    assertFooterScenarios("/portal");
  }

  @Test
  void searchFooterMatchesTheResolvedLicenceAndNoLicenceBehaviour() throws Exception {
    assertFooterScenarios("/search");
  }

  @Test
  void editorLinkHeadersRemainAtTheMeasuredBaseline() throws Exception {
    assertLinkBaseline("/editor");
  }

  @Test
  void eventsLinkHeadersRemainAtTheMeasuredBaseline() throws Exception {
    assertLinkBaseline("/events");
  }

  @Test
  void portalLinkHeadersRemainAtTheMeasuredBaseline() throws Exception {
    assertLinkBaseline("/portal");
  }

  @Test
  void searchLinkHeadersRemainAtTheMeasuredBaseline() throws Exception {
    assertLinkBaseline("/search");
  }

  @Test
  void editorModelCarriesTheResolvedLicenceAndLabel() throws Exception {
    assertModelScenarios(
        "editor",
        (tenant, engine, request) -> new QueryEditorHandler(tenant, engine).serve(request));
  }

  @Test
  void eventsModelCarriesTheResolvedLicenceAndLabel() throws Exception {
    assertModelScenarios(
        "events",
        (tenant, engine, request) ->
            new EventsEndpointHandler(
                    tenant,
                    TestApp.endpoint(EndpointConfiguration.Kind.EVENTS, "/events"),
                    null,
                    engine)
                .serve(request));
  }

  @Test
  void portalModelCarriesTheResolvedLicenceAndLabel() throws Exception {
    assertModelScenarios(
        "portal",
        (tenant, engine, request) -> {
          PortalEndpointHandler handler =
              new PortalEndpointHandler(
                  tenant,
                  TestApp.endpoint(EndpointConfiguration.Kind.PORTAL, "/portal"),
                  List.of(tenant),
                  null,
                  engine);
          try {
            return handler.serve(request);
          } finally {
            handler.close();
          }
        });
  }

  @Test
  void searchModelCarriesTheResolvedLicenceAndLabel() throws Exception {
    assertModelScenarios(
        "search",
        (tenant, engine, request) ->
            new SearchEndpointHandler(
                    tenant,
                    TestApp.endpoint(EndpointConfiguration.Kind.SEARCH, "/search"),
                    null,
                    null,
                    engine,
                    null)
                .serve(request));
  }

  @Test
  void descriptionKeepsOneDefaultFooterAndOneLicenceTriple() throws Exception {
    for (boolean internal : new boolean[] {false, true}) {
      MvcResult html = perform(OVERRIDE_HOST, internal, "/.well-known/void");
      String body = html.getResponse().getContentAsString();
      assertThat(countOccurrences(body, "<footer")).isEqualTo(1);
      assertThat(footerOf(body)).contains(LICENCE_DEFAULT).doesNotContain(LICENCE_INTERNAL);

      var request = get("/.well-known/void").with(serverName(OVERRIDE_HOST)).accept("text/turtle");
      if (internal) {
        request = request.with(internal());
      }
      MvcResult rdf = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
      Model model = ModelFactory.createDefaultModel();
      RDFDataMgr.read(
          model,
          new ByteArrayInputStream(
              rdf.getResponse().getContentAsString().getBytes(StandardCharsets.UTF_8)),
          Lang.TURTLE);
      var licences = model.listStatements(null, DCTerms.license, (RDFNode) null).toList();
      assertThat(licences).hasSize(1);
      assertThat(licences.get(0).getObject().asResource().getURI()).isEqualTo(LICENCE_DEFAULT);
    }
  }

  @Test
  void hierarchyRemainsAFragmentWithoutItsOwnFooter() {
    Map<String, Object> node =
        Map.of(
            "uri", "https://example.org/concept/top",
            "label", "Top concept",
            "children", List.of());
    Map<String, Object> model =
        Map.of(
            "nodes", List.of(node),
            "licence", LICENCE_DEFAULT,
            "texts", Map.of("licenceLabel", "Licence:"));
    String fragment = templateEngine.process("hierarchy", new Context(Locale.ENGLISH, model));
    assertThat(fragment)
        .contains("href=\"https://example.org/concept/top\"")
        .contains(">Top concept</a>");
    assertThat(fragment)
        .doesNotContain("<footer", "licence", "license", LICENCE_DEFAULT, "Licence:");
  }
}
