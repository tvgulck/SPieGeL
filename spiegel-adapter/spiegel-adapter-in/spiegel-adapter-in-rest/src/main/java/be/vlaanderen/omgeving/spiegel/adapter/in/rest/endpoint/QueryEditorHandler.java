package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.UriUtils;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * The opt-in federated query editor of one tenant (FR-HTML-08, feature 052, phase 3, ADR 0025): an
 * HTML page at {@code /editor} with a SPARQL query textarea and a results area, wired to Comunica
 * for client-side federated querying over the tenant's published sources. The query runs in the
 * visitor's browser; SPieGeL runs no federated query on the server and {@code /sparql} keeps
 * refusing {@code SERVICE} (ADR 0011).
 *
 * <p>The page loads Comunica from a pinned CDN URL built from the tenant's {@code
 * query-editor.comunica-version} (default {@link
 * TenantConfiguration.QueryEditor#DEFAULT_COMMUNICA_VERSION}), unless the tenant overrides it with
 * the self-hosting option {@code query-editor.script-url} (feature 055, phase 4, ADR 0083), and
 * carries the tenant's source list — the URLs of its {@code sparql} endpoints — as a JSON data
 * block the client script reads. Phase 3 loaded the pinned build from the Comunica project's own
 * host rather than from SPieGeL's host (ADR 0025, decision 6): the editor needs network access to
 * that host and does not work offline; {@code script-url} now lets a deployment serve the pinned
 * file from its own host, while bundling the engine binary itself into the jar remains a later
 * phase. A tenant that does not enable {@code query-editor} gets no route at all and answers 404,
 * exactly as before feature 052.
 *
 * <p>Phase 4 (feature 055, ADR 0083) also lists the tenant's configured example queries (feature
 * 034, FR-SPARQL-04) next to the textarea: a server-rendered list of links plus a small script that
 * fills the textarea with the chosen example's SPARQL. Without JavaScript the page remains usable
 * as a list of links — each link points back at {@code /editor?query=…}, which pre-fills the
 * textarea server-side.
 *
 * <p>Feature 096, phase 1 (ADR 0124, decision 7; spec 096 AC-3.2): that wiring script is no longer
 * inline. It moved into the external, pinned island script ({@link EditorIsland}) that the page
 * references, together with the {@code /sparql} page's editor upgrade, and the page's
 * Content-Security-Policy lost its recorded {@code 'unsafe-inline'} deviation. The client-side
 * behaviour is unchanged: example filling, the Comunica run and the results rendering into the
 * existing {@code aria-live} region read the same inert JSON data blocks as before. The textarea
 * itself stays a plain textarea in phase 1 — the CodeMirror upgrade of this page belongs to phase 2
 * (ADR 0124, decision 10).
 */
public class QueryEditorHandler {

  /** The path of the editor page on every tenant that enables it. */
  public static final String PATH = "/editor";

  private final TenantConfiguration tenant;
  private final SpringTemplateEngine templateEngine;
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();

  public QueryEditorHandler(TenantConfiguration tenant, SpringTemplateEngine templateEngine) {
    this.tenant = tenant;
    this.templateEngine = templateEngine;
  }

  /** Handles a request for the editor page of this tenant. */
  public ResponseEntity<?> serve(HttpServletRequest request) {
    LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
    String html =
        templateEngine.process(
            "editor",
            new Context(
                Locale.ENGLISH,
                editorModel(
                    language.language(),
                    request.getParameter("query"),
                    LicenceResolver.licenceOf(request))));
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
            .header(HttpHeaders.CONTENT_LANGUAGE, language.language())
            .header("Content-Security-Policy", contentSecurityPolicy());
    if (language.byHeader()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
    }
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, html);
  }

  /**
   * The model of the editor page: the caller-resolved licence (ADR 0120 decision 6, approved
   * 2026-12-25), the tenant's title, the Comunica URL (the pinned CDN URL, or the tenant's
   * self-hosted {@code script-url} of feature 055), the serialized source list, the tenant's
   * example queries and a default query — the {@code query} request parameter when given (the
   * no-JavaScript path of the example links), otherwise a fixed default.
   *
   * <p>Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed labels of the editor
   * template — the title and heading words, the query label, the run button, the example-queries,
   * sources and results headings and notes — follow the negotiated page language through {@link
   * InterfaceTexts}, carried on the view as the {@code texts} map, the same mechanism feature 074
   * wired into {@link HtmlView}. The base bundle holds the current words, so a page in a language
   * without a bundle renders byte-identical to before; since feature 078 (ADR 0106) the default
   * language nl renders Dutch on purpose. The multi-line introduction paragraph, the sources-list
   * item (its word holds an apostrophe, which {@code th:text} escapes — see ADR 0112, decision 4)
   * and the client-side script strings stay fixed in this phase. Every key is always present: SpEL
   * map access fails on absent keys.
   */
  private Map<String, Object> editorModel(String pageLang, String queryParam, String licence) {
    Map<String, Object> view = new LinkedHashMap<>();
    InterfaceTexts texts = InterfaceTexts.of(pageLang);
    view.put("pageLang", pageLang);
    // FR-META-02 (ADR 0120 decision 6, approved 2026-12-25): the caller-resolved footer licence.
    view.put("licence", licence);
    view.put(
        "tenantTitle",
        tenant.dataset() != null && tenant.dataset().title() != null
            ? tenant.dataset().title()
            : tenant.id());
    view.put("editorUri", tenant.base() + PATH);
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("editorTitle", texts.text(InterfaceTexts.EDITOR_TITLE));
    textLabels.put("editorHeading", texts.text(InterfaceTexts.EDITOR_HEADING));
    textLabels.put("queryLabel", texts.text(InterfaceTexts.QUERY_LABEL));
    textLabels.put("runLabel", texts.text(InterfaceTexts.RUN_LABEL));
    textLabels.put("exampleQueriesLabel", texts.text(InterfaceTexts.EXAMPLE_QUERIES_LABEL));
    textLabels.put("editorChooseExample", texts.text(InterfaceTexts.EDITOR_CHOOSE_EXAMPLE));
    textLabels.put("sourcesLabel", texts.text(InterfaceTexts.SOURCES_LABEL));
    textLabels.put("editorSourcesNote", texts.text(InterfaceTexts.EDITOR_SOURCES_NOTE));
    textLabels.put("resultsLabel", texts.text(InterfaceTexts.RESULTS_LABEL));
    textLabels.put("editorNoQueryRun", texts.text(InterfaceTexts.EDITOR_NO_QUERY_RUN));
    // Feature 089 (ADR 0117, decision 4): the skip link's text is an interface text too.
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    view.put("texts", textLabels);
    TenantConfiguration.QueryEditor queryEditor = tenant.queryEditor();
    view.put("communicaUrl", queryEditor.comunicaScriptUrl());
    view.put("communicaVersion", queryEditor.comunicaVersion());
    view.put("sourcesJson", JsonDataBlocks.sourcesJson(sourceUrls()));
    view.put(
        "defaultQuery",
        queryParam != null && !queryParam.isBlank()
            ? queryParam
            : "SELECT * WHERE { ?s ?p ?o } LIMIT 10");
    view.put("examples", exampleViews());
    view.put("examplesJson", JsonDataBlocks.examplesJson(tenant.examples()));
    // Feature 096, phase 1 (ADR 0124, decision 7; spec 096 AC-3.2): the page references the
    // external, pinned island script instead of carrying an inline wiring script.
    view.put("islandScriptUrl", EditorIsland.scriptUrl(tenant));
    return view;
  }

  /**
   * The tenant's example queries (feature 034, FR-SPARQL-04) as view objects for the editor page:
   * name, description and a link back at {@code /editor?query=…} that pre-fills the textarea
   * server-side, so the list remains usable without JavaScript.
   */
  private List<Map<String, String>> exampleViews() {
    List<Map<String, String>> exampleViews = new ArrayList<>();
    for (TenantConfiguration.ExampleQuery example : tenant.examples()) {
      Map<String, String> exampleView = new LinkedHashMap<>();
      exampleView.put("name", example.name());
      exampleView.put("description", example.description() != null ? example.description() : "");
      exampleView.put(
          "url",
          tenant.base()
              + PATH
              + "?query="
              + UriUtils.encodeQueryParam(example.query(), StandardCharsets.UTF_8));
      exampleViews.add(exampleView);
    }
    return exampleViews;
  }

  /**
   * The URLs of the tenant's {@code sparql} endpoints, the source list Comunica federates over on
   * the editor page. Document endpoints are URI templates, not queryable sources, so they are not
   * included; federating over the sources of several domains (the portal of ADR 0025) is a later
   * phase. The list is serialized as an inert JSON data block by {@link
   * JsonDataBlocks#sourcesJson(List)} — feature 096, phase 1, shares that block building and its
   * escaping with the {@code /sparql} page (ADR 0124, decision 5).
   */
  private List<String> sourceUrls() {
    List<String> sources = new ArrayList<>();
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      if (endpoint.kind() == EndpointConfiguration.Kind.SPARQL) {
        sources.add(tenant.base() + endpoint.path());
      }
    }
    return sources;
  }

  /**
   * The Content-Security-Policy of the editor page (NFR-UI-03): scripts from SPieGeL's own host —
   * the external, pinned island script of feature 096 phase 1 — and the Comunica build host (the
   * pinned CDN host by default, or the host of the tenant's self-hosted {@code script-url} when it
   * overrides the CDN URL, feature 055 phase 4); connections to SPieGeL's own host and to the https
   * SPARQL endpoints Comunica federates over.
   *
   * <p>Feature 096, phase 1 (ADR 0124, decision 7; spec 096 AC-3.2): the inline wiring script moved
   * into the external island script, so {@code 'unsafe-inline'} leaves the policy — the recorded
   * NFR-UI-03 deviation of features 052/055 is resolved for this page.
   */
  private String contentSecurityPolicy() {
    String communicaHost = URI.create(tenant.queryEditor().comunicaScriptUrl()).getHost();
    return "default-src 'self'; script-src 'self' https://"
        + communicaHost
        + "; connect-src 'self' https:; img-src 'self'";
  }
}
