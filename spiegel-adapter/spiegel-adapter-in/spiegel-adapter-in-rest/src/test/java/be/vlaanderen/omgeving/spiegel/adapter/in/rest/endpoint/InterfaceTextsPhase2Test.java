package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.vocabulary.RDFS;
import org.junit.jupiter.api.Test;

/**
 * Feature 074 (FR-HTML-12, interface texts phase 2, ADR 0102), unit and view level: the remaining
 * fixed labels of the description templates — {@code Type:}, {@code View on map}, {@code
 * Collection}, {@code Search this list:}, {@code Search}, {@code Lists}, {@code Incoming
 * relations}, {@code Hierarchy}, {@code Also available as}, {@code Fragments} and {@code Licence:}
 * — are interface texts of the negotiated page language, resolved from the same module-local
 * resource bundles as the texts of feature 072. These tests pin the resolution of every new key —
 * the base bundle holds the current words, {@code fr} and {@code de} translate them, a language
 * without a bundle falls back to the base bundle as a whole, a key missing from a language bundle
 * falls back per key (the test-only {@code qaa} bundle carries only {@code boolean.yes} and {@code
 * type.label}), a regional tag falls back through its base language, and the JVM's default locale
 * never takes part — and the view contract: the full {@link HtmlView#of} overload carries the
 * resolved labels on the view as the {@code texts} map, in the page language, so every handler that
 * renders a description template through that view serves them translated.
 *
 * <p>Feature 078 (FR-HTML-12, ADR 0106): a bundle for the default language ships — {@code
 * interface-texts_nl.properties} — so {@code nl} resolves to the Dutch words on purpose (index 3
 * below), not to the base bundle; the pages that hardcode {@code pageLang} {@code "nl"} (the
 * dataset description and the SPARQL result pages) render Dutch too. The per-key fallback into the
 * Dutch bundle is pinned with the test-only {@code nl-BE} bundle, which carries only {@code
 * boolean.yes}: every key it does not carry falls back to the {@code nl} bundle.
 */
class InterfaceTextsPhase2Test {

  /**
   * The new keys of feature 074 with the word the base, fr, de and nl bundles carry for each
   * (feature 078, ADR 0106, added the nl column). "Type:" is identical in Dutch, as "Collection"
   * and "Fragments" are in French.
   */
  private static final Map<String, String[]> WORDS = new LinkedHashMap<>();

  static {
    WORDS.put(InterfaceTexts.TYPE_LABEL, new String[] {"Type:", "Type:", "Typ:", "Type:"});
    WORDS.put(
        InterfaceTexts.VIEW_ON_MAP_LABEL,
        new String[] {
          "View on map", "Voir sur la carte", "Auf der Karte anzeigen", "Bekijk op kaart"
        });
    WORDS.put(
        InterfaceTexts.COLLECTION_LABEL,
        new String[] {"Collection", "Collection", "Kollektion", "Collectie"});
    WORDS.put(
        InterfaceTexts.LIST_SEARCH_LABEL,
        new String[] {
          "Search this list:",
          "Rechercher dans cette liste:",
          "Diese Liste durchsuchen:",
          "Doorzoek deze lijst:"
        });
    WORDS.put(
        InterfaceTexts.SEARCH_LABEL, new String[] {"Search", "Rechercher", "Suchen", "Zoeken"});
    WORDS.put(InterfaceTexts.LISTS_LABEL, new String[] {"Lists", "Listes", "Listen", "Lijsten"});
    WORDS.put(
        InterfaceTexts.INVERSE_RELATIONS_LABEL,
        new String[] {
          "Incoming relations",
          "Relations entrantes",
          "Eingehende Beziehungen",
          "Inkomende relaties"
        });
    WORDS.put(
        InterfaceTexts.HIERARCHY_LABEL,
        new String[] {"Hierarchy", "Hiérarchie", "Hierarchie", "Hiërarchie"});
    WORDS.put(
        InterfaceTexts.DISTRIBUTIONS_LABEL,
        new String[] {
          "Also available as",
          "Également disponible en",
          "Auch verfügbar als",
          "Ook beschikbaar als"
        });
    WORDS.put(
        InterfaceTexts.FRAGMENTS_LABEL,
        new String[] {"Fragments", "Fragments", "Fragmente", "Fragmenten"});
    WORDS.put(
        InterfaceTexts.LICENCE_LABEL,
        new String[] {"Licence:", "Licence:", "Lizenz:", "Licentie:"});
    // Feature 089 (ADR 0117, decision 4): the accessibility structure texts — the skip link, the
    // property-table caption and the navigation-landmark names. The fr and de bundles fall back to
    // the base bundle per key until translated (ADR 0117, decision 4), so their columns carry the
    // base word; the nl bundle carries the Dutch words on purpose, as feature 078 decided.
    WORDS.put(
        InterfaceTexts.SKIP_TO_CONTENT_LABEL,
        new String[] {
          "Skip to content", "Skip to content", "Skip to content", "Direct naar inhoud"
        });
    WORDS.put(
        InterfaceTexts.PROPERTIES_CAPTION,
        new String[] {"Properties", "Properties", "Properties", "Eigenschappen"});
    WORDS.put(InterfaceTexts.NAV_LISTS_LABEL, new String[] {"Lists", "Lists", "Lists", "Lijsten"});
    WORDS.put(
        InterfaceTexts.NAV_INVERSE_RELATIONS_LABEL,
        new String[] {
          "Incoming relations", "Incoming relations", "Incoming relations", "Inkomende relaties"
        });
    WORDS.put(
        InterfaceTexts.NAV_DISTRIBUTIONS_LABEL,
        new String[] {
          "Also available as", "Also available as", "Also available as", "Ook beschikbaar als"
        });
    WORDS.put(
        InterfaceTexts.NAV_FRAGMENTS_LABEL,
        new String[] {"Fragments", "Fragments", "Fragments", "Fragmenten"});
  }

