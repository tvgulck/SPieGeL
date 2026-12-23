package be.vlaanderen.omgeving.spiegel.adapter.out.xml.repository;

/**
 * The adapter's own XPath-to-predicate mapping (ADR 0028, decision 4): the bootstrap maps the YAML
 * properties of an {@code xml} data source to this type, so the adapter never depends on the
 * bootstrap's configuration records.
 *
 * @param xpath the XPath to the value inside a record, evaluated relative to the record element,
 *     e.g. {@code name}, {@code capital/name} or {@code @code}
 * @param predicate the predicate IRI of the triple
 * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
 *     language}
 * @param language the optional language tag of the literal; mutually exclusive with {@code
 *     datatype}
 */
public record XmlXPathMapping(String xpath, String predicate, String datatype, String language) {}
