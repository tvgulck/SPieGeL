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
 * <p>Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed texts of the remaining
 * templates — the collection, front page, portal, search, editor and error pages — become interface
 * texts of the negotiated page language too, resolved by each of those handlers from {@code
 * InterfaceTexts.of(pageLang)} and carried on the handler's model as a {@code texts} map, the same
 * mechanism feature 074 wired into {@code HtmlView} for the description templates. The new keys are
 * the words those templates showed before this feature; the base bundle holds them, so a page whose
 * negotiated language has no bundle renders byte-identical to before, and the {@code nl} bundle
 * renders Dutch on purpose, as feature 078 decided.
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

  // Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed texts of the
  // collection, front page, portal, search, editor and error templates.

  /** The key of the heading above the members of the collection page ("Members"). */
  public static final String MEMBERS_LABEL = "members.label";

  /** The key of the note of a collection without members ("This collection has no members."). */
  public static final String COLLECTION_EMPTY = "collection.empty";

  /** The key of the note of a front-page block that failed ("Could not be loaded."). */
  public static final String BLOCK_FAILED = "block.failed";

  /** The key of the front-page link to the dataset description ("Dataset description"). */
  public static final String DATASET_DESCRIPTION_LABEL = "datasetDescription.label";

  /** The key of the front-page link to a SPARQL endpoint ("SPARQL endpoint"). */
  public static final String SPARQL_ENDPOINT_LABEL = "sparqlEndpoint.label";

  /** The key of the front-page link to the document scheme ("Documents"). */
  public static final String DOCUMENTS_LABEL = "documents.label";

  /** The key of the front-page link to the identifier redirects ("Identifier redirects"). */
  public static final String IDENTIFIER_REDIRECTS_LABEL = "identifierRedirects.label";

  /** The key of the prefix of a front-page example-query link ("Example:"). */
  public static final String EXAMPLE_QUERY_LABEL = "exampleQuery.label";

  /**
   * The key of the portal note when the domain catalogue could not be loaded ("The domain catalogue
   * could not be loaded; showing the configured domains.").
   */
  public static final String PORTAL_DISCOVERY_FAILED = "portal.discoveryFailed";

  /** The key of the search-page note when search is unavailable ("Search is unavailable…"). */
  public static final String SEARCH_UNAVAILABLE = "search.unavailable";

  /** The key of the search-page results heading ("Results for", before the quoted keyword). */
  public static final String SEARCH_RESULTS_FOR = "search.resultsFor";

  /** The key of the search-page note when the search failed ("Search could not be completed."). */
  public static final String SEARCH_FAILED = "search.failed";

  /** The key of the search-page note when nothing matched ("No results."). */
  public static final String SEARCH_NO_RESULTS = "search.noResults";

  /** The key of the editor page's title word ("SPARQL editor"). */
  public static final String EDITOR_TITLE = "editor.title";

  /** The key of the editor page's heading ("Federated SPARQL editor"). */
  public static final String EDITOR_HEADING = "editor.heading";

  /** The key of the query label of the editor's form ("Query"). */
  public static final String QUERY_LABEL = "query.label";

  /** The key of the editor's run button ("Run"). */
  public static final String RUN_LABEL = "run.label";

  /** The key of the heading of the editor's example queries ("Example queries"). */
  public static final String EXAMPLE_QUERIES_LABEL = "exampleQueries.label";

  /** The key of the editor's note above the example list ("Choose an example…"). */
  public static final String EDITOR_CHOOSE_EXAMPLE = "editor.chooseExample";

  /** The key of the heading of the editor's sources block ("Sources"). */
  public static final String SOURCES_LABEL = "sources.label";

  /** The key of the editor's note above the sources list ("The query federates over…"). */
  public static final String EDITOR_SOURCES_NOTE = "editor.sourcesNote";

  /** The key of the heading of the editor's results block ("Results"). */
  public static final String RESULTS_LABEL = "results.label";

  /** The key of the editor's initial results status ("No query run yet."). */
  public static final String EDITOR_NO_QUERY_RUN = "editor.noQueryRun";

  /** The key of the error page's request-identifier label ("Request id:"). */
  public static final String REQUEST_ID_LABEL = "requestId.label";

  // Feature 089 (ADR 0117, decision 4): the accessibility structure texts — the skip link, the
  // property-table caption and the accessible names of the navigation landmarks.

  /** The key of the skip link's text ("Skip to content"). */
  public static final String SKIP_TO_CONTENT_LABEL = "skipToContent.label";

  /** The key of the caption of the property table ("Properties"). */
  public static final String PROPERTIES_CAPTION = "properties.caption";

  /** The key of the accessible name of the lists navigation landmark ("Lists"). */
  public static final String NAV_LISTS_LABEL = "nav.lists.label";

  /** The key of the accessible name of the inverse-relations navigation landmark. */
  public static final String NAV_INVERSE_RELATIONS_LABEL = "nav.inverseRelations.label";

  /** The key of the accessible name of the distributions navigation landmark. */
  public static final String NAV_DISTRIBUTIONS_LABEL = "nav.distributions.label";

  /** The key of the accessible name of the fragments navigation landmark ("Fragments"). */
  public static final String NAV_FRAGMENTS_LABEL = "nav.fragments.label";

  /** The key of the accessible name of the front page's navigation landmark ("Domain links"). */
  public static final String NAV_FRONT_PAGE_LABEL = "nav.frontPage.label";

  // Feature 098 (ADR 0126): the texts of the collection page's filter/sort form and the friendly
  // error page of a rejected list parameter. New texts, so the base bundle holds their English
  // words and the nl bundle their Dutch words; fr/de fall back per key until translated.

  /** The key of the filter/sort form's section heading ("Filter and sort"). */
  public static final String FILTER_SORT_HEADING = "filterSort.heading";

  /** The key of the filter/sort form's submit button ("Apply"). */
  public static final String FILTER_SORT_APPLY = "filterSort.apply";

  /** The key of the sort selector's label ("Sort by"). */
  public static final String FILTER_SORT_SORT_LABEL = "filterSort.sortLabel";

  /** The key of the sort selector's empty option ("Default order"). */
  public static final String FILTER_SORT_DEFAULT_ORDER = "filterSort.defaultOrder";

  /** The key of the ascending direction word in a sort option ("ascending"). */
  public static final String SORT_DIRECTION_ASCENDING = "sortDirection.ascending";

  /** The key of the descending direction word in a sort option ("descending"). */
  public static final String SORT_DIRECTION_DESCENDING = "sortDirection.descending";

  /**
   * The key of the friendly error of an unknown filter ("This list does not offer that filter.").
   */
  public static final String LIST_ERROR_UNKNOWN_FILTER = "listError.unknownFilter";

  /** The key of the friendly error of an unknown sort field. */
  public static final String LIST_ERROR_UNKNOWN_SORT = "listError.unknownSort";

  /** The key of the friendly error of a repeated filter parameter. */
  public static final String LIST_ERROR_REPEATED_FILTER = "listError.repeatedFilter";

  /** The key of the friendly error of a repeated sort parameter. */
  public static final String LIST_ERROR_REPEATED_SORT = "listError.repeatedSort";

  /** The key of the friendly error of a value that fails its datatype's lexical check. */
  public static final String LIST_ERROR_INVALID_VALUE = "listError.invalidValue";

  /** The key of the friendly error of a list parameter on an endpoint without the group. */
  public static final String LIST_ERROR_NOT_CONFIGURED = "listError.notConfigured";

  /** The key of the friendly error of a keyword on an endpoint without an enabled search. */
  public static final String LIST_ERROR_SEARCH_NOT_ENABLED = "listError.searchNotEnabled";

  // Feature 096, phase 1 (ADR 0124, decisions 5 and 8; spec 096 AC-4.3, AC-5.1, RP-4, RP-12): the
  // editor island's chrome texts. New keys, coordinated with feature 089's keys above; fr/de fall
  // back per key until translated.

  /**
   * The key of the query label of the {@code /sparql} editor island ("Query"). The key deliberately
   * carries only the word the page already showed — the existing {@link #QUERY_LABEL} key carries
   * fr/de translations that would change the visible word — so the visible label stays
   * byte-identical in every language while the code editor's accessible name is sourced from the
   * bundles and associated with that visible label (AC-5.1).
   */
  public static final String ISLAND_QUERY_LABEL = "island.queryLabel";

  /**
   * The key of the escape-hatch help text of the editor island ("Keyboard: press Escape, then Tab
   * (or Shift+Tab) to move focus out of the editor."), documented next to the editor (AC-4.1) and
   * associated to it as its accessible description.
   */
  public static final String ISLAND_ESCAPE_HINT = "island.escapeHint";

  /** The key of the prefix-insertion control of the editor island ("Insert prefixes"). */
  public static final String ISLAND_INSERT_PREFIXES = "island.insertPrefixes";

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
