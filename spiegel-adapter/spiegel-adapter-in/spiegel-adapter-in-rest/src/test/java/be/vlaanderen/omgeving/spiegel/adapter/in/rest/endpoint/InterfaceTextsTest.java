package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Feature 072 (FR-HTML-12, phase 2, ADR 0100), unit level: {@link InterfaceTexts} resolves the
 * interface texts of the HTML pages from the module-local resource bundles, driven by the
 * negotiated page language. These tests pin the resolution rules: the base bundle holds the current
 * words, a language bundle translates them, a language without a bundle falls back to the base
 * bundle as a whole, a key missing from a language bundle falls back per key (the test-only {@code
 * qaa} bundle of src/test/resources carries only {@code boolean.yes}), a regional tag falls back
 * through its base language, and the JVM's default locale never takes part.
 *
 * <p>Feature 078 (FR-HTML-12, ADR 0106): a bundle for the default language ships — {@code
 * interface-texts_nl.properties} — so {@code nl} resolves to the Dutch words on purpose, not to the
 * base bundle. The per-key fallback into the Dutch bundle is pinned with the test-only {@code
 * nl-BE} bundle of src/test/resources, which carries only {@code boolean.yes}: every key it does
 * not carry falls back to the {@code nl} bundle through the parent chain.
 */
class InterfaceTextsTest {

  @Test
  void theBaseBundleHoldsTheCurrentWords() {
    InterfaceTexts texts = InterfaceTexts.defaults();
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("yes");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("no");
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Successor:");
  }

  @Test
  void theDefaultLanguageResolvesToTheDutchBundle() {
    // nl is the default page language (ADR 0039) and ships its own bundle since feature 078
    // (ADR 0106): the product owner decided that Dutch pages render Dutch instead of the base
    // bundle's English words on purpose. "Status:" is identical in Dutch, as in German.
    InterfaceTexts texts = InterfaceTexts.of("nl");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("ja");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("nee");
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Opvolger:");
  }

  @Test
  void theDutchBundleTranslatesEveryKey() {
    // Feature 078 (ADR 0106): every key of the base bundle has a careful Dutch translation — the
    // yes/no and status/successor labels of feature 072 and the eleven labels of feature 074.
    // "Status:" and "Type:" are identical words in Dutch and deliberately kept the same.
    InterfaceTexts texts = InterfaceTexts.of("nl");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("ja");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("nee");
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Opvolger:");
    assertThat(texts.text(InterfaceTexts.TYPE_LABEL)).isEqualTo("Type:");
    assertThat(texts.text(InterfaceTexts.VIEW_ON_MAP_LABEL)).isEqualTo("Bekijk op kaart");
    assertThat(texts.text(InterfaceTexts.COLLECTION_LABEL)).isEqualTo("Collectie");
    assertThat(texts.text(InterfaceTexts.LIST_SEARCH_LABEL)).isEqualTo("Doorzoek deze lijst:");
    assertThat(texts.text(InterfaceTexts.SEARCH_LABEL)).isEqualTo("Zoeken");
    assertThat(texts.text(InterfaceTexts.LISTS_LABEL)).isEqualTo("Lijsten");
    assertThat(texts.text(InterfaceTexts.INVERSE_RELATIONS_LABEL)).isEqualTo("Inkomende relaties");
    assertThat(texts.text(InterfaceTexts.HIERARCHY_LABEL)).isEqualTo("Hiërarchie");
    assertThat(texts.text(InterfaceTexts.DISTRIBUTIONS_LABEL)).isEqualTo("Ook beschikbaar als");
    assertThat(texts.text(InterfaceTexts.FRAGMENTS_LABEL)).isEqualTo("Fragmenten");
    assertThat(texts.text(InterfaceTexts.LICENCE_LABEL)).isEqualTo("Licentie:");
  }

  @Test
  void theFrenchBundleTranslatesEveryKey() {
    InterfaceTexts texts = InterfaceTexts.of("fr");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("oui");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("non");
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Statut:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Successeur:");
  }

  @Test
  void theGermanBundleTranslatesEveryKey() {
    InterfaceTexts texts = InterfaceTexts.of("de");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("Ja");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("Nein");
    // "Status:" is the same word in German; the bundle carries it deliberately.
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Nachfolger:");
  }

  @Test
  void aLanguageWithoutABundleFallsBackToTheBaseBundle() {
    // es ships no bundle; en ships none either — its words are the base bundle's today.
    for (String language : new String[] {"es", "en", "it"}) {
      InterfaceTexts texts = InterfaceTexts.of(language);
      assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("yes");
      assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("no");
      assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
      assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Successor:");
    }
  }

  @Test
  void aKeyMissingFromALanguageBundleFallsBackToTheBaseBundlePerKey() {
    // The test-only qaa bundle (private-use language tag) carries only boolean.yes.
    InterfaceTexts texts = InterfaceTexts.of("qaa");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("qaa-yes");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("no");
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Successor:");
  }

  @Test
  void aKeyMissingFromARegionalDutchBundleFallsBackPerKeyToTheDutchBundle() {
    // Feature 078 (ADR 0106): the test-only nl-BE bundle carries only boolean.yes, so that key
    // resolves to its own value and every other key falls back per key to the nl bundle through
    // the parent chain — the Dutch link of the fallback, next to the qaa bundle's fall-back to
    // the base bundle above. The nl bundle itself carries every key, so no key falls through it
    // to the base bundle.
    InterfaceTexts texts = InterfaceTexts.of("nl-BE");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("nl-BE-yes");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("nee");
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Opvolger:");
  }

  @Test
  void aRegionalTagFallsBackThroughItsBaseLanguage() {
    // The same prefix matching the language negotiation itself uses (ADR 0039): fr-BE finds the fr
    // bundle; en-GB finds no en bundle and falls back to the base bundle.
    assertThat(InterfaceTexts.of("fr-BE").text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("oui");
    assertThat(InterfaceTexts.of("en-GB").text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("yes");
  }

  @Test
  void languageTagsAreCaseInsensitiveAndTrimmed() {
    assertThat(InterfaceTexts.of("FR").text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("oui");
    assertThat(InterfaceTexts.of(" fr ").text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("oui");
  }

  @Test
  void aNullBlankOrIllFormedLanguageResolvesToTheBaseBundle() {
    for (String language : new String[] {null, "", "   ", "!!"}) {
      assertThat(InterfaceTexts.of(language).text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("yes");
      assertThat(InterfaceTexts.of(language).text(InterfaceTexts.STATUS_LABEL))
          .isEqualTo("Status:");
    }
  }
}
