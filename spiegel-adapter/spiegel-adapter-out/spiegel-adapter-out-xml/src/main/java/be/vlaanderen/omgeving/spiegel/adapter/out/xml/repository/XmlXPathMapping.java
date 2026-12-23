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
 *     language}; ignored when {@code iri} is {@code true}
 * @param language the optional language tag of the literal; mutually exclusive with {@code
 *     datatype}; ignored when {@code iri} is {@code true}; when absent, the document's own {@code
 *     xml:lang} applies (feature 080)
 * @param iri when {@code true}, a non-blank value becomes the IRI resource of the triple's object
 *     instead of a literal (feature 080, FR-DS-02, phase 2, mirroring feature 050); {@code false}
 *     by default. Appended at the END of the record, per the insertion-position rule
 */
public record XmlXPathMapping(
    String xpath, String predicate, String datatype, String language, boolean iri) {

  /** Kept so existing callers compile unchanged: a literal-only mapping (phase 1 behaviour). */
  public XmlXPathMapping(String xpath, String predicate, String datatype, String language) {
    this(xpath, predicate, datatype, language, false);
  }
}
