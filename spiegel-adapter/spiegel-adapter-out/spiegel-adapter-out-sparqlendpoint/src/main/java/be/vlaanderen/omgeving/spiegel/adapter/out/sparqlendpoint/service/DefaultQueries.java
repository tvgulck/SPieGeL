package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import java.util.List;

/**
 * The default CONSTRUCT query templates of the profile {@code default} that SPieGeL ships (spec
 * 001, FR-2; ADR 0032, decision 5). Together they fetch the subject's own triples, blank nodes
 * nested to three levels, and the label and type of every IRI that is an object in the description,
 * including inside nested blank nodes. They fetch no incoming relations. Each query is a template
 * that binds the resource IRI as {@code ?resource}.
 */
public final class DefaultQueries {

  private DefaultQueries() {}

  /** The subject's own triples (AC-2.1). */
  private static final String OWN_TRIPLES =
      """
      PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
      PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
      PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
      PREFIX dct: <http://purl.org/dc/terms/>

      CONSTRUCT {
        ?resource ?p ?o .
      }
      WHERE {
        ?resource ?p ?o .
      }
      """;

  /**
   * Blank nodes nested to three levels (AC-2.2): level 1 is a blank node that is the object of a
   * property of the subject, and each level is the object of a property of the level before. The
   * triples whose subject is a level 1 to 3 blank node are included, so the triple from level 3 to
   * level 4 is kept as well; the triples whose subject is level 4 are not.
   */
  private static final String NESTED_BLANK_NODES =
      """
      PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
      PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
      PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
      PREFIX dct: <http://purl.org/dc/terms/>

      CONSTRUCT {
        ?b1 ?p ?o .
        ?b2 ?q ?o2 .
        ?b3 ?r ?o3 .
      }
      WHERE {
        ?resource ?p1 ?b1 .
        FILTER (isBlank(?b1))
        ?b1 ?p ?o .
        OPTIONAL {
          ?b1 ?p2 ?b2 .
          FILTER (isBlank(?b2))
          ?b2 ?q ?o2 .
          OPTIONAL {
            ?b2 ?p3 ?b3 .
            FILTER (isBlank(?b3))
            ?b3 ?r ?o3 .
          }
        }
      }
      """;

  /**
   * The label ({@code rdfs:label}, {@code skos:prefLabel}, {@code dct:title}) and the type ({@code
   * rdf:type}) of every IRI that is an object in the description, including an IRI that is the
   * object of a property of a nested blank node (AC-2.3). No incoming relations are fetched
   * (AC-2.4).
   */
  private static final String LABELS_AND_TYPES_OF_LINKED_IRIS =
      """
      PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
      PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
      PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
      PREFIX dct: <http://purl.org/dc/terms/>

      CONSTRUCT {
        ?iri rdfs:label ?label .
        ?iri skos:prefLabel ?prefLabel .
        ?iri dct:title ?title .
        ?iri rdf:type ?type .
      }
      WHERE {
        {
          ?resource ?p ?iri .
        } UNION {
          ?resource ?p1 ?b1 .
          FILTER (isBlank(?b1))
          ?b1 ?p ?iri .
        } UNION {
          ?resource ?p1 ?b1 .
          FILTER (isBlank(?b1))
          ?b1 ?p2 ?b2 .
          FILTER (isBlank(?b2))
          ?b2 ?p ?iri .
        } UNION {
          ?resource ?p1 ?b1 .
          FILTER (isBlank(?b1))
          ?b1 ?p2 ?b2 .
          FILTER (isBlank(?b2))
          ?b2 ?p3 ?b3 .
          FILTER (isBlank(?b3))
          ?b3 ?p ?iri .
        }
        FILTER (isIRI(?iri))
        OPTIONAL { ?iri rdfs:label ?label . }
        OPTIONAL { ?iri skos:prefLabel ?prefLabel . }
        OPTIONAL { ?iri dct:title ?title . }
        OPTIONAL { ?iri rdf:type ?type . }
      }
      """;

  /**
   * The triples of the document resource and of every resource whose URI is a fragment of it
   * (FR-URI-12, phase 2; open question 47, settled by ADR 0089: fragments are found by the start of
   * their URI — the document URI plus {@code #} — so no {@code rdfs:isDefinedBy} is required in the
   * data). A document that describes its hash URIs too, such as an `ns` page for a vocabulary,
   * holds the document's own triples and the terms' own triples as well. The document URI travels
   * as the variable {@code ?document} (next to {@code ?resource}, the resource of the endpoint's
   * URI template); the two coincide for an `ns` endpoint whose resource template is its own URL,
   * and differ when a vocabulary has a URI of its own (ADR 0031, decision 4).
   */
  private static final String FRAGMENT_TRIPLES =
      """
      CONSTRUCT {
        ?document ?dp ?do .
        ?fragment ?p ?o .
      }
      WHERE {
        { ?document ?dp ?do . }
        UNION
        { ?fragment ?p ?o . FILTER (STRSTARTS(STR(?fragment), CONCAT(STR(?document), "#"))) }
      }
      """;

  /** The shipped default queries, in the order in which they are run. */
  public static final List<String> DEFAULT_QUERIES =
      List.of(OWN_TRIPLES, NESTED_BLANK_NODES, LABELS_AND_TYPES_OF_LINKED_IRIS);

  /**
   * The default queries of a document that also describes its hash URIs (FR-URI-12, phase 2, ADR
   * 0089): the fragment query is added last, so the resource's own triples are kept first when the
   * description reaches its ceiling (NFR-OPS-09). It fetches the document resource's own triples
   * and every fragment's triples, matched on the document URI bound as {@code ?document}.
   */
  public static final List<String> DEFAULT_QUERIES_WITH_FRAGMENTS =
      List.of(OWN_TRIPLES, NESTED_BLANK_NODES, LABELS_AND_TYPES_OF_LINKED_IRIS, FRAGMENT_TRIPLES);
}
