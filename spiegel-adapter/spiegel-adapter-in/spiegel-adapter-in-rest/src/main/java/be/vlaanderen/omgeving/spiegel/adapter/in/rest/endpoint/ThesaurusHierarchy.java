package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;

/**
 * The thesaurus hierarchy of a concept scheme page (FR-HTML-05, feature 030, ADR 0057): the top
 * concepts of a {@code skos:ConceptScheme} ({@code skos:topConceptOf}, or narrower roots — a
 * concept of the scheme with narrower children but no {@code skos:broader} parent) and their
 * narrower descendants up to the tenant's {@code max-depth}, bounded by {@code max-nodes}, each
 * entry a link labelled by its label.
 *
 * <p>The hierarchy is fetched with ONE bounded SPARQL query on the tenant's default data source at
 * the public access level, policy-checked like any query (ADR 0011) — the same pattern as the
 * front-page blocks of {@link PageEndpointHandler} — and cached per boot per resource (NFR-OPS-03).
 * Without a data source, when the tenant disables the hierarchy, or when the query fails, the
 * outcome is an empty tree and the page is unchanged; a failed query is cached like any other
 * outcome, so a broken store is not hammered on every request. RDF answers never carry the
 * hierarchy: this class only feeds the HTML view.
 *
 * <p>The labels of the entries are resolved with the label resolution of {@link HtmlView}: the
 * labels the query returns, then the tenant's vocabulary extracts, then a prefixed name, else the
 * full IRI. A concept with several {@code skos:broader} parents is attached to the first parent
 * that is part of the result set, so the section is a tree, not a graph; cycles are broken.
 */
public class ThesaurusHierarchy {

  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";
  private static final String RDFS = "http://www.w3.org/2000/01/rdf-schema#";
  private static final String DCT = "http://purl.org/dc/terms/";

  private final TenantConfiguration tenant;
  private final DataSourceBinding binding;
  private final VocabularyLabels vocabularyLabels;

  /** The hierarchy trees of this boot, keyed by concept scheme URI (NFR-OPS-03). */
  private final Map<String, List<Map<String, Object>>> cache = new ConcurrentHashMap<>();

  public ThesaurusHierarchy(
      TenantConfiguration tenant, DataSourceBinding binding, VocabularyLabels vocabularyLabels) {
    this.tenant = tenant;
    this.binding = binding;
    this.vocabularyLabels = vocabularyLabels;
  }

  /**
   * The hierarchy tree of the concept scheme {@code schemeUri}: a list of root nodes, each a map
   * with {@code uri}, {@code label} and {@code children} (a list of the same shape). Empty when the
   * hierarchy is disabled, the tenant has no data source, or the query fails. Cached per boot per
   * resource.
   */
  public List<Map<String, Object>> treeOf(String schemeUri) {
    return cache.computeIfAbsent(schemeUri, this::computeTree);
  }

  /** Runs the one bounded hierarchy query and builds the tree; empty on any failure. */
  private List<Map<String, Object>> computeTree(String schemeUri) {
    TenantConfiguration.Hierarchy hierarchy = tenant.hierarchy();
    if (binding == null || !hierarchy.enabled()) {
      return List.of();
    }
    try {
      String query = query(schemeUri, hierarchy.maxDepth(), hierarchy.maxNodes());
      QueryPolicy.check(tenant, query);
      QueryResult result =
          binding
              .queryPort()
              .execute(
                  UserContext.of("anonymous", Set.of()),
                  query,
                  binding.timeout(),
                  Math.min(hierarchy.maxNodes(), binding.maxResults()));
      if (result.form() != QueryResult.Form.SELECT) {
        return List.of();
      }
      return buildTree(result.rows(), hierarchy.maxDepth(), hierarchy.maxNodes());
    } catch (RuntimeException failed) {
      // A failed hierarchy must never break the page: the section is left out, like a failed
      // front-page block, and the empty outcome is cached for the boot like any other.
      return List.of();
    }
  }

  /**
   * The one bounded query of the hierarchy (feature 030): the top concepts of the scheme at depth 0
   * — {@code skos:topConceptOf} the scheme, or narrower roots (a concept {@code skos:inScheme} the
   * scheme with {@code skos:narrower} children but no {@code skos:broader} parent) — and their
   * narrower descendants up to {@code maxDepth} below the roots, each with its labels ({@code
   * skos:prefLabel}, {@code rdfs:label}, {@code dct:title}) and its {@code skos:broader} parent, at
   * most {@code maxNodes} rows. Full IRIs are used throughout, so the query parses whatever
   * prefixes the tenant configures. The strict SPARQL 1.1 syntax of the query policy (ADR 0011) has
   * no {@code {n,m}} path modifier, so every depth gets its own {@code UNION} branch with a
   * sequence path of that exact length.
   */
  private static String query(String schemeUri, int maxDepth, int maxNodes) {
    String scheme = iriRef(schemeUri);
    String narrower = "<" + SKOS + "narrower>";
    // The roots pattern of the descendant branches: top concepts of the scheme, or narrower roots.
    String roots =
        "{ ?root <"
            + SKOS
            + "topConceptOf> "
            + scheme
            + " } UNION { ?root <"
            + SKOS
            + "inScheme> "
            + scheme
            + " ; "
            + narrower
            + " ?child . FILTER NOT EXISTS { ?root <"
            + SKOS
            + "broader> ?broader } }";
    StringBuilder query =
        new StringBuilder("SELECT ?concept ?labelProperty ?label ?parent WHERE {\n");
    // Depth 0: the roots themselves.
    query
        .append("  { ?concept <")
        .append(SKOS)
        .append("topConceptOf> ")
        .append(scheme)
        .append(" }\n")
        .append("  UNION { ?concept <")
        .append(SKOS)
        .append("inScheme> ")
        .append(scheme)
        .append(" ; ")
        .append(narrower)
        .append(" ?child . FILTER NOT EXISTS { ?concept <")
        .append(SKOS)
        .append("broader> ?broader } }\n");
    // Depth 1..maxDepth: the narrower descendants of the roots, one branch per depth.
    for (int depth = 1; depth <= maxDepth; depth++) {
      query
          .append("  UNION {\n    ")
          .append(roots)
          .append("\n    ?root ")
          .append(String.join("/", java.util.Collections.nCopies(depth, narrower)))
          .append(" ?concept .\n  }\n");
    }
    query
        .append("  OPTIONAL {\n")
        .append("    VALUES ?labelProperty { <")
        .append(SKOS)
        .append("prefLabel> <")
        .append(RDFS)
        .append("label> <")
        .append(DCT)
        .append("title> }\n")
        .append("    ?concept ?labelProperty ?label .\n")
        .append("  }\n")
        .append("  OPTIONAL { ?concept <")
        .append(SKOS)
        .append("broader> ?parent }\n")
        .append("}\nORDER BY ?concept\nLIMIT ")
        .append(maxNodes);
    return query.toString();
  }

