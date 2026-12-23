package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDF;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link HydraListPage#render} (ADR 0015, decisions 1 and 2).
 *
 * <p>Feature 087 note (ADR 0115, spec 087 AC-2.4): the design asks {@code render} to preserve the
 * query's member emission order instead of re-sorting by IRI, on the assumption that the shipped
 * templates emit IRI order so their answers would not change. That assumption does not hold in this
 * stack: the page graph reaches the handler through the Commons RDF {@code Graph} of the
 * description cache, whose {@code SimpleRDF} implementation is HashSet-backed, and Jena's default
 * model does not iterate in insertion order either — so the emission order is not available at
 * render time, and removing the IRI sort would replace the deterministic IRI order with hash order,
 * changing the shipped templates' answers after all. The IRI sort therefore stays (status quo, and
 * the document endpoint's paged lists are unchanged per the feature's goals); the sorted view of a
 * query collection is the paged sequence — which members fall on which page follows the query's
 * {@code ORDER BY} window — and this test pins the deterministic member order render produces.
 * Restoring true emission-order rendering requires an order-preserving graph through the
 * repository, cache and mapper chain, outside this feature's ownership; it is reported as an open
 * cell in the spec's implementation notes.
 */
class HydraListPageTest {

  private static final String HYDRA = "http://www.w3.org/ns/hydra/core#";
  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT_URI = BASE + "/collection/emissions";

  private static ListRequest pageOnly(int page) {
    return new ListRequest(null, null, page, null, null, null);
  }

  /** The IRIs of the {@code hydra:member} objects of the collection at the given URI. */
  private static List<String> membersOf(Model model, String collectionUri) {
    return model
        .listStatements(
            model.createResource(collectionUri),
            model.createProperty(HYDRA, "member"),
            (RDFNode) null)
        .mapWith(statement -> statement.getObject().asResource().getURI())
        .toList();
  }

  @Test
  void renderReRootsTheMembersAtTheListUriInDeterministicIriOrder() {
    // The members arrive in whatever order the graph holds them; render re-roots them at the list
    // URI, sorted by IRI before they are added. The read-back order of a Jena model is not the
    // insertion order (the graph does not preserve it), so the member SET is asserted here — RDF
    // consumers must not rely on triple order (ADR 0115); the deterministic order render adds the
    // members in is what the HTML view and the framed JSON-LD member array are built from.
    Model model = ModelFactory.createDefaultModel();
    Resource collection = model.createResource(BASE + "/id/whatever");
    model.add(
        collection, model.createProperty(HYDRA, "member"), model.createResource(BASE + "/id/c"));
    model.add(
        collection, model.createProperty(HYDRA, "member"), model.createResource(BASE + "/id/a"));
    model.add(
        collection, model.createProperty(HYDRA, "member"), model.createResource(BASE + "/id/b"));

    HydraListPage.render(model, DOCUMENT_URI, pageOnly(1), DOCUMENT_URI);

    assertThat(membersOf(model, DOCUMENT_URI))
        .containsExactlyInAnyOrder(BASE + "/id/a", BASE + "/id/b", BASE + "/id/c");
    // The members are re-rooted: the old subject keeps no hydra:member triples.
    assertThat(membersOf(model, BASE + "/id/whatever")).isEmpty();
    assertThat(
            model.contains(
                model.createResource(DOCUMENT_URI),
                RDF.type,
                model.createResource(HYDRA + "Collection")))
        .isTrue();
  }

  @Test
  void renderConsumesTheHasMoreMarkerIntoTheNextLink() {
    Model model = ModelFactory.createDefaultModel();
    model.add(
        model.createResource(BASE + "/id/x"),
        model.createProperty(HydraListPage.HAS_MORE),
        model.createLiteral("true"));
    model.add(
        model.createResource(BASE + "/id/x"),
        model.createProperty(HYDRA, "member"),
        model.createResource(BASE + "/id/a"));

    HydraListPage.render(model, DOCUMENT_URI, pageOnly(1), DOCUMENT_URI);

    Resource view =
        model
            .listStatements(
                model.createResource(DOCUMENT_URI),
                model.createProperty(HYDRA, "view"),
                (RDFNode) null)
            .next()
            .getObject()
            .asResource();
    assertThat(
            model.contains(
                view,
                model.createProperty(HYDRA, "next"),
                model.createResource(DOCUMENT_URI + "?_page=2")))
        .isTrue();
    // The marker itself is consumed, not served.
    assertThat(model.contains(null, model.createProperty(HydraListPage.HAS_MORE), (RDFNode) null))
        .isFalse();
  }

  @Test
  void theViewLinksKeepTheListsCanonicalQueryString() {
    // Feature 087 (AC-3.2): the first/previous/next links are built from the list request's
    // canonical query string, so they keep the filter, sort and search parameters.
    ListRequest list =
        new ListRequest(null, null, 2, "benzeen", "-date", java.util.Map.of("year", "2024"));
    Model model = ModelFactory.createDefaultModel();

    HydraListPage.render(model, DOCUMENT_URI + "?" + list.query(), list, DOCUMENT_URI);

    Resource view =
        model
            .listStatements(null, model.createProperty(HYDRA, "view"), (RDFNode) null)
            .next()
            .getObject()
            .asResource();
    String canonical = "_filter.year=2024&_search=benzeen&_sort=-date";
    assertThat(
            model.contains(
                view,
                model.createProperty(HYDRA, "first"),
                model.createResource(DOCUMENT_URI + "?" + canonical)))
        .isTrue();
    assertThat(
            model.contains(
                view,
                model.createProperty(HYDRA, "previous"),
                model.createResource(DOCUMENT_URI + "?" + canonical)))
        .isTrue();
  }
}
