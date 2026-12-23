package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.List;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;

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
 * </ul>
 *
 * <p>The event members stay blank nodes (ADR 0023, decision 3): SPieGeL adds no triples about the
 * affected resources themselves. The two paths are emitted only when the stream actually has
 * members carrying the values they point at; an empty stream declares no paths. The view nodes are
 * blank nodes, like the {@code hydra:view} of {@link HydraListPage}.
 */
public final class LdesTreePage {

  /** The Linked Data Event Streams vocabulary namespace. */
  public static final String LDES_NS = "https://w3id.org/ldes#";

  /** The TREE hypermedia vocabulary namespace. */
  public static final String TREE_NS = "https://w3id.org/tree#";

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
    // The stream is a Linked Data Event Stream, next to the hydra:Collection.
    model.add(collection, RDF.type, model.createResource(LDES_NS + "EventStream"));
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
    }
  }
}