  /**
   * The IRI reference of a URI embedded in the query; throws when the URI holds a character that is
   * illegal in a SPARQL IRI reference, in which case the hierarchy is left out rather than risking
   * a broken query.
   */
  private static String iriRef(String uri) {
    for (int i = 0; i < uri.length(); i++) {
      char c = uri.charAt(i);
      if (c <= 0x20 || "<>\"{}|^`\\".indexOf(c) >= 0) {
        throw new IllegalArgumentException("IRI cannot be embedded in a query: " + uri);
      }
    }
    return "<" + uri + ">";
  }

  /**
   * Builds the tree from the query rows: the labels go into a small model so that {@link
   * HtmlView#labelOf} resolves them like any other label on the page; each concept is attached to
   * the first of its {@code skos:broader} parents that is part of the result set, and concepts
   * without such a parent are the roots. The depth is capped at {@code maxDepth} and the node count
   * at {@code maxNodes} defensively, on top of the query's own bounds.
   */
  private List<Map<String, Object>> buildTree(
      List<Map<String, RDFTerm>> rows, int maxDepth, int maxNodes) {
    Model labels = ModelFactory.createDefaultModel();
    Map<String, Set<String>> parentsByConcept = new LinkedHashMap<>();
    for (Map<String, RDFTerm> row : rows) {
      if (!(row.get("concept") instanceof IRI concept)) {
        continue;
      }
      String uri = concept.getIRIString();
      parentsByConcept.computeIfAbsent(uri, key -> new LinkedHashSet<>());
      if (row.get("parent") instanceof IRI parent) {
        parentsByConcept.get(uri).add(parent.getIRIString());
      }
      if (row.get("labelProperty") instanceof IRI labelProperty
          && row.get("label") instanceof Literal label) {
        Resource subject = labels.createResource(uri);
        Property predicate = labels.createProperty(labelProperty.getIRIString());
        if (label.getLanguageTag().isPresent()) {
          labels.add(
              subject,
              predicate,
              labels.createLiteral(label.getLexicalForm(), label.getLanguageTag().get()));
        } else {
          labels.add(subject, predicate, labels.createLiteral(label.getLexicalForm()));
        }
      }
    }
    Set<String> uris = parentsByConcept.keySet();
    Map<String, List<String>> childrenOf = new LinkedHashMap<>();
    List<String> roots = new ArrayList<>();
    for (String uri : uris) {
      String parent =
          parentsByConcept.get(uri).stream().filter(uris::contains).findFirst().orElse(null);
      if (parent == null) {
        roots.add(uri);
      } else {
        // A concept with several broader parents is attached to the first one in the result set:
        // the section is a tree, not a graph.
        childrenOf.computeIfAbsent(parent, key -> new ArrayList<>()).add(uri);
      }
    }
    int[] budget = {maxNodes};
    List<Map<String, Object>> tree = new ArrayList<>();
    for (String root : roots) {
      Map<String, Object> node = nodeView(root, 0, labels, childrenOf, budget, maxDepth, Set.of());
      if (node != null) {
        tree.add(node);
      }
    }
    return tree;
  }

  /** One node of the tree: its link, its label and its children; {@code null} when over a bound. */
  private Map<String, Object> nodeView(
      String uri,
      int depth,
      Model labels,
      Map<String, List<String>> childrenOf,
      int[] budget,
      int maxDepth,
      Set<String> ancestors) {
    if (depth > maxDepth || budget[0] <= 0 || ancestors.contains(uri)) {
      return null;
    }
    budget[0]--;
    Set<String> path = new LinkedHashSet<>(ancestors);
    path.add(uri);
    List<Object> children = new ArrayList<>();
    for (String child : childrenOf.getOrDefault(uri, List.of())) {
      Map<String, Object> childView =
          nodeView(child, depth + 1, labels, childrenOf, budget, maxDepth, path);
      if (childView != null) {
        children.add(childView);
      }
    }
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("uri", uri);
    view.put(
        "label",
        HtmlView.labelOf(
            labels,
            labels.createResource(uri),
            tenant.languages(),
            vocabularyLabels,
            tenant.prefixes()));
    view.put("children", children);
    return view;
  }
}
