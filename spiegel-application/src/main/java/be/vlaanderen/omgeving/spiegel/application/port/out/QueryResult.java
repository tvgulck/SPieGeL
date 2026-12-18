package be.vlaanderen.omgeving.spiegel.application.port.out;

import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.RDFTerm;

/**
 * The result of a caller's SPARQL query (FR-SPARQL-02), in framework-free terms: the query form,
 * the ASK answer, the graph of a CONSTRUCT or DESCRIBE, or the rows of a SELECT with their variable
 * bindings as RDF terms.
 */
public record QueryResult(
    Form form, boolean askResult, Graph graph, List<Map<String, RDFTerm>> rows) {

  /** The SPARQL query forms the policy allows (ADR 0011, decision 1). */
  public enum Form {
    SELECT,
    ASK,
    CONSTRUCT,
    DESCRIBE
  }

  public static QueryResult ask(boolean result) {
    return new QueryResult(Form.ASK, result, null, List.of());
  }

  public static QueryResult graph(Form form, Graph graph) {
    return new QueryResult(form, false, graph, List.of());
  }

  public static QueryResult select(List<Map<String, RDFTerm>> rows) {
    return new QueryResult(Form.SELECT, false, null, rows);
  }
}
