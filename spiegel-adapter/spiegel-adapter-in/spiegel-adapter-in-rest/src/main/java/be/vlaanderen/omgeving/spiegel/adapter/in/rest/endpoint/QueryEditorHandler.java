package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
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
 * TenantConfiguration.QueryEditor#DEFAULT_COMMUNICA_VERSION}), and carries the tenant's source list
 * — the URLs of its {@code sparql} endpoints — as a JSON data block the client script reads. Phase
 * 3 loads the pinned build from the Comunica project's own host rather than from SPieGeL's host
 * (ADR 0025, decision 6): the editor needs network access to that host and does not work offline;
 * serving the pinned file from SPieGeL's own host is a later phase. A tenant that does not enable
 * {@code query-editor} gets no route at all and answers 404, exactly as before feature 052.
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
            "editor", new Context(Locale.ENGLISH, editorModel(language.language())));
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
   * The model of the editor page: the tenant's title, the pinned Comunica URL, the serialized
   * source list and a default query.
   */
  private Map<String, Object> editorModel(String pageLang) {
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("pageLang", pageLang);
    view.put(
        "tenantTitle",
        tenant.dataset() != null && tenant.dataset().title() != null
            ? tenant.dataset().title()
            : tenant.id());
    view.put("editorUri", tenant.base() + PATH);
    TenantConfiguration.QueryEditor queryEditor = tenant.queryEditor();
    view.put("communicaUrl", queryEditor.comunicaScriptUrl());
    view.put("communicaVersion", queryEditor.comunicaVersion());
    view.put("sourcesJson", sourcesJson());
    view.put("defaultQuery", "SELECT * WHERE { ?s ?p ?o } LIMIT 10");
    return view;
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
   * the inline wiring script and the pinned Comunica build host; connections to SPieGeL's own host
   * and to the https SPARQL endpoints Comunica federates over.
   */
  private String contentSecurityPolicy() {
    String communicaHost = URI.create(tenant.queryEditor().comunicaScriptUrl()).getHost();
    return "default-src 'self'; script-src 'self' 'unsafe-inline' https://"
        + communicaHost
        + "; connect-src 'self' https:; img-src 'self'";
  }
}
