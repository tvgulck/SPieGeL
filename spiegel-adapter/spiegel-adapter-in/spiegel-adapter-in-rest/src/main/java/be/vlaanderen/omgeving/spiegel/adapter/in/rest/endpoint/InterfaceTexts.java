package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import java.util.Locale;
import java.util.ResourceBundle;

/**
 * The interface texts of the HTML pages (FR-HTML-12, feature 072, ADR 0100; feature 074, ADR 0102):
 * the fixed words a page shows around the data — the {@code boolean} renderer's {@code yes}/{@code
 * no}, the status and successor labels of the status banner (feature 072), and the remaining fixed
 * labels of the description templates — {@code Type:}, {@code View on map}, {@code Collection},
 * {@code Search this list:}, {@code Search}, {@code Lists}, {@code Incoming relations}, {@code
 * Hierarchy}, {@code Also available as}, {@code Fragments} and {@code Licence:} (feature 074) —
 * resolved per request from the negotiated page language instead of being fixed in the code and the
 * templates.
 *
 * <p>The texts live in module-local resource bundles on this module's classpath, {@code
 * interface-texts.properties} (the base bundle) and {@code interface-texts_<lang>.properties} per
 * translated language; they are not tenant configuration, so the shared configuration records are
 * untouched. The base bundle holds the words the pages showed before these features, so a page
 * whose negotiated language has no bundle renders byte-identical to before.
 *
 * <p>Feature 078 (FR-HTML-12, ADR 0106): a bundle for the default language ships — {@code
 * interface-texts_nl.properties} — because the product owner decided that Dutch pages render Dutch
 * instead of the base bundle's English words on purpose. The default language therefore no longer
 * resolves to the base bundle; every other language without its own bundle still does, and every
 * fallback rule below is unchanged.
 *
 * <p>Fallback, documented in ADR 0100: a language without its own bundle falls back to the base
 * bundle as a whole, and a key missing from a language bundle falls back to the base bundle's value
 * for that key (the {@link ResourceBundle} parent chain). The fallback never runs through the JVM's
 * default locale ({@link ResourceBundle.Control#getNoFallbackControl}), so the resolved texts
 * depend only on the negotiated page language and the shipped bundles, never on the machine the JVM
 * runs on. A key missing from the base bundle too is a packaging error and fails fast with {@link
 * java.util.MissingResourceException}.
 *
 * <p>The bundles are read with the JDK's {@link ResourceBundle} caching; the files are UTF-8 (Java
 * 9+ reads property resource bundles as UTF-8).
 */
public final class InterfaceTexts {

  /** The base name of the module-local resource bundles of the interface texts. */
  private static final String BUNDLE_BASE_NAME = "interface-texts";

  /** The key of the word the {@code boolean} renderer shows for a true value. */
  public static final String BOOLEAN_YES = "boolean.yes";

  /** The key of the word the {@code boolean} renderer shows for a false value. */
  public static final String BOOLEAN_NO = "boolean.no";

  /** The key of the status label of the status banner ("Status:" before feature 072). */
  public static final String STATUS_LABEL = "status.label";

  /** The key of the successor label of the status banner ("Successor:" before feature 072). */
  public static final String SUCCESSOR_LABEL = "successor.label";

  /** The key of the label above the resource's types ("Type:"). */
  public static final String TYPE_LABEL = "type.label";

  /** The key of the map viewer link of a geometry value ("View on map"). */
  public static final String VIEW_ON_MAP_LABEL = "viewOnMap.label";

  /** The key of the heading above the members of a list page ("Collection"). */
  public static final String COLLECTION_LABEL = "collection.label";

  /** The key of the label of the list search form's input ("Search this list:"). */
  public static final String LIST_SEARCH_LABEL = "listSearch.label";

  /** The key of the list search form's submit button ("Search"). */
  public static final String SEARCH_LABEL = "search.label";

  /** The key of the heading of the links to the document's lists ("Lists"). */
  public static final String LISTS_LABEL = "lists.label";

  /** The key of the heading of the inverse-relations block ("Incoming relations"). */
  public static final String INVERSE_RELATIONS_LABEL = "inverseRelations.label";

  /** The key of the heading of the thesaurus hierarchy block ("Hierarchy"). */
  public static final String HIERARCHY_LABEL = "hierarchy.label";

  /** The key of the heading of the distribution links block ("Also available as"). */
  public static final String DISTRIBUTIONS_LABEL = "distributions.label";

  /** The key of the heading of the fragments block ("Fragments"). */
  public static final String FRAGMENTS_LABEL = "fragments.label";

  /** The key of the licence label of the page footer ("Licence:"). */
  public static final String LICENCE_LABEL = "licence.label";

  /**
   * The lookup control that refuses the JVM-default-locale fallback: a language without a bundle
   * falls back straight to the base bundle, so the texts never depend on the locale of the host.
   */
  private static final ResourceBundle.Control NO_DEFAULT_LOCALE_FALLBACK =
      ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES);

  /** The texts of the base bundle: the current, untranslated words. */
  private static final InterfaceTexts DEFAULTS = new InterfaceTexts(baseBundle());

  private final ResourceBundle bundle;

  private InterfaceTexts(ResourceBundle bundle) {
    this.bundle = bundle;
  }

  /**
   * The texts of the base bundle — the words the pages showed before feature 072. Every overload
   * and call site that does not resolve a page language keeps these, so existing behaviour is
   * unchanged.
   */
  public static InterfaceTexts defaults() {
    return DEFAULTS;
  }

  /**
   * The interface texts of the negotiated page language (FR-HTML-12, step 7a): the bundle of {@code
   * pageLang} when one ships, the base bundle otherwise — a {@code null}, blank or ill-formed
   * language tag resolves to the base bundle too. A regional tag falls back through its base
   * language ({@code fr-BE} finds the {@code fr} bundle), the same prefix matching the language
   * negotiation itself uses.
   *
   * @param pageLang the negotiated page language, e.g. {@code nl}, {@code en} or {@code fr-BE}
   * @return the texts for that language, with the documented fallback to the base bundle
   */
  public static InterfaceTexts of(String pageLang) {
    Locale locale = localeOf(pageLang);
    if (locale == null) {
      return DEFAULTS;
    }
    return new InterfaceTexts(
        ResourceBundle.getBundle(
            BUNDLE_BASE_NAME,
            locale,
            InterfaceTexts.class.getClassLoader(),
            NO_DEFAULT_LOCALE_FALLBACK));
  }

  /**
   * The text of one interface key in this language: the language bundle's value, or the base
   * bundle's value when the language bundle does not carry the key (the {@link ResourceBundle}
   * parent chain).
   *
   * @param key one of the {@code *}-constants of this class
   * @return the translated word; never {@code null}
   * @throws java.util.MissingResourceException when the key is absent from the base bundle too — a
   *     packaging error, not a translation gap
   */
  public String text(String key) {
    return bundle.getString(key);
  }

  /** The locale of a page language tag, or {@code null} when the tag carries no language. */
  private static Locale localeOf(String pageLang) {
    if (pageLang == null || pageLang.isBlank()) {
      return null;
    }
    Locale locale = Locale.forLanguageTag(pageLang.trim());
    return locale.getLanguage().isEmpty() ? null : locale;
  }

  /** The base bundle itself, found through the root candidate locale. */
  private static ResourceBundle baseBundle() {
    return ResourceBundle.getBundle(
        BUNDLE_BASE_NAME,
        Locale.ROOT,
        InterfaceTexts.class.getClassLoader(),
        NO_DEFAULT_LOCALE_FALLBACK);
  }
}
