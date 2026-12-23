package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;

/**
 * The inverse-relations block of an HTML document page (FR-HTML-05, feature 023): for every
 * predicate the tenant declares inverse-able ({@code inverse-properties}), the bounded count of the
 * resources that refer to the described resource through it and the link to its paged list ({@code
 * ?_inverse=…}, ADR 0015, decision 3).
 *
 * <p>The counts are read from the raw overview graph of the bare {@code _inverse} list (ADR 0015,
 * decisions 3 and 8): a predicate with an exact count carries {@code hydra:totalItems}, a predicate
 * whose count ran into the ceiling carries the {@code spiegel:hasMore} marker instead, and a
 * predicate without incoming relations is absent from the overview and counts zero.
 */
public final class InverseRelations {

  /**
   * The ceiling above which a count is shown as "more than" (ADR 0015, decision 8); it mirrors the
   * count ceiling of the SPARQL-side overview query, which marks a count above it with {@code
   * spiegel:hasMore} instead of {@code hydra:totalItems}.
   */
  public static final int COUNT_CEILING = 1000;

  private InverseRelations() {}

  /**
   * The view entries of the block: one per declared inverse-able predicate, with its prefixed name
   * ({@code predicate}), the URI of its paged list ({@code url}) and its bounded count as display
   * text ({@code count}: the exact number, {@code "more than 1000"} above the ceiling, or {@code
   * "0"} when nothing refers through it).
   *
   * @param overview the raw overview graph of the bare {@code _inverse} list, or {@code null} when
   *     the resource has no incoming relations at all
   * @param documentUri the document URI, without query string
   * @param inverseProperties the tenant's inverse-able predicates as prefixed names
   * @param prefixes the tenant's prefix map (FR-SPARQL-03)
   */
  public static List<Map<String, Object>> of(
      Model overview,
      String documentUri,
      List<String> inverseProperties,
      Map<String, String> prefixes) {
    List<Map<String, Object>> relations = new ArrayList<>();
    for (String prefixedName : inverseProperties) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("predicate", prefixedName);
      entry.put(
          "url", new ListRequest(null, prefixedName, 1, null, null, Map.of()).uri(documentUri));
      entry.put("count", countOf(overview, expand(prefixes, prefixedName)));
      relations.add(entry);
    }
    return relations;
  }

  /**
   * The bounded count of the resources that refer through the predicate with the given IRI: its
   * exact {@code hydra:totalItems}, {@code "more than …"} when the overview marks the count as
   * above the ceiling, or {@code "0"} when the predicate is absent from the overview.
   */
  private static String countOf(Model overview, String predicateIri) {
    if (overview == null || predicateIri == null) {
      return "0";
    }
    Resource predicate = overview.createResource(predicateIri);
    Property totalItems = overview.createProperty(HydraListPage.NS, "totalItems");
    for (Statement statement :
        overview.listStatements(predicate, totalItems, (RDFNode) null).toList()) {
      if (statement.getObject().isLiteral()) {
        return statement.getObject().asLiteral().getLexicalForm();
      }
    }
    Property hasMore = overview.createProperty(HydraListPage.HAS_MORE);
    for (Statement statement :
        overview.listStatements(predicate, hasMore, (RDFNode) null).toList()) {
      if (statement.getObject().isLiteral()
          && "true".equals(statement.getObject().asLiteral().getString())) {
        return "more than " + COUNT_CEILING;
      }
    }
    return "0";
  }

  /**
   * Expands a prefixed name to a full IRI with the tenant's prefix map, or {@code null} when its
   * prefix is not configured — a misconfiguration the page must not fail on.
   */
  private static String expand(Map<String, String> prefixes, String prefixedName) {
    int colon = prefixedName.indexOf(':');
    String prefix = colon > 0 ? prefixedName.substring(0, colon) : null;
    String namespace = prefix != null && prefixes != null ? prefixes.get(prefix) : null;
    return namespace == null ? null : namespace + prefixedName.substring(colon + 1);
  }
}
