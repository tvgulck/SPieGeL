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
  void theDefaultLanguageResolvesToTheBaseBundle() {
    // nl is the default page language (ADR 0039) and ships no bundle in this phase, so a page in
    // the default language keeps the current words — byte-identical rendering.
    InterfaceTexts texts = InterfaceTexts.of("nl");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_YES)).isEqualTo("yes");
    assertThat(texts.text(InterfaceTexts.BOOLEAN_NO)).isEqualTo("no");
    assertThat(texts.text(InterfaceTexts.STATUS_LABEL)).isEqualTo("Status:");
    assertThat(texts.text(InterfaceTexts.SUCCESSOR_LABEL)).isEqualTo("Successor:");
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
