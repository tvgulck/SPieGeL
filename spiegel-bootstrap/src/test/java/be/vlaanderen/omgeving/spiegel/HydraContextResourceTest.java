package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The fixed JSON-LD 1.1 context SPieGeL ships at {@code context/hydra.jsonld} for paged lists of
 * large properties (ADR 0015, decisions 2 and 10), served through the static endpoint configured in
 * {@code application.yml}, so {@code /context/hydra.jsonld} resolves to it. A published context
 * only grows, so these tests pin its Hydra terms.
 */
class HydraContextResourceTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static JsonNode shippedContext() throws Exception {
    InputStream in = HydraContextResourceTest.class.getResourceAsStream("/context/hydra.jsonld");
    assertThat(in).as("the shipped context /context/hydra.jsonld on the classpath").isNotNull();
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
  void shippedContextDefinesTheHydraPrefix() throws Exception {
    JsonNode context = shippedContext().get("@context");
    assertThat(context.get("hydra").asText()).isEqualTo("http://www.w3.org/ns/hydra/core#");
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
  void shippedContextMapsTheCollectionTermsToHydraWithTypeId() throws Exception {
    JsonNode context = shippedContext().get("@context");
    for (String term :
        new String[] {
          "Collection", "member", "PartialCollectionView", "first", "previous", "next", "view"
        }) {
      JsonNode mapping = context.get(term);
      assertThat(mapping).as("term %s", term).isNotNull();
      assertThat(mapping.get("@id").asText()).isEqualTo("hydra:" + term);
      assertThat(mapping.get("@type").asText()).isEqualTo("@id");
    }
  }

  @Test
  void shippedContextMapsTotalItemsToHydraAsAPlainTerm() throws Exception {
    JsonNode totalItems = shippedContext().get("@context").get("totalItems");
    assertThat(totalItems).isNotNull();
    assertThat(totalItems.isTextual()).isTrue();
    assertThat(totalItems.asText()).isEqualTo("hydra:totalItems");
  }

  @Test
  void shippedContextDefinesTheLabelTermsAndTheirPrefixes() throws Exception {
    JsonNode context = shippedContext().get("@context");
    assertThat(context.get("label").asText()).isEqualTo("rdfs:label");
    assertThat(context.get("prefLabel").asText()).isEqualTo("skos:prefLabel");
    assertThat(context.get("title").asText()).isEqualTo("dct:title");
    for (String prefix : new String[] {"rdf", "rdfs", "skos", "dct"}) {
      assertThat(context.has(prefix)).as("prefix %s", prefix).isTrue();
      assertThat(context.get(prefix).asText()).startsWith("http");
    }
  }
}
