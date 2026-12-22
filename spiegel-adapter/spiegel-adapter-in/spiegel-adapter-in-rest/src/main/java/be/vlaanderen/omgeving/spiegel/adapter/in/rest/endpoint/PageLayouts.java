package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.vocabulary.RDF;

/**
 * Selects the Thymeleaf template of an HTML document page from the tenant's layout rules
 * (FR-HTML-03, feature 028): a domain can give a kind of resource, or a URI pattern, its own page
 * layout. The rules are evaluated in order against the description graph — a rule with a {@code
 * type} matches when that type (a full IRI, or a prefixed name expanded with the tenant's prefix
 * map) is an {@code rdf:type} of the root resource; a rule with a {@code pattern} matches when the
 * Java regex matches the entire resource URI. The first matching rule wins; when no rule matches,
 * the default {@code description} template renders the page.
 *
 * <p>A rule whose type's prefix is not configured matches nothing — a misconfiguration the page
 * must not fail on, as with the image properties of FR-HTML-14. List pages (ADR 0015) keep the
 * default template; the handler only asks this selector for a plain document page.
 */
public final class PageLayouts {

  /** The template of a page no layout rule selects (feature 005, ADR 0027). */
  public static final String DEFAULT_TEMPLATE = "description";

  private PageLayouts() {}

  /**
   * The template of the document page of {@code rootUri}: the {@code template} of the first rule of
   * {@code layouts} that matches the graph or the URI, or {@link #DEFAULT_TEMPLATE}.
   */
  public static String selectTemplate(
      TenantConfiguration.Layouts layouts,
      Model model,
      String rootUri,
      Map<String, String> prefixes) {
    if (layouts == null || layouts.rules().isEmpty()) {
      return DEFAULT_TEMPLATE;
    }
    Set<String> types = typesOf(model, rootUri);
    for (TenantConfiguration.LayoutRule rule : layouts.rules()) {
      if (rule == null) {
        continue;
      }
      if (rule.pattern() != null) {
        // The regex is validated when the rule is constructed; it must match the entire URI.
        if (Pattern.compile(rule.pattern()).matcher(rootUri).matches()) {
          return rule.template();
        }
      } else if (rule.type() != null) {
        String expanded = expandType(prefixes, rule.type());
        if (expanded != null && types.contains(expanded)) {
          return rule.template();
        }
      }
    }
    return DEFAULT_TEMPLATE;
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
