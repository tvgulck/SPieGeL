package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the inert JSON data blocks of the editor pages (feature 096, phase 1; spec 096
 * AC-3.5, AC-6.1): the escaping that keeps a value inside its {@code <script>} data island, and the
 * exact shape of the example, prefix and source blocks both editor pages carry.
 */
class JsonDataBlocksTest {

  @Test
  void escapeJsonKeepsAValueInsideItsScriptElement() {
    assertThat(JsonDataBlocks.escapeJson("a<b>c")).isEqualTo("a\\u003Cb\\u003Ec");
    assertThat(JsonDataBlocks.escapeJson("say \"hi\"")).isEqualTo("say \\\"hi\\\"");
    assertThat(JsonDataBlocks.escapeJson("back\\slash")).isEqualTo("back\\\\slash");
    assertThat(JsonDataBlocks.escapeJson("line\nbreak")).isEqualTo("line\\nbreak");
    assertThat(JsonDataBlocks.escapeJson("carriage\rreturn")).isEqualTo("carriage\\rreturn");
    // The dangerous combination: a closing script tag can never appear literally.
    assertThat(JsonDataBlocks.escapeJson("</script>")).isEqualTo("\\u003C/script\\u003E");
  }

  @Test
  void examplesJsonCarriesNameAndQueryInListOrder() {
    List<TenantConfiguration.ExampleQuery> examples =
        List.of(
            new TenantConfiguration.ExampleQuery("First", "one", "SELECT ?s WHERE { ?s ?p ?o }"),
            new TenantConfiguration.ExampleQuery("Second", null, "ASK { ?s ?p ?o }"));
    assertThat(JsonDataBlocks.examplesJson(examples))
        .isEqualTo(
            "[{\"name\":\"First\",\"query\":\"SELECT ?s WHERE { ?s ?p ?o }\"},"
                + "{\"name\":\"Second\",\"query\":\"ASK { ?s ?p ?o }\"}]");
    assertThat(JsonDataBlocks.examplesJson(List.of())).isEqualTo("[]");
  }

  @Test
  void examplesJsonEscapesNastyValues() {
    List<TenantConfiguration.ExampleQuery> examples =
        List.of(
            new TenantConfiguration.ExampleQuery(
                "Nasty <example>", null, "SELECT ?s WHERE { ?s <http://example.org/p> \"q\" }\n"));
    assertThat(JsonDataBlocks.examplesJson(examples))
        .isEqualTo(
            "[{\"name\":\"Nasty \\u003Cexample\\u003E\",\"query\":\"SELECT ?s WHERE { ?s "
                + "\\u003Chttp://example.org/p\\u003E \\\"q\\\" }\\n\"}]");
  }

  @Test
  void prefixesJsonCarriesOneLineObjectPerPrefixLine() {
    assertThat(
            JsonDataBlocks.prefixesJson(
                List.of(
                    "PREFIX skos: <http://www.w3.org/2004/02/skos/core#>",
                    "PREFIX ex: <http://example.org/>")))
        .isEqualTo(
            "[{\"line\":\"PREFIX skos: \\u003Chttp://www.w3.org/2004/02/skos/core#\\u003E\"},"
                + "{\"line\":\"PREFIX ex: \\u003Chttp://example.org/\\u003E\"}]");
    assertThat(JsonDataBlocks.prefixesJson(List.of())).isEqualTo("[]");
  }

  @Test
  void sourcesJsonCarriesOneSparqlSourceObjectPerUrl() {
    assertThat(JsonDataBlocks.sourcesJson(List.of("https://data.example.org/sparql")))
        .isEqualTo("[{\"type\":\"sparql\",\"value\":\"https://data.example.org/sparql\"}]");
    assertThat(JsonDataBlocks.sourcesJson(List.of())).isEqualTo("[]");
  }
}
