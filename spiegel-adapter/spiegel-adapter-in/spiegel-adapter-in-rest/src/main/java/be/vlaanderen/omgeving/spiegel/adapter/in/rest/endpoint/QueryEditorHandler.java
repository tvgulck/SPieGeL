package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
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
                Locale.ENGLISH, editorModel(language.language(), request.getParameter("query"))));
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
   * The model of the editor page: the tenant's title, the Comunica URL (the pinned CDN URL, or the
   * tenant's self-hosted {@code script-url} of feature 055), the serialized source list, the
   * tenant's example queries and a default query — the {@code query} request parameter when given
   * (the no-JavaScript path of the example links), otherwise a fixed default.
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
  private Map<String, Object> editorModel(String pageLang, String queryParam) {
    Map<String, Object> view = new LinkedHashMap<>();
    InterfaceTexts texts = InterfaceTexts.of(pageLang);
    view.put("pageLang", pageLang);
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
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    view.put("texts", textLabels);
    TenantConfiguration.QueryEditor queryEditor = tenant.queryEditor();
    view.put("communicaUrl", queryEditor.comunicaScriptUrl());
    view.put("communicaVersion", queryEditor.comunicaVersion());
    view.put("sourcesJson", sourcesJson());
    view.put(
        "defaultQuery",
        queryParam != null && !queryParam.isBlank()
            ? queryParam
            : "SELECT * WHERE { ?s ?p ?o } LIMIT 10");
    view.put("examples", exampleViews());
    view.put("examplesJson", examplesJson());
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
   * The tenant's example queries as JSON, ready for the small client script that fills the textarea
   * when a visitor chooses an example: one {@code {"name":…,"query":…}} object per example, in the
   * same order as the server-rendered list.
   */
  private String examplesJson() {
    StringBuilder json = new StringBuilder("[");
    List<TenantConfiguration.ExampleQuery> examples = tenant.examples();
    for (int i = 0; i < examples.size(); i++) {
      if (i > 0) {
        json.append(',');
      }
      json.append("{\"name\":\"")
          .append(escapeJson(examples.get(i).name()))
          .append("\",\"query\":\"")
          .append(escapeJson(examples.get(i).query()))
          .append("\"}");
    }
    return json.append(']').toString();
  }

  /**
   * The tenant's source list as JSON, ready for Comunica: one {@code {"type":"sparql","value":…}}
   * object per {@code sparql} endpoint of the tenant, its URL formed from the tenant's base and the
   * endpoint's path. Document endpoints are URI templates, not queryable sources, so they are not
   * serialized; federating over the sources of several domains (the portal of ADR 0025) is a later
   * phase.
   */
  private String sourcesJson() {
    StringBuilder json = new StringBuilder("[");
    List<String> sources = new ArrayList<>();
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      if (endpoint.kind() == EndpointConfiguration.Kind.SPARQL) {
        sources.add(tenant.base() + endpoint.path());
      }
    }
    for (int i = 0; i < sources.size(); i++) {
      if (i > 0) {
        json.append(',');
      }
      json.append("{\"type\":\"sparql\",\"value\":\"")
          .append(escapeJson(sources.get(i)))
          .append("\"}");
    }
    return json.append(']').toString();
  }

  /** Escapes a string for embedding in a JSON data block inside a {@code <script>} element. */
  private static String escapeJson(String value) {
    return value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        // keep the data block from breaking out of its <script> element
        .replace("<", "\\u003C")
        .replace(">", "\\u003E")
        .replace("\n", "\\n")
        .replace("\r", "\\r");
  }

  /**
   * The Content-Security-Policy of the editor page (NFR-UI-03): scripts from SPieGeL's own host,
   * the inline wiring script and the Comunica build host — the pinned CDN host by default, or the
   * host of the tenant's self-hosted {@code script-url} when it overrides the CDN URL (feature 055,
   * phase 4); connections to SPieGeL's own host and to the https SPARQL endpoints Comunica
   * federates over.
   */
  private String contentSecurityPolicy() {
    String communicaHost = URI.create(tenant.queryEditor().comunicaScriptUrl()).getHost();
    return "default-src 'self'; script-src 'self' 'unsafe-inline' https://"
        + communicaHost
        + "; connect-src 'self' https:; img-src 'self'";
  }
}
