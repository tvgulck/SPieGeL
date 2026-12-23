package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.List;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.XSD;

/**
 * Renders the LDES/TREE profile of one page of an event stream on a Jena {@link Model} (feature
 * 051, FR-ES-01 further, ADR 0078), <strong>additively</strong> next to the {@code
 * hydra:Collection} of feature 038 (ADR 0065): existing consumers keep working, and Linked Data
 * Event Stream clients get the TREE hypermedia controls.
 *
 * <p>What this class adds to the page graph, at the page's collection URI:
 *
 * <ul>
 *   <li>{@code <collection> rdf:type ldes:EventStream} — next to the existing {@code
 *       hydra:Collection}
 *   <li>{@code <collection> tree:member <member>} for each member of the page — the same member
 *       nodes as the existing {@code hydra:member} triples
 *   <li>{@code <collection> hydra:view _:view}, a {@code hydra:PartialCollectionView} with {@code
 *       hydra:first} and, when they exist, {@code hydra:previous} and {@code hydra:next} — the page
 *       links of ADR 0015, rendered like {@link HydraListPage}
 *   <li>{@code <collection> tree:view _:node}, a {@code tree:Node} whose {@code tree:previous} and
 *       {@code tree:next} reuse the very same page URIs as the Hydra view
 *   <li>{@code <collection> ldes:timestampPath dct:date} when the stream's members carry a
 *       timestamp: the predicate under which the configured query's {@code ?date} lands on each
 *       member
 *   <li>{@code <collection> ldes:versionOfPath spiegel:about} when the stream has members: the
 *       predicate under which the query's first (member) variable lands on each member, pointing at
 *       the affected resource
 *   <li>{@code <collection> rdf:type tree:Collection} — stated explicitly next to {@code
 *       ldes:EventStream}, which is a subclass of {@code tree:Collection} (feature 083, ADR 0111)
 *   <li>{@code <collection> tree:shape _:shape} and {@code <collection> ldes:shape _:shape} when
 *       the stream has members, to a blank {@code sh:NodeShape} that describes what every member
 *       carries: a {@code spiegel:Event} with exactly one {@code spiegel:eventType} literal, at
 *       most one {@code dct:date} literal and exactly one {@code spiegel:about} link (feature 083,
 *       ADR 0111)
 * </ul>
 *
 * <p>The event members stay blank nodes (ADR 0023, decision 3): SPieGeL adds no triples about the
 * affected resources themselves. The two paths and the shape are emitted only when the stream
 * actually has members carrying the values they point at; an empty stream declares neither. The
 * view nodes and the shape are blank nodes, like the {@code hydra:view} of {@link HydraListPage}:
 * the stream describes itself inline, without a new endpoint or configuration.
 */
public final class LdesTreePage {

  /** The Linked Data Event Streams vocabulary namespace. */
  public static final String LDES_NS = "https://w3id.org/ldes#";

  /** The TREE hypermedia vocabulary namespace. */
  public static final String TREE_NS = "https://w3id.org/tree#";

  /** The SHACL vocabulary namespace, of the shape the stream's members conform to. */
  public static final String SH_NS = "http://www.w3.org/ns/shacl#";

  private LdesTreePage() {}

