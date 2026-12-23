package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Literal;

/**
 * Renders a literal value on the HTML pages according to the tenant's data-dependent rendering
 * rules (FR-HTML-06, feature 031): what a page shows adapts to the data. The tenant's rules are
 * evaluated first, in order; then the shipped defaults — a {@code date} rule for {@code xsd:date}
 * and {@code xsd:dateTime} (rendered as an ISO date only, {@code yyyy-MM-dd}) and a {@code boolean}
 * rule for {@code xsd:boolean} (rendered as {@code yes}/{@code no} instead of {@code true}/{@code
 * false}). The first matching rule wins; when no rule matches, the literal's lexical form is shown,
 * exactly as before feature 031.
 *
 * <p>A tenant disables a shipped default by redeclaring the same selector with renderer {@code
 * default}: the tenant's rules are evaluated before the shipped defaults, so the redeclared rule
 * matches first and the lexical form is shown. A tenant can likewise override a default with
 * another renderer, or add rules of its own, matched on a datatype or on a predicate.
 *
 * <p>A rule whose selector is a prefixed name is expanded with the tenant's prefix map; a rule
 * whose prefix is not configured matches nothing — a misconfiguration the page must not fail on, as
 * with the image properties of FR-HTML-14 and the layout rules of FR-HTML-03.
 *
 * <p>Feature 072 (FR-HTML-12, phase 2, ADR 0100): the fixed words of the {@code boolean} renderer
 * are no longer hardcoded — they are the interface texts {@link InterfaceTexts#BOOLEAN_YES} and
 * {@link InterfaceTexts#BOOLEAN_NO}, resolved from the negotiated page language. The overload
 * without texts keeps the base-bundle words ({@code yes}/{@code no}), so every existing call site
 * renders exactly as before.
 */
public final class DataDrivenRendering {

  /** The XML Schema namespace, of the datatypes the shipped defaults match. */
  private static final String XSD = "http://www.w3.org/2001/XMLSchema#";

  /**
   * The shipped default rules (FR-HTML-06, feature 031): {@code xsd:date} and {@code xsd:dateTime}
   * literals as an ISO date only, {@code xsd:boolean} literals as {@code yes}/{@code no}. They
   * apply to every tenant that has not redeclared the same selector.
   */
  private static final List<TenantConfiguration.RenderRule> SHIPPED_DEFAULTS =
      List.of(
          new TenantConfiguration.RenderRule(
              XSD + "date", null, TenantConfiguration.RenderRule.RENDERER_DATE),
          new TenantConfiguration.RenderRule(
              XSD + "dateTime", null, TenantConfiguration.RenderRule.RENDERER_DATE),
          new TenantConfiguration.RenderRule(
              XSD + "boolean", null, TenantConfiguration.RenderRule.RENDERER_BOOLEAN));

  private DataDrivenRendering() {}

  /**
   * The text of a literal value on the HTML page: the renderer of the first matching rule — the
   * tenant's rules first, then the shipped defaults — or the literal's lexical form when no rule
   * matches.
   *
   * @param literal the literal value being rendered
   * @param predicateIri the full IRI of the statement's predicate (for {@code predicate} rules)
   * @param rules the tenant's rendering rules; {@code null} when none are configured
   * @param prefixes the tenant's prefix map, expanding prefixed-name selectors
   */
  public static String render(
      Literal literal,
      String predicateIri,
      TenantConfiguration.RenderRules rules,
      Map<String, String> prefixes) {
    return render(literal, predicateIri, rules, prefixes, InterfaceTexts.defaults());
  }

