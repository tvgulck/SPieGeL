package be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.XSD;

/**
 * Writes a Jena {@link Model} as a framed JSON-LD 1.1 document (ADR 0017, amended 2026-12-17): one
 * {@code @context} — the tenant's context URI — and an array {@code @graph}, in which the described
 * resource is the first object and every other subject that is not already nested in it follows as
 * an object of its own, ordered by IRI. The array is an array even when the resource is the only
 * object, so the shape never depends on the data.
 *
 * <p>Inside an object, blank nodes are nested in place and linked resources appear as objects with
 * what the description holds about them; a reference to a node that was already written — above all
 * the resource itself — holds only its {@code @id}, so the resource is never repeated. Predicates
 * are keys in their full IRI and values are always arrays, so the document stays in expanded form
 * under the context: it is valid JSON-LD that expands to exactly the graph of the model.
 *
 * <p>The frame is built here from the model rather than delegated to a JSON-LD processor's framing
 * API: Titanium's framing (spiked with Jena 6.2 / Titanium 1.7) does not keep the input's node
 * order, repeats the framed root inside other objects and keeps embedded nodes at the top level, so
 * it cannot give the shape the ADR fixes. The output was verified to expand back to the same graph.
 */
public class FramedJsonLdWriter {

  private static final String HYDRA_MEMBER = "http://www.w3.org/ns/hydra/core#member";

  /**
   * Writes the framed JSON-LD document of a description.
   *
   * @param model the description graph, including the {@code foaf:primaryTopic}/{@code foaf:page}
   *     links between the document and the resource
   * @param resourceUri the URI of the described resource, the first object of the {@code @graph}
   * @param contextUri the tenant's context URI, or {@code null} when the tenant configures none
   * @return the framed JSON-LD document as a string
   */
  public String write(Model model, String resourceUri, String contextUri) {
    return write(model, resourceUri, contextUri, List.of());
  }

  /**
   * Writes the framed JSON-LD document with an explicit named-IRI order for {@code hydra:member}.
   * Listed members form the prefix; every unlisted member, including a blank node, keeps its
   * existing model-iteration position in the suffix. No new order is imposed on that suffix.
   *
   * @param model the description graph
   * @param resourceUri the URI of the described resource, the first object of the {@code @graph}
   * @param contextUri the tenant's context URI, or {@code null} when the tenant configures none
   * @param memberOrder named member IRIs in emission order; empty retains the three-argument output
   * @return the framed JSON-LD document as a string
   */
  public String write(
      Model model, String resourceUri, String contextUri, List<String> memberOrder) {
    List<String> order = List.copyOf(memberOrder);
    JsonObjectBuilder document = Json.createObjectBuilder();
    if (contextUri != null) {
      document.add("@context", contextUri);
    }
    Set<String> written = new HashSet<>();
    JsonArrayBuilder graph = Json.createArrayBuilder();
    graph.add(node(model, model.createResource(resourceUri), written, order));
    List<Resource> subjects = new ArrayList<>();
    model.listSubjects().forEachRemaining(subjects::add);
    // Other subjects follow ordered by IRI; blank nodes, which have no IRI, come last.
    subjects.sort(
        Comparator.comparing((Resource subject) -> sortKey(subject), Comparator.naturalOrder()));
    for (Resource subject : subjects) {
      if (!written.contains(nodeId(subject))) {
        graph.add(node(model, subject, written, order));
      }
    }
    document.add("@graph", graph);
    return document.build().toString();
  }

  /**
   * Builds the object of one node: its {@code @id} and, per predicate in IRI order, an array of its
   * values. A value that is a node with triples of its own and that was not written yet is nested
   * in place; any other node value holds only its {@code @id}.
   */
  private static JsonObjectBuilder node(
      Model model, Resource node, Set<String> written, List<String> memberOrder) {
    String id = nodeId(node);
    JsonObjectBuilder object = Json.createObjectBuilder();
    object.add("@id", id);
    written.add(id);
    Map<String, List<JsonValue>> properties = new TreeMap<>();
    model
        .listStatements(node, null, (RDFNode) null)
        .forEachRemaining(
            statement ->
                properties
                    .computeIfAbsent(statement.getPredicate().getURI(), key -> new ArrayList<>())
                    .add(value(model, statement.getObject(), written, memberOrder)));
    properties.forEach(
        (predicate, values) -> {
          JsonArrayBuilder array = Json.createArrayBuilder();
          orderedValues(predicate, values, memberOrder).forEach(array::add);
          object.add(predicate, array);
        });
    return object;
  }

  /**
   * Applies the explicit order to member values only. Values have already been built in model
   * iteration order, so nesting and the {@code written} set keep their legacy behaviour. The stable
   * sort gives listed values their prefix ranks and leaves every unlisted value in that same order.
   */
  private static List<JsonValue> orderedValues(
      String predicate, List<JsonValue> values, List<String> memberOrder) {
    if (!HYDRA_MEMBER.equals(predicate) || memberOrder.isEmpty()) {
      return values;
    }
    Map<String, Integer> ranks = new HashMap<>();
    for (int index = 0; index < memberOrder.size(); index++) {
      ranks.putIfAbsent(memberOrder.get(index), index);
    }
    List<JsonValue> ordered = new ArrayList<>(values);
    ordered.sort(
        Comparator.comparingInt(
            (JsonValue value) ->
                ranks.getOrDefault(
                    value.asJsonObject().getString("@id", null), Integer.MAX_VALUE)));
    return ordered;
  }

  /** Builds the expanded value of one object position: a literal value object, or a node. */
  private static JsonValue value(
      Model model, RDFNode object, Set<String> written, List<String> memberOrder) {
    if (object.isLiteral()) {
      return literalValue(object.asLiteral());
    }
    Resource resource = object.asResource();
    String id = nodeId(resource);
    if (written.contains(id) || !model.listStatements(resource, null, (RDFNode) null).hasNext()) {
      return Json.createObjectBuilder().add("@id", id).build();
    }
    return node(model, resource, written, memberOrder).build();
  }

  /**
   * Builds the expanded form of a literal: {@code @value} with {@code @language} or {@code @type}.
   */
  private static JsonValue literalValue(Literal literal) {
    JsonObjectBuilder value = Json.createObjectBuilder();
    value.add("@value", literal.getLexicalForm());
    if (literal.getLanguage() != null && !literal.getLanguage().isEmpty()) {
      value.add("@language", literal.getLanguage());
    } else if (!XSD.xstring.getURI().equals(literal.getDatatypeURI())) {
      // A simple literal is xsd:string in RDF 1.1 and needs no @type in JSON-LD.
      value.add("@type", literal.getDatatypeURI());
    }
    return value.build();
  }

  /** The {@code @id} of a node: its URI, or {@code _:} followed by the blank node's label. */
  private static String nodeId(Resource node) {
    return node.isAnon() ? "_:" + node.getId().getLabelString() : node.getURI();
  }

  /** The sort key of a subject: its IRI, or, for a blank node, a key that sorts after every IRI. */
  private static String sortKey(Resource subject) {
    return subject.isAnon() ? "\uffff" + subject.getId().getLabelString() : subject.getURI();
  }
}