  /**
   * Renders the LDES/TREE profile of the page on the model.
   *
   * @param model the page graph; it is modified in place
   * @param collectionUri the URI of the page's collection: the stream URI plus the canonical {@code
   *     _page} parameter, the bare stream URI on the first page
   * @param members the member nodes of the page (the objects of its {@code hydra:member} triples)
   * @param list the parsed page request
   * @param documentUri the stream URI, without query string
   * @param hasNext whether the stream holds more events beyond this page
   * @param hasMembers whether the stream has members at all (over every page)
   * @param timestamped whether the stream's members carry a timestamp (the query bound {@code
   *     ?date})
   */
  public static void render(
      Model model,
      String collectionUri,
      List<Resource> members,
      ListRequest list,
      String documentUri,
      boolean hasNext,
      boolean hasMembers,
      boolean timestamped) {
    Resource collection = model.createResource(collectionUri);
    // The stream is a Linked Data Event Stream, next to the hydra:Collection, and — stated
    // explicitly since feature 083 (ADR 0111) — a TREE collection: ldes:EventStream is a subclass
    // of tree:Collection.
    model.add(collection, RDF.type, model.createResource(LDES_NS + "EventStream"));
    model.add(collection, RDF.type, model.createResource(TREE_NS + "Collection"));
    // The members of the page, next to the existing hydra:member triples.
    Property treeMember = model.createProperty(TREE_NS, "member");
    for (Resource member : members) {
      model.add(collection, treeMember, member);
    }

    // The Hydra view of the page (ADR 0015), rendered like HydraListPage: the first page, and
    // the previous and next pages when they exist.
    Resource view = model.createResource();
    model.add(collection, model.createProperty(HydraListPage.NS, "view"), view);
    model.add(view, RDF.type, model.createResource(HydraListPage.NS + "PartialCollectionView"));
    model.add(
        view,
        model.createProperty(HydraListPage.NS, "first"),
        model.createResource(list.uri(documentUri, 1)));
    if (list.page() > 1) {
      model.add(
          view,
          model.createProperty(HydraListPage.NS, "previous"),
          model.createResource(list.uri(documentUri, list.page() - 1)));
    }
    if (hasNext) {
      model.add(
          view,
          model.createProperty(HydraListPage.NS, "next"),
          model.createResource(list.uri(documentUri, list.page() + 1)));
    }

    // The TREE view: a tree:Node whose previous and next reuse the very same page URIs as the
    // Hydra view.
    Resource node = model.createResource();
    model.add(collection, model.createProperty(TREE_NS, "view"), node);
    model.add(node, RDF.type, model.createResource(TREE_NS + "Node"));
    if (list.page() > 1) {
      model.add(
          node,
          model.createProperty(TREE_NS, "previous"),
          model.createResource(list.uri(documentUri, list.page() - 1)));
    }
    if (hasNext) {
      model.add(
          node,
          model.createProperty(TREE_NS, "next"),
          model.createResource(list.uri(documentUri, list.page() + 1)));
    }

    // The LDES paths, pointing at the predicates under which the configured query's variables
    // land on each member; emitted only when the stream has members carrying them.
    if (timestamped) {
      model.add(collection, model.createProperty(LDES_NS, "timestampPath"), DCTerms.date);
    }
    if (hasMembers) {
      model.add(
          collection,
          model.createProperty(LDES_NS, "versionOfPath"),
          model.createProperty(EventsEndpointHandler.SPIEGEL_NS + "about"));
      // Feature 083 (ADR 0111): the shape every member conforms to, linked with tree:shape (TREE)
      // and ldes:shape (LDES) — the collection/member metadata the profile already implies, now
      // stated explicitly. Like versionOfPath it is declared only when the stream has members; an
      // empty stream declares no shape.
      renderShape(model, collection);
    }
  }

  /**
   * Renders the SHACL node shape of the stream's members and links it to the collection with {@code
   * tree:shape} and {@code ldes:shape} (feature 083, ADR 0111). The shape is a blank node, like the
   * view nodes: it is described inline in the page graph, so the stream describes itself without a
   * new endpoint or configuration. It states what the writer already emits per member: a {@code
   * spiegel:Event} with exactly one {@code spiegel:eventType} literal, at most one {@code dct:date}
   * literal and exactly one {@code spiegel:about} link to the affected resource. The placeholder
   * {@code spiegel:} event vocabulary itself is deliberately not replaced (ADR 0078).
   */
  private static void renderShape(Model model, Resource collection) {
    Resource shape = model.createResource();
    model.add(collection, model.createProperty(TREE_NS, "shape"), shape);
    model.add(collection, model.createProperty(LDES_NS, "shape"), shape);
    model.add(shape, RDF.type, model.createResource(SH_NS + "NodeShape"));
    model.add(
        shape,
        model.createProperty(SH_NS, "targetClass"),
        model.createResource(EventsEndpointHandler.SPIEGEL_NS + "Event"));
    addPropertyShape(model, shape, EventsEndpointHandler.SPIEGEL_NS + "eventType", 1, "Literal");
    addPropertyShape(model, shape, DCTerms.getURI() + "date", 0, "Literal");
    addPropertyShape(model, shape, EventsEndpointHandler.SPIEGEL_NS + "about", 1, "IRI");
  }

  /**
   * One {@code sh:property} constraint of the member shape: its {@code sh:path}, its {@code
   * sh:minCount} (omitted when {@code 0}, so the property is optional) and its {@code sh:nodeKind}.
   * Every property carries at most one value, as the writer emits.
   */
  private static void addPropertyShape(
      Model model, Resource shape, String path, int minCount, String nodeKind) {
    Resource property = model.createResource();
    model.add(shape, model.createProperty(SH_NS, "property"), property);
    model.add(property, model.createProperty(SH_NS, "path"), model.createProperty(path));
    if (minCount > 0) {
      model.add(property, model.createProperty(SH_NS, "minCount"), integerLiteral(model, minCount));
    }
    model.add(property, model.createProperty(SH_NS, "maxCount"), integerLiteral(model, 1));
    model.add(
        property, model.createProperty(SH_NS, "nodeKind"), model.createResource(SH_NS + nodeKind));
  }

  /**
   * An {@code xsd:integer} literal, the datatype SHACL requires for {@code sh:minCount} and {@code
   * sh:maxCount}.
   */
  private static Literal integerLiteral(Model model, int value) {
    return model.createTypedLiteral(Integer.toString(value), XSD.integer.getURI());
  }
}
