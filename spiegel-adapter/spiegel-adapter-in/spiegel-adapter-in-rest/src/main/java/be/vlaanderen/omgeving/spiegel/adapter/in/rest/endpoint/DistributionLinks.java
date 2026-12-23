package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.vocabulary.RDF;

/**
 * Matches the tenant's distribution rules against the described resource (FR-HTML-13, feature 036,
 * ADR 0019): a domain can link the thing to its other distributions — its feature in an OGC API
 * Features collection or WFS layer, a map viewer centred on it — per kind of resource or URI
 * pattern. The rules are evaluated in configuration order against the description graph — a rule
 * with a {@code type} matches when that type (a full IRI, or a prefixed name expanded with the
 * tenant's prefix map) is an {@code rdf:type} of the root resource; a rule with a {@code pattern}
 * matches when the Java regex matches the entire resource URI. Unlike the layout rules of feature
 * 028, the first match does not win alone: every matching rule applies, in configuration order.
 *
 * <p>Each match carries the rule's {@code label} and its URL — the {@code urlTemplate} with the
 * {@code {uri}} placeholder replaced by the resource URI as-is, so the template may use it in a
 * path as well as in a query parameter — and its {@code mediaType} ({@code null} when the rule
 * configures none). A match with a media type also feeds the {@code <link rel="alternate">} of the
 * page's head and the {@code Link} header of the HTML response, so machines find the distribution
 * too (ADR 0019).
 *
 * <p>A rule whose type's prefix is not configured matches nothing — a misconfiguration the page
 * must not fail on, as with the layout rules of FR-HTML-03. List pages (ADR 0015) carry no
 * distribution links; the handler only asks this matcher for a plain document page.
 */
public final class DistributionLinks {

  private DistributionLinks() {}

  /**
   * The distributions of {@code rootUri}: one entry per matching rule of {@code distributions}, in
   * configuration order, each a map with the keys {@code label}, {@code url} and {@code mediaType}
   * (always present, {@code null} when the rule configures no media type — SpEL map access fails on
   * absent keys); empty when no rule matches.
   */
  public static List<Map<String, Object>> matching(
      TenantConfiguration.Distributions distributions,
      Model model,
      String rootUri,
      Map<String, String> prefixes) {
    List<Map<String, Object>> matches = new ArrayList<>();
    if (distributions == null || distributions.rules().isEmpty()) {
      return matches;
    }
    Set<String> types = typesOf(model, rootUri);
    for (TenantConfiguration.DistributionRule rule : distributions.rules()) {
      if (rule == null) {
        continue;
      }
      boolean matchesRule;
      if (rule.pattern() != null) {
        // The regex is validated when the rule is constructed; it must match the entire URI.
        matchesRule = Pattern.compile(rule.pattern()).matcher(rootUri).matches();
      } else {
        String expanded = expandType(prefixes, rule.type());
        matchesRule = expanded != null && types.contains(expanded);
      }
      if (matchesRule) {
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("label", rule.label());
        link.put("url", rule.urlTemplate().replace("{uri}", rootUri));
        link.put("mediaType", rule.mediaType());
        matches.add(link);
      }
    }
    return matches;
  }

  /** The IRIs of the {@code rdf:type}s of the root resource in the description graph. */
  private static Set<String> typesOf(Model model, String rootUri) {
    Set<String> types = new HashSet<>();
    Resource root = model.createResource(rootUri);
    for (Statement statement : model.listStatements(root, RDF.type, (RDFNode) null).toList()) {
      if (statement.getObject().isURIResource()) {
        types.add(statement.getObject().asResource().getURI());
      }
    }
    return types;
  }

  /**
   * Expands a rule's type to a full IRI: a prefixed name with the tenant's prefix map, a full IRI
   * (it contains {@code ://}) as it is; {@code null} when the prefix is not configured, so the rule
   * matches nothing.
   */
  private static String expandType(Map<String, String> prefixes, String type) {
    int colon = type.indexOf(':');
    if (colon < 0) {
      return type;
    }
    String namespace = prefixes == null ? null : prefixes.get(type.substring(0, colon));
    if (namespace != null) {
      return namespace + type.substring(colon + 1);
    }
    return type.contains("://") ? type : null;
  }
}
