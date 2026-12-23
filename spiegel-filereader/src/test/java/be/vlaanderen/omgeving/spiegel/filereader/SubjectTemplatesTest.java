package be.vlaanderen.omgeving.spiegel.filereader;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Tests of the shared subject-template mechanism (feature 086, ADR 0114): the placeholder
 * enumeration and the rendering skeleton both mirror repositories duplicated.
 */
class SubjectTemplatesTest {

  @Test
  void placeholdersAreListedInOrderOfAppearance() {
    assertThat(SubjectTemplates.placeholders("https://example.org/id/{code}"))
        .containsExactly("code");
    assertThat(SubjectTemplates.placeholders("{a}/x/{b}/{a}")).containsExactly("a", "b", "a");
    assertThat(SubjectTemplates.placeholders("https://example.org/id/constant")).isEmpty();
  }

  @Test
  void renderReplacesEveryPlaceholderAndKeepsTheRest() {
    Map<String, String> row = Map.of("code", "BE", "name", "Belgie");

    String rendered =
        SubjectTemplates.render(
            "https://example.org/{name}/{code}", name -> row.getOrDefault(name, ""));

    assertThat(rendered).isEqualTo("https://example.org/Belgie/BE");
  }

  @Test
  void renderKeepsRegexCharactersInTheValuesLiteral() {
    // $" and \ are special to Matcher.appendReplacement; the shared skeleton quotes them, like
    // both repositories did before the extraction.
    String rendered = SubjectTemplates.render("https://example.org/id/{code}", name -> "a$b\\c");

    assertThat(rendered).isEqualTo("https://example.org/id/a$b\\c");
  }

  @Test
  void renderWithoutPlaceholdersReturnsTheTemplateAsIs() {
    assertThat(SubjectTemplates.render("https://example.org/id/constant", name -> "x"))
        .isEqualTo("https://example.org/id/constant");
  }
}
