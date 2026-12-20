package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.vocabulary.RDF;

/**
 * Renders one page of a list as a Hydra collection on a Jena {@link Model} (ADR 0015, decisions 1
 * and 2).
 *
 * <p>The use case returns the raw page graph for the profile {@code list}: {@code hydra:member}
 * triples whose objects are the members of the page, whatever else the query fetched about them
 * (their labels, ordered by IRI, are chosen by the query per the tenant's language priority), and,
 * when the store returned N+1 rows, one marker triple with the predicate {@link #HAS_MORE} and the
 * literal {@code "true"} — the extra row itself is dropped by the SPARQL side, so the marker is the
 * only signal that a next page exists. The web adapter does not need the store to know the
 * collection's URI: every {@code hydra:member} triple is re-rooted at the collection URI here, and
 * the marker is consumed (removed) here.
 *
 * <p>What this class adds to the page graph:
 *
 * <ul>
 *   <li>{@code <collection> rdf:type hydra:Collection}
 *   <li>{@code <collection> hydra:member <member>} for each member, re-added in IRI order, so the
 *       members are inserted deterministically; the page's members and their order come from the
 *       query (ordered by IRI with LIMIT/OFFSET, ADR 0015 decision 7), which this class passes
 *       through
 *   <li>{@code <collection> hydra:view _:view}, where the blank node is a {@code
 *       hydra:PartialCollectionView} with {@code hydra:first}, {@code hydra:previous} (not on the
 *       first page) and {@code hydra:next} (only when the store signalled more rows; the last page
 *       has no {@code hydra:next})
 * </ul>
 *
 * <p>The page links are the list URIs of the document at the respective page, built by {@link
 * ListRequest#uri(String, int)}.
 */
public final class HydraListPage {

  /** The Hydra core vocabulary namespace. */
  public static final String NS = "http://www.w3.org/ns/hydra/core#";

  /** The predicate of the marker triple with which the store signals that a next page exists. */
  public static final String HAS_MORE = "https://w3id.org/spiegel/ns/hasMore";

  private HydraListPage() {}

  /**
   * Renders the page on the model.
   *
   * @param model the page graph returned by the use case; it is modified in place
   * @param collectionUri the URI of the collection: the document URI plus the list parameters
   * @param list the parsed list request
   * @param documentUri the document URI, without query string
   */
  public static void render(
      Model model, String collectionUri, ListRequest list, String documentUri) {
    Resource collection = model.createResource(collectionUri);
    Property member = model.createProperty(NS, "member");
    Property hasMore = model.createProperty(HAS_MORE);

    // The members of the page: the objects of every hydra:member triple, whatever their subject.
    List<Statement> memberStatements = model.listStatements(null, member, (RDFNode) null).toList();
    List<Resource> members = new ArrayList<>();
    for (Statement statement : memberStatements) {
      if (statement.getObject().isResource()) {
        members.add(statement.getObject().asResource());
      }
      model.remove(statement);
    }
    // Whether the store returned N+1 rows: the marker triple, whatever its subject, is consumed.
    boolean more = false;
    for (Statement statement : model.listStatements(null, hasMore, (RDFNode) null).toList()) {
      if (statement.getObject().isLiteral()
          && "true".equals(statement.getObject().asLiteral().getString())) {
        more = true;
      }
      model.remove(statement);
    }

    model.add(collection, RDF.type, model.createResource(NS + "Collection"));
    members.sort(byIri());
    for (Resource memberResource : members) {
      model.add(collection, member, memberResource);
    }

    Resource view = model.createResource();
    model.add(collection, model.createProperty(NS, "view"), view);
    model.add(view, RDF.type, model.createResource(NS + "PartialCollectionView"));
    model.add(
        view, model.createProperty(NS, "first"), model.createResource(list.uri(documentUri, 1)));
    if (list.page() > 1) {
      model.add(
          view,
          model.createProperty(NS, "previous"),
          model.createResource(list.uri(documentUri, list.page() - 1)));
    }
    if (more) {
      model.add(
          view,
          model.createProperty(NS, "next"),
          model.createResource(list.uri(documentUri, list.page() + 1)));
    }
  }

  /**
   * Adds a {@code hydra:Collection} at {@code collectionUri} with the given members as {@code
   * hydra:member}, in IRI order (feature 022, FR-HTML-05): the {@code collection} endpoint re-roots
   * the {@code skos:member} triples of a collection's description graph at the request URI, without
   * paging — the description itself keeps its {@code skos:member} triples, and the paged lists of
   * ADR 0015 stay on the document URIs.
   */
  public static void addCollection(Model model, String collectionUri, List<Resource> members) {
    Resource collection = model.createResource(collectionUri);
    Property member = model.createProperty(NS, "member");
    model.add(collection, RDF.type, model.createResource(NS + "Collection"));
    List<Resource> sorted = new ArrayList<>(members);
    sorted.sort(byIri());
    for (Resource memberResource : sorted) {
      model.add(collection, member, memberResource);
    }
  }

  /** The deterministic member order: by IRI, blank nodes last. */
  private static Comparator<Resource> byIri() {
    return Comparator.comparing(
        node -> node.isAnon() ? "\uffff" + node.getId().getLabelString() : node.getURI());
  }

  /**
   * Whether the model holds a {@code hydra:Collection}, which marks a rendered list page (ADR 0015,
   * decision 10: JSON-LD for lists uses the fixed Hydra context, not the tenant's description
   * context).
   */
  public static boolean isListPage(Model model) {
    return model.listStatements(null, RDF.type, model.createResource(NS + "Collection")).hasNext();
  }
}
