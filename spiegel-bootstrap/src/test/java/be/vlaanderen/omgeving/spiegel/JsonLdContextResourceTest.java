package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The frozen JSON-LD context SPieGeL ships at {@code context/v1.jsonld} and serves through the
 * static endpoint configured in {@code application.yml} (ADR 0017, decisions 2 to 4). A published
 * context only grows, so these tests pin the terms of version 1.
 */
class JsonLdContextResourceTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static JsonNode shippedContext() throws Exception {
    InputStream in = JsonLdContextResourceTest.class.getResourceAsStream("/context/v1.jsonld");
    assertThat(in).as("the shipped context /context/v1.jsonld on the classpath").isNotNull();
    try (in) {
      return MAPPER.readTree(in);
    }
  }

  @Test
  void shippedContextIsValidJsonWithAJsonLd11Context() throws Exception {
    JsonNode root = shippedContext();
    assertThat(root.has("@context")).isTrue();
    assertThat(root.get("@context").get("@version").asDouble()).isEqualTo(1.1);
  }

  @Test
  void shippedContextAliasesIdAndType() throws Exception {
    JsonNode context = shippedContext().get("@context");
    assertThat(context.get("id").asText()).isEqualTo("@id");
    JsonNode type = context.get("type");
    assertThat(type.get("@id").asText()).isEqualTo("rdf:type");
    assertThat(type.get("@type").asText()).isEqualTo("@id");
  }

  @Test
  void shippedContextDefinesTheCommonTermsAndPrefixes() throws Exception {
    JsonNode context = shippedContext().get("@context");
    assertThat(context.get("label").asText()).isEqualTo("rdfs:label");
    assertThat(context.get("prefLabel").asText()).isEqualTo("skos:prefLabel");
    assertThat(context.get("title").asText()).isEqualTo("dct:title");
    assertThat(context.get("primaryTopic").get("@id").asText()).isEqualTo("foaf:primaryTopic");
    assertThat(context.get("primaryTopic").get("@type").asText()).isEqualTo("@id");
    assertThat(context.get("page").get("@id").asText()).isEqualTo("foaf:page");
    assertThat(context.get("page").get("@type").asText()).isEqualTo("@id");
    for (String prefix : new String[] {"rdf", "rdfs", "skos", "dct", "foaf", "schema"}) {
      assertThat(context.has(prefix)).as("prefix %s", prefix).isTrue();
      assertThat(context.get(prefix).asText()).startsWith("http");
    }
  }
}
