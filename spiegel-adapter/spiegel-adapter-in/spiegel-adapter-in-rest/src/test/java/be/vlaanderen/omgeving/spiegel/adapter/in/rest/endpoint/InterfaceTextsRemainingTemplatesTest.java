package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112), unit level: the fixed texts of the
 * remaining templates — the collection, front page, portal, search, editor and error pages — are
 * interface texts of the negotiated page language, resolved from the same module-local resource
 * bundles as the texts of features 072 and 074. These tests pin the resolution of every new key —
 * the base bundle holds the current words, {@code fr}, {@code de} and {@code nl} translate them, a
 * language without a bundle falls back to the base bundle as a whole, a key missing from a language
 * bundle falls back per key (the test-only {@code qaa} bundle carries only {@code boolean.yes} and
 * {@code type.label}), a regional tag falls back through its base language, and the JVM's default
 * locale never takes part.
 *
 * <p>Feature 078 (FR-HTML-12, ADR 0106): a bundle for the default language ships — {@code
 * interface-texts_nl.properties} — so {@code nl} resolves to the Dutch words on purpose (index 3
 * below), not to the base bundle. The per-key fallback into the Dutch bundle is pinned with the
 * test-only {@code nl-BE} bundle, which carries only {@code boolean.yes}: every key it does not
 * carry falls back to the {@code nl} bundle.
 *
 * <p>The French and Dutch words hold a typographic apostrophe (U+2019), not the ASCII {@code '}:
 * {@code th:text} escapes the ASCII apostrophe as {@code &#39;} in the rendered page, while U+2019
 * renders as clean UTF-8, like the other non-ASCII words ({@code Hiérarchie}). The base bundle
 * holds no apostrophe at all, so the base fallback renders byte-identical to the raw template text.
 */
class InterfaceTextsRemainingTemplatesTest {

  /**
   * The new keys of feature 084 with the word the base, fr, de and nl bundles carry for each. Words
   * that are identical in a language keep the same word on purpose ("Documents" and "Sources" in
   * French, "Query" in Dutch, as "Status:" and "Type:" are).
   */
  private static final Map<String, String[]> WORDS = new LinkedHashMap<>();

  static {
    WORDS.put(
        InterfaceTexts.MEMBERS_LABEL, new String[] {"Members", "Membres", "Mitglieder", "Leden"});
    WORDS.put(
        InterfaceTexts.COLLECTION_EMPTY,
        new String[] {
          "This collection has no members.",
          "Cette collection n’a pas de membres.",
          "Diese Kollektion hat keine Mitglieder.",
          "Deze collectie heeft geen leden."
        });
    WORDS.put(
        InterfaceTexts.BLOCK_FAILED,
        new String[] {
          "Could not be loaded.",
          "N’a pas pu être chargé.",
          "Konnte nicht geladen werden.",
          "Kon niet worden geladen."
        });
    WORDS.put(
        InterfaceTexts.DATASET_DESCRIPTION_LABEL,
        new String[] {
          "Dataset description",
          "Description du jeu de données",
          "Datasetbeschreibung",
          "Datasetbeschrijving"
        });
    WORDS.put(
        InterfaceTexts.SPARQL_ENDPOINT_LABEL,
        new String[] {
          "SPARQL endpoint", "Point d’accès SPARQL", "SPARQL-Endpunkt", "SPARQL-endpoint"
        });
    WORDS.put(
        InterfaceTexts.DOCUMENTS_LABEL,
        new String[] {"Documents", "Documents", "Dokumente", "Documenten"});
    WORDS.put(
        InterfaceTexts.IDENTIFIER_REDIRECTS_LABEL,
        new String[] {
          "Identifier redirects",
          "Redirections d’identifiants",
          "Identifier-Weiterleitungen",
          "Identificatie-redirects"
        });
    WORDS.put(
        InterfaceTexts.EXAMPLE_QUERY_LABEL,
        new String[] {"Example:", "Exemple:", "Beispiel:", "Voorbeeld:"});
    WORDS.put(
        InterfaceTexts.PORTAL_DISCOVERY_FAILED,
        new String[] {
          "The domain catalogue could not be loaded; showing the configured domains.",
          "Le catalogue de domaines n’a pas pu être chargé ; les domaines configurés sont affichés.",
          "Der Domänenkatalog konnte nicht geladen werden; die konfigurierten Domänen werden"
              + " angezeigt.",
          "De domeincatalogus kon niet worden geladen; de geconfigureerde domeinen worden getoond."
        });
    WORDS.put(
        InterfaceTexts.SEARCH_UNAVAILABLE,
        new String[] {
          "Search is unavailable for this domain.",
          "La recherche n’est pas disponible pour ce domaine.",
          "Die Suche ist für diese Domäne nicht verfügbar.",
          "Zoeken is niet beschikbaar voor dit domein."
        });
    WORDS.put(
        InterfaceTexts.SEARCH_RESULTS_FOR,
        new String[] {"Results for", "Résultats pour", "Ergebnisse für", "Resultaten voor"});
    WORDS.put(
        InterfaceTexts.SEARCH_FAILED,
        new String[] {
          "Search could not be completed.",
          "La recherche n’a pas pu aboutir.",
          "Die Suche konnte nicht abgeschlossen werden.",
          "De zoekopdracht kon niet worden voltooid."
        });
    WORDS.put(
        InterfaceTexts.SEARCH_NO_RESULTS,
        new String[] {"No results.", "Aucun résultat.", "Keine Ergebnisse.", "Geen resultaten."});
    WORDS.put(
        InterfaceTexts.EDITOR_TITLE,
        new String[] {"SPARQL editor", "Éditeur SPARQL", "SPARQL-Editor", "SPARQL-editor"});
    WORDS.put(
        InterfaceTexts.EDITOR_HEADING,
        new String[] {
          "Federated SPARQL editor",
          "Éditeur SPARQL fédéré",
          "Föderierter SPARQL-Editor",
          "Federatieve SPARQL-editor"
        });
    WORDS.put(InterfaceTexts.QUERY_LABEL, new String[] {"Query", "Requête", "Abfrage", "Query"});
    WORDS.put(InterfaceTexts.RUN_LABEL, new String[] {"Run", "Exécuter", "Ausführen", "Uitvoeren"});
    WORDS.put(
        InterfaceTexts.EXAMPLE_QUERIES_LABEL,
        new String[] {
          "Example queries", "Exemples de requêtes", "Beispielabfragen", "Voorbeeldquery’s"
        });
    WORDS.put(
        InterfaceTexts.EDITOR_CHOOSE_EXAMPLE,
        new String[] {
          "Choose an example to fill the query textarea:",
          "Choisissez un exemple pour remplir le champ de requête:",
          "Wählen Sie ein Beispiel, um das Abfragefeld zu füllen:",
          "Kies een voorbeeld om het queryveld in te vullen:"
        });
    WORDS.put(
        InterfaceTexts.SOURCES_LABEL, new String[] {"Sources", "Sources", "Quellen", "Bronnen"});
    WORDS.put(
        InterfaceTexts.EDITOR_SOURCES_NOTE,
        new String[] {
          "The query federates over these published sources of this domain:",
          "La requête est fédérée sur les sources publiées de ce domaine:",
          "Die Abfrage wird föderiert über die veröffentlichten Quellen dieser Domäne ausgeführt:",
          "De query wordt gefedereerd uitgevoerd over deze gepubliceerde bronnen van dit domein:"
        });
    WORDS.put(
        InterfaceTexts.RESULTS_LABEL,
        new String[] {"Results", "Résultats", "Ergebnisse", "Resultaten"});
    WORDS.put(
        InterfaceTexts.EDITOR_NO_QUERY_RUN,
        new String[] {
          "No query run yet.",
          "Aucune requête exécutée pour le moment.",
          "Noch keine Abfrage ausgeführt.",
          "Nog geen query uitgevoerd."
        });
    WORDS.put(
        InterfaceTexts.REQUEST_ID_LABEL,
        new String[] {"Request id:", "Identifiant de requête:", "Anfrage-ID:", "Aanvraag-id:"});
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
    // type.label; every new key falls back to the base bundle's value.
    InterfaceTexts texts = InterfaceTexts.of("qaa");
    WORDS.forEach((key, words) -> assertThat(texts.text(key)).as(key).isEqualTo(words[0]));
  }

  @Test
  void aRegionalTagFallsBackThroughItsBaseLanguage() {
    // The same prefix matching the language negotiation itself uses (ADR 0039). nl-BE finds the
    // test-only nl-BE bundle (feature 078), which carries only boolean.yes — none of these keys —
    // so each of them falls back per key to the nl bundle through the parent chain.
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

  @Test
  void theBaseBundleHoldsNoApostropheAndNoEscapedCharacter() {
    // The base fallback must render byte-identical to the raw template text, and th:text escapes
    // the ASCII apostrophe, quotes, &, < and > — so no base-bundle word may carry one. The
    // translated bundles write the typographic apostrophe (U+2019) instead, which renders as
    // clean UTF-8.
    WORDS.forEach(
        (key, words) ->
            assertThat(words[0])
                .as(key)
                .doesNotContain("'", "\"", "&", "<", ">")
                .doesNotContain("&#"));
  }
}