  /**
   * The text of a literal value on the HTML page, with the interface texts of the negotiated page
   * language (FR-HTML-12, phase 2, feature 072, ADR 0100): as {@link #render(Literal, String,
   * TenantConfiguration.RenderRules, Map)} but the {@code boolean} renderer's words come from
   * {@code texts} instead of the base bundle. A {@code null} {@code texts} keeps the base-bundle
   * words, so existing call sites render exactly as before.
   *
   * @param literal the literal value being rendered
   * @param predicateIri the full IRI of the statement's predicate (for {@code predicate} rules)
   * @param rules the tenant's rendering rules; {@code null} when none are configured
   * @param prefixes the tenant's prefix map, expanding prefixed-name selectors
   * @param texts the interface texts of the page language; {@code null} keeps the current words
   */
  public static String render(
      Literal literal,
      String predicateIri,
      TenantConfiguration.RenderRules rules,
      Map<String, String> prefixes,
      InterfaceTexts texts) {
    InterfaceTexts effectiveTexts = texts != null ? texts : InterfaceTexts.defaults();
    String lexical = literal.getLexicalForm();
    if (rules != null) {
      for (TenantConfiguration.RenderRule rule : rules.rules()) {
        if (rule != null && matches(rule, literal, predicateIri, prefixes)) {
          return apply(rule.renderer(), lexical, effectiveTexts);
        }
      }
    }
    for (TenantConfiguration.RenderRule rule : SHIPPED_DEFAULTS) {
      if (matches(rule, literal, predicateIri, prefixes)) {
        return apply(rule.renderer(), lexical, effectiveTexts);
      }
    }
    return lexical;
  }

  /**
   * Whether a rule selects this value: its {@code datatype} (expanded with the tenant's prefix map)
   * equals the literal's datatype, or its {@code predicate} equals the statement's predicate.
   */
  private static boolean matches(
      TenantConfiguration.RenderRule rule,
      Literal literal,
      String predicateIri,
      Map<String, String> prefixes) {
    if (rule.datatype() != null) {
      String expanded = expand(prefixes, rule.datatype());
      return expanded != null && expanded.equals(literal.getDatatypeURI());
    }
    String expanded = expand(prefixes, rule.predicate());
    return expanded != null && expanded.equals(predicateIri);
  }

  /**
   * Applies a renderer kind to the lexical form; {@code default} keeps the lexical form. The {@code
   * boolean} renderer's words are the interface texts of the page language (feature 072).
   */
  private static String apply(String renderer, String lexical, InterfaceTexts texts) {
    if (TenantConfiguration.RenderRule.RENDERER_DATE.equals(renderer)) {
      return dateOnly(lexical);
    }
    if (TenantConfiguration.RenderRule.RENDERER_BOOLEAN.equals(renderer)) {
      return yesNo(lexical, texts);
    }
    return lexical;
  }

  /**
   * The {@code date} renderer (FR-HTML-06): an {@code xsd:date} or {@code xsd:dateTime} literal as
   * an ISO date only, {@code yyyy-MM-dd} — the part of the lexical form before the {@code T} of the
   * time, so a time and a time zone offset are dropped; an {@code xsd:date} lexical form has no
   * {@code T} and is already date-only.
   */
  private static String dateOnly(String lexical) {
    int time = lexical.indexOf('T');
    return time > 0 ? lexical.substring(0, time) : lexical;
  }

  /**
   * The {@code boolean} renderer (FR-HTML-06): an {@code xsd:boolean} literal as the page
   * language's words for yes and no instead of {@code true} or {@code false} — before feature 072
   * the fixed words {@code yes}/{@code no}, since feature 072 the interface texts {@link
   * InterfaceTexts#BOOLEAN_YES} and {@link InterfaceTexts#BOOLEAN_NO} of the negotiated page
   * language (FR-HTML-12, phase 2, ADR 0100), which are still {@code yes}/{@code no} in the base
   * bundle. Both lexical forms of the datatype ({@code true}/{@code false} and {@code 1}/{@code 0})
   * are recognised, any other lexical form is shown as it is.
   */
  private static String yesNo(String lexical, InterfaceTexts texts) {
    if (lexical.equals("true") || lexical.equals("1")) {
      return texts.text(InterfaceTexts.BOOLEAN_YES);
    }
    if (lexical.equals("false") || lexical.equals("0")) {
      return texts.text(InterfaceTexts.BOOLEAN_NO);
    }
    return lexical;
  }

  /**
   * Expands a rule's selector to a full IRI: a prefixed name with the tenant's prefix map, a full
   * IRI (it contains {@code ://}) as it is; {@code null} when the prefix is not configured, so the
   * rule matches nothing.
   */
  private static String expand(Map<String, String> prefixes, String selector) {
    int colon = selector.indexOf(':');
    if (colon < 0) {
      return selector;
    }
    String namespace = prefixes == null ? null : prefixes.get(selector.substring(0, colon));
    if (namespace != null) {
      return namespace + selector.substring(colon + 1);
    }
    return selector.contains("://") ? selector : null;
  }
}
