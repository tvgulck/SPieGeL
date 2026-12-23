package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

/**
 * The adapter's own column-to-predicate mapping (ADR 0028, decision 4): the bootstrap maps the YAML
 * properties of a {@code postgresql} data source to this type, so the adapter never depends on the
 * bootstrap's configuration records.
 *
 * @param column the name of the table column
 * @param predicate the predicate IRI of the triple
 * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
 *     language}
 * @param language the optional language tag of the literal; mutually exclusive with {@code
 *     datatype}; ignored when {@code iri} is {@code true}
 * @param iri when {@code true}, a non-blank column value becomes the IRI resource of the triple's
 *     object instead of a literal (feature 050, FR-DS-02, phase 2); {@code false} by default
 */
public record PostgresqlColumnMapping(
    String column, String predicate, String datatype, String language, boolean iri) {}
