package be.vlaanderen.omgeving.spiegel.filereader;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import org.junit.jupiter.api.Test;

/** Tests of the shared error contract (feature 086, ADR 0114). */
class SourceValidationTest {

  @Test
  void anAbsentValuePasses() {
    assertThatCode(() -> SourceValidation.checkIri(null, "A predicate")).doesNotThrowAnyException();
    assertThatCode(() -> SourceValidation.checkIri("  ", "A predicate")).doesNotThrowAnyException();
  }

  @Test
  void aValidAbsoluteIriPasses() {
    assertThatCode(
            () ->
                SourceValidation.checkIri(
                    "http://www.w3.org/2000/01/rdf-schema#label", "A predicate"))
        .doesNotThrowAnyException();
  }

  @Test
  void anInvalidIriFailsFast() {
    assertThatThrownBy(
            () -> SourceValidation.checkIri("not a valid IRI", "A CSV column mapping predicate"))
        .isInstanceOf(SourceException.class)
        .hasMessage("A CSV column mapping predicate 'not a valid IRI' is not a valid IRI.");
  }

  @Test
  void aRelativeIriFailsFast() {
    assertThatThrownBy(
            () ->
                SourceValidation.checkIri(
                    "example.org/ns/code", "A JSON pointer mapping predicate"))
        .isInstanceOf(SourceException.class)
        .hasMessage(
            "A JSON pointer mapping predicate 'example.org/ns/code' is not an absolute IRI.");
  }
}
