package be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.junit.jupiter.api.Test;

/** Tests of the framed JSON-LD writer's compatibility and explicit member-order contract. */
class FramedJsonLdWriterTest {

  private static final String HYDRA_MEMBER = "http://www.w3.org/ns/hydra/core#member";

  private final FramedJsonLdWriter writer = new FramedJsonLdWriter();

  @Test
  void threeArgumentOutputIsByteIdentical() {
    Model model = ModelFactory.createDefaultModel();
    Resource resource = model.createResource("https://example.org/id/42");
    model.add(resource, model.createProperty("http://example.org/p"), model.createLiteral("value"));

    String output = writer.write(model, resource.getURI(), null);

    // PIN: this exact string is the pre-feature three-argument output.
    assertThat(output)
        .isEqualTo(
            "{\"@graph\":[{\"@id\":\"https://example.org/id/42\","
                + "\"http://example.org/p\":[{\"@value\":\"value\"}]}]}");
  }

  @Test
  void threeArgumentMemberArrayKeepsModelIterationOrder() {
    Model model = ModelFactory.createDefaultModel();
    Resource collection = model.createResource("https://example.org/collection");
    Property member = model.createProperty(HYDRA_MEMBER);
    model.add(collection, member, model.createResource("https://example.org/a"));
    model.add(collection, member, model.createResource("https://example.org/b"));
    model.add(collection, member, model.createResource("https://example.org/c"));
    List<String> existingOrder =
        model
            .listStatements(collection, member, (RDFNode) null)
            .mapWith(statement -> statement.getObject().asResource().getURI())
            .toList();

    String output = writer.write(model, collection.getURI(), null);

    // PIN: the legacy array follows model iteration order; it is not a sorted contract.
    assertThat(memberIdsOf(output)).containsExactlyElementsOf(existingOrder);
  }

  @Test
  void fourArgumentOverloadAppliesMemberOrderAndKeepsTheSuffixInExistingOrder() {
    Model model = ModelFactory.createDefaultModel();
    Resource collection = model.createResource("https://example.org/collection");
    Property member = model.createProperty(HYDRA_MEMBER);
    model.add(collection, member, model.createResource("https://example.org/a"));
    model.add(collection, member, model.createResource("https://example.org/b"));
    model.add(collection, member, model.createResource("https://example.org/c"));
    model.add(collection, member, model.createResource());
    String legacy = writer.write(model, collection.getURI(), null);
    List<String> existingOrder = memberIdsOf(legacy);
    List<String> namedOrder = existingOrder.stream().filter(id -> !id.startsWith("_:")).toList();
    String first = namedOrder.get(0);
    String second = namedOrder.get(1);
    String blank =
        existingOrder.stream().filter(id -> id.startsWith("_:")).findFirst().orElseThrow();
    List<String> requested = List.of(second, first, "https://example.org/not-present");
    List<String> expected = new ArrayList<>(List.of(second, first));
    existingOrder.stream()
        .filter(id -> !id.equals(first) && !id.equals(second))
        .forEach(expected::add);

    String output = writer.write(model, collection.getURI(), null, requested);

    assertThat(memberIdsOf(output)).containsExactlyElementsOf(expected);
    assertThat(memberIdsOf(output).subList(2, expected.size())).contains(blank);
    assertThat(memberIdsOf(output)).doesNotContain("https://example.org/not-present");
  }

  @Test
  void emptyMemberOrderMatchesTheThreeArgumentOutputExactly() {
    Model model = ModelFactory.createDefaultModel();
    Resource collection = model.createResource("https://example.org/collection");
    model.add(
        collection,
        model.createProperty(HYDRA_MEMBER),
        model.createResource("https://example.org/a"));
    String legacy = writer.write(model, collection.getURI(), null);

    assertThat(writer.write(model, collection.getURI(), null, List.of())).isEqualTo(legacy);
  }

  @Test
  void memberOrderDoesNotReorderOtherPredicates() {
    String related = "https://example.org/related";
    Model model = ModelFactory.createDefaultModel();
    Resource collection = model.createResource("https://example.org/collection");
    model.add(
        collection,
        model.createProperty(HYDRA_MEMBER),
        model.createResource("https://example.org/a"));
    model.add(
        collection, model.createProperty(related), model.createResource("https://example.org/a"));
    model.add(
        collection, model.createProperty(related), model.createResource("https://example.org/b"));
    model.add(
        collection, model.createProperty(related), model.createResource("https://example.org/c"));
    List<String> legacyOrder =
        propertyIdsOf(writer.write(model, collection.getURI(), null), related);

    String output =
        writer.write(
            model,
            collection.getURI(),
            null,
            List.of("https://example.org/c", "https://example.org/a"));

    assertThat(propertyIdsOf(output, related)).containsExactlyElementsOf(legacyOrder);
  }

  private static List<String> memberIdsOf(String document) {
    return propertyIdsOf(document, HYDRA_MEMBER);
  }

  private static List<String> propertyIdsOf(String document, String predicate) {
    JsonObject root =
        Json.createReader(new StringReader(document))
            .readObject()
            .getJsonArray("@graph")
            .getJsonObject(0);
    return root.getJsonArray(predicate).stream()
        .map(JsonValue::asJsonObject)
        .map(value -> value.getString("@id"))
        .toList();
  }
}