  /**
   * The keys of the view's {@code texts} map, in order, with the bundle key each one resolves — the
   * contract between {@link HtmlView} and the description templates.
   */
  private static final Map<String, String> VIEW_KEYS = new LinkedHashMap<>();

  static {
    VIEW_KEYS.put("typeLabel", InterfaceTexts.TYPE_LABEL);
    VIEW_KEYS.put("viewOnMapLabel", InterfaceTexts.VIEW_ON_MAP_LABEL);
    VIEW_KEYS.put("collectionLabel", InterfaceTexts.COLLECTION_LABEL);
    VIEW_KEYS.put("listSearchLabel", InterfaceTexts.LIST_SEARCH_LABEL);
    VIEW_KEYS.put("searchLabel", InterfaceTexts.SEARCH_LABEL);
    VIEW_KEYS.put("listsLabel", InterfaceTexts.LISTS_LABEL);
    VIEW_KEYS.put("inverseRelationsLabel", InterfaceTexts.INVERSE_RELATIONS_LABEL);
    VIEW_KEYS.put("hierarchyLabel", InterfaceTexts.HIERARCHY_LABEL);
    VIEW_KEYS.put("distributionsLabel", InterfaceTexts.DISTRIBUTIONS_LABEL);
    VIEW_KEYS.put("fragmentsLabel", InterfaceTexts.FRAGMENTS_LABEL);
    VIEW_KEYS.put("licenceLabel", InterfaceTexts.LICENCE_LABEL);
    // Feature 089 (ADR 0117, decision 4): the accessibility structure texts, in the order HtmlView
    // resolves them onto the view.
    VIEW_KEYS.put("skipToContentLabel", InterfaceTexts.SKIP_TO_CONTENT_LABEL);
    VIEW_KEYS.put("propertiesCaption", InterfaceTexts.PROPERTIES_CAPTION);
    VIEW_KEYS.put("navListsLabel", InterfaceTexts.NAV_LISTS_LABEL);
    VIEW_KEYS.put("navInverseRelationsLabel", InterfaceTexts.NAV_INVERSE_RELATIONS_LABEL);
    VIEW_KEYS.put("navDistributionsLabel", InterfaceTexts.NAV_DISTRIBUTIONS_LABEL);
    VIEW_KEYS.put("navFragmentsLabel", InterfaceTexts.NAV_FRAGMENTS_LABEL);
  }

  /** The expected words of one language: index 0 base, 1 fr, 2 de, 3 nl (feature 078). */
  private static void assertWords(InterfaceTexts texts, int language) {
    WORDS.forEach((key, words) -> assertThat(texts.text(key)).as(key).isEqualTo(words[language]));
  }

  @Test
  void theBaseBundleHoldsTheCurrentWordsForEveryNewKey() {
    assertWords(InterfaceTexts.defaults(), 0);
  }

  @Test
  void theDefaultLanguageResolvesToTheDutchBundleForEveryNewKey() {
    // nl is the default page language (ADR 0039) and ships its own bundle since feature 078
    // (ADR 0106), so a page in the default language renders the Dutch words on purpose.
    assertWords(InterfaceTexts.of("nl"), 3);
  }

  @Test
  void theFrenchBundleTranslatesEveryNewKey() {
    assertWords(InterfaceTexts.of("fr"), 1);
  }

  @Test
  void theGermanBundleTranslatesEveryNewKey() {
    assertWords(InterfaceTexts.of("de"), 2);
  }

  @Test
  void aLanguageWithoutABundleFallsBackToTheBaseBundleForEveryNewKey() {
    // es ships no bundle; en ships none either — its words are the base bundle's today.
    for (String language : new String[] {"es", "en", "it"}) {
      assertWords(InterfaceTexts.of(language), 0);
    }
  }

  @Test
  void aKeyMissingFromALanguageBundleFallsBackToTheBaseBundlePerKey() {
    // The test-only qaa bundle (private-use language tag) carries only boolean.yes and
    // type.label; every other new key falls back to the base bundle's value.
    InterfaceTexts texts = InterfaceTexts.of("qaa");
    assertThat(texts.text(InterfaceTexts.TYPE_LABEL)).isEqualTo("qaa-type");
    WORDS.forEach(
        (key, words) -> {
          if (!key.equals(InterfaceTexts.TYPE_LABEL)) {
            assertThat(texts.text(key)).as(key).isEqualTo(words[0]);
          }
        });
  }

