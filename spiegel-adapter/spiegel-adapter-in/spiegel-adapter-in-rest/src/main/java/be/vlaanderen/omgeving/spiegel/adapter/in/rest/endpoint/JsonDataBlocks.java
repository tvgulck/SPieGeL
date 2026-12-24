package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.List;

/**
 * The inert JSON data blocks of the editor pages (feature 096, phase 1, ADR 0124 decision 5; spec
 * 096 AC-3.5, AC-6.1): the example queries, the prefix lines and the source list a page carries as
 * {@code <script type="application/json">} data islands, so the island script reads them from the
 * page model instead of fetching them from the endpoint (NFR-OPS-08). The blocks are data, not
 * executable scripts: the strict CSP allows them and the jsoup structural guard never flags them.
 *
 * <p>The escaping keeps a value from breaking out of its {@code <script>} element: literal {@code
 * <} and {@code >} leave the block as the unicode escapes {@code \u003C} and {@code \u003E}, and
 * quotes, backslashes and line breaks are escaped the way JSON requires. This is the escaping
 * {@code QueryEditorHandler} used for its example and source blocks since feature 055, now shared
 * by both editor pages.
 */
final class JsonDataBlocks {

  private JsonDataBlocks() {}

  /** Escapes a string for embedding in a JSON data block inside a {@code <script>} element. */
  static String escapeJson(String value) {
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
   * The example queries as JSON: one {@code {"name":…,"query":…}} object per example, in the same
   * order as the server-rendered list, so the island can fill the editor when a visitor chooses an
   * example (feature 055 pattern, now shared with the {@code /sparql} page).
   */
  static String examplesJson(List<TenantConfiguration.ExampleQuery> examples) {
    StringBuilder json = new StringBuilder("[");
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
   * The tenant's {@code PREFIX} lines as JSON: one {@code {"line":…}} object per line, in the same
   * order as the server-rendered prefix list, so the island can insert them into the editor on
   * request.
   */
  static String prefixesJson(List<String> lines) {
    StringBuilder json = new StringBuilder("[");
    for (int i = 0; i < lines.size(); i++) {
      if (i > 0) {
        json.append(',');
      }
      json.append("{\"line\":\"").append(escapeJson(lines.get(i))).append("\"}");
    }
    return json.append(']').toString();
  }

  /**
   * The tenant's source list as JSON, ready for Comunica on the {@code /editor} page: one {@code
   * {"type":"sparql","value":…}} object per source URL.
   */
  static String sourcesJson(List<String> sources) {
    StringBuilder json = new StringBuilder("[");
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
}
