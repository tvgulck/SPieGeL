package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

/**
 * The adapter's own pointer-to-predicate mapping (ADR 0028, decision 4): the bootstrap maps the
 * YAML properties of a {@code json} data source to this type, so the adapter never depends on the
 * bootstrap's configuration records.
 *
 * @param pointer the JSONPointer to the value inside a record, e.g. {@code /name} or {@code
 *     /address/city}
 * @param predicate the predicate IRI of the triple
 * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
 *     language}
 * @param language the optional language tag of the literal; mutually exclusive with {@code
 *     datatype}; ignored when {@code iri} is {@code true}
 * @param iri when {@code true}, a non-blank value node becomes the IRI resource of the triple's
 *     object instead of a literal (feature 050, FR-DS-02, phase 2); {@code false} by default
 */
public record JsonPointerMapping(
    String pointer, String predicate, String datatype, String language, boolean iri) {}