  @Test
  void aRegionalTagFallsBackThroughItsBaseLanguage() {
    // The same prefix matching the language negotiation itself uses (ADR 0039). nl-BE finds the
    // test-only nl-BE bundle (feature 078), which carries only boolean.yes — none of these eleven
    // keys — so each of them falls back per key to the nl bundle through the parent chain.
    assertWords(InterfaceTexts.of("fr-BE"), 1);
    assertWords(InterfaceTexts.of("de-AT"), 2);
    assertWords(InterfaceTexts.of("en-GB"), 0);
    assertWords(InterfaceTexts.of("nl-BE"), 3);
  }

  @Test
  void languageTagsAreCaseInsensitiveAndTrimmed() {
    assertWords(InterfaceTexts.of("FR"), 1);
    assertWords(InterfaceTexts.of(" de "), 2);
  }

  @Test
  void aNullBlankOrIllFormedLanguageResolvesToTheBaseBundle() {
    for (String language : new String[] {null, "", "   ", "!!"}) {
      assertWords(InterfaceTexts.of(language), 0);
    }
  }

  /** The view of one description page in the given page language, through the full overload. */
  private static Map<String, Object> viewOf(String pageLang) {
    Model model = ModelFactory.createDefaultModel();
    Resource root = model.createResource("https://data.example.org/id/organisatie/42");
    root.addProperty(RDFS.label, model.createLiteral("Organisatie 42", "nl"));
    return HtmlView.of(
        model,
        root.getURI(),
        "https://data.example.org/doc/organisatie/42",
        null,
        List.of("nl", "en", "fr", "de"),
        pageLang,
        List.of(),
        null,
        Map.of(),
        VocabularyLabels.empty(),
        TenantConfiguration.RenderRules.EMPTY,
        TenantConfiguration.MapSettings.EMPTY,
        TenantConfiguration.WithdrawnStatus.EMPTY,
        null);
  }

  @Test
  @SuppressWarnings("unchecked")
  void theViewCarriesEveryLabelInThePageLanguage() {
    Map<String, String> french = (Map<String, String>) viewOf("fr").get("texts");
    assertThat(french.keySet()).containsExactlyElementsOf(VIEW_KEYS.keySet());
    VIEW_KEYS.forEach(
        (viewKey, bundleKey) ->
            assertThat(french.get(viewKey)).as(viewKey).isEqualTo(WORDS.get(bundleKey)[1]));

    Map<String, String> german = (Map<String, String>) viewOf("de").get("texts");
    VIEW_KEYS.forEach(
        (viewKey, bundleKey) ->
            assertThat(german.get(viewKey)).as(viewKey).isEqualTo(WORDS.get(bundleKey)[2]));

    // Feature 078 (ADR 0106): the default language carries the Dutch words on purpose.
    Map<String, String> dutch = (Map<String, String>) viewOf("nl").get("texts");
    assertThat(dutch.keySet()).containsExactlyElementsOf(VIEW_KEYS.keySet());
    VIEW_KEYS.forEach(
        (viewKey, bundleKey) ->
            assertThat(dutch.get(viewKey)).as(viewKey).isEqualTo(WORDS.get(bundleKey)[3]));
  }

  @Test
  @SuppressWarnings("unchecked")
  void theViewCarriesTheDutchWordsInTheDefaultLanguageAndTheBaseWordsWithoutABundle() {
    // Feature 078 (ADR 0106): the full overload with the default language, and the short overloads
    // that hardcode "nl" (the dataset description and the SPARQL result pages), carry the Dutch
    // words — those pages render Dutch on purpose now. A language without a bundle still carries
    // the base-bundle words, byte-identical to before feature 074.
    for (Map<String, Object> view :
        List.of(viewOf("nl"), HtmlView.of(model(), root(), document()))) {
      Map<String, String> texts = (Map<String, String>) view.get("texts");
      assertThat(texts.keySet()).containsExactlyElementsOf(VIEW_KEYS.keySet());
      VIEW_KEYS.forEach(
          (viewKey, bundleKey) ->
              assertThat(texts.get(viewKey)).as(viewKey).isEqualTo(WORDS.get(bundleKey)[3]));
    }
    Map<String, String> withoutBundle = (Map<String, String>) viewOf("es").get("texts");
    assertThat(withoutBundle.keySet()).containsExactlyElementsOf(VIEW_KEYS.keySet());
    VIEW_KEYS.forEach(
        (viewKey, bundleKey) ->
            assertThat(withoutBundle.get(viewKey)).as(viewKey).isEqualTo(WORDS.get(bundleKey)[0]));
  }

  private static Model model() {
    Model model = ModelFactory.createDefaultModel();
    model
        .createResource(root())
        .addProperty(RDFS.label, model.createLiteral("Organisatie 42", "nl"));
    return model;
  }

  private static String root() {
    return "https://data.example.org/id/organisatie/42";
  }

  private static String document() {
    return "https://data.example.org/doc/organisatie/42";
  }
}
