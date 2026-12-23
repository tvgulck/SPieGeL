package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Feature 089 (ADR 0117, decision 3; spec 089, AC-1.4–AC-1.6): the {@code ?lang=} parameter is
 * validated before it is reflected into {@code <html lang>} and {@code Content-Language}. A
 * syntactically ill-formed tag is ignored and negotiation continues with the {@code
 * Accept-Language} header and the tenant's default; a well-formed tag must resolve against the
 * tenant's offered languages (exact match, or a regional tag falling back to its offered base
 * language); a tenant that offers no languages accepts any well-formed tag, so the existing {@code
 * es}/{@code en}/{@code qaa} pins keep passing there.
 */
class LanguageNegotiatorTest {

  private final LanguageNegotiator negotiator = new LanguageNegotiator();

  /** A tenant offering four languages, as the multilingual integration tests configure. */
  private static TenantConfiguration offeringTenant(List<String> languages) {
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        "data.example.org",
        null,
        List.of(),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of(),
        languages,
        null);
  }

  /** A tenant that offers no languages (the five-argument constructor leaves them unset). */
  private static TenantConfiguration noLanguageTenant() {
    return new TenantConfiguration(
        "example", URI.create("https://data.example.org"), "data.example.org", null, List.of());
  }

  private static MockHttpServletRequest request(String lang, String acceptLanguage) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/doc/organisatie/42");
    if (lang != null) {
      request.setParameter(LanguageNegotiator.LANGUAGE_PARAMETER, lang);
    }
    if (acceptLanguage != null) {
      request.addHeader("Accept-Language", acceptLanguage);
    }
    return request;
  }

  @Test
  void anOfferedLanguageParameterIsHonoured() {
    LanguageNegotiator.Selection selection =
        negotiator.negotiate(request("fr", null), offeringTenant(List.of("nl", "en", "fr", "de")));
    assertThat(selection.language()).isEqualTo("fr");
    assertThat(selection.byHeader()).isFalse();
  }

  @Test
  void aRegionalTagFallsBackToItsOfferedBaseLanguage() {
    // AC-1.5: ?lang=nl-BE resolves to the offered base language nl.
    LanguageNegotiator.Selection selection =
        negotiator.negotiate(
            request("nl-BE", null), offeringTenant(List.of("nl", "en", "fr", "de")));
    assertThat(selection.language()).isEqualTo("nl");
    assertThat(selection.byHeader()).isFalse();
  }

  @Test
  void aWellFormedButUnofferedTagFallsBackToHeaderOrDefault() {
    // AC-1.5: ?lang=es is well-formed but not offered by a tenant offering nl,en,fr,de, so it is
    // ignored and negotiation continues — here to the tenant's default (no header present).
    LanguageNegotiator.Selection selection =
        negotiator.negotiate(request("es", null), offeringTenant(List.of("nl", "en", "fr", "de")));
    assertThat(selection.language()).isEqualTo("nl");
    assertThat(selection.byHeader()).isFalse();
  }

  @Test
  void aWellFormedButUnofferedTagFallsBackToTheHeaderWhenItDecides() {
    // AC-1.5: the ignored ?lang=es lets the Accept-Language header decide instead.
    LanguageNegotiator.Selection selection =
        negotiator.negotiate(
            request("es", "fr-BE, nl;q=0.5"), offeringTenant(List.of("nl", "en", "fr", "de")));
    assertThat(selection.language()).isEqualTo("fr");
    assertThat(selection.byHeader()).isTrue();
  }

  @Test
  void anIllFormedTagIsIgnoredAndNegotiationContinues() {
    // AC-1.4: ?lang=<script> and ?lang=123 are ill-formed; the ill-formed value never reaches the
    // page language, and negotiation continues with the header or the tenant's default.
    for (String illFormed : new String[] {"<script>", "123", "nl..be", "a b", "-nl", "nl-"}) {
      LanguageNegotiator.Selection selection =
          negotiator.negotiate(
              request(illFormed, null), offeringTenant(List.of("nl", "en", "fr", "de")));
      assertThat(selection.language())
          .as("ill-formed ?lang=%s is ignored", illFormed)
          .isEqualTo("nl");
    }
    LanguageNegotiator.Selection byHeader =
        negotiator.negotiate(
            request("<script>", "de"), offeringTenant(List.of("nl", "en", "fr", "de")));
    assertThat(byHeader.language()).isEqualTo("de");
    assertThat(byHeader.byHeader()).isTrue();
  }

  @Test
  void aTenantWithoutLanguagesAcceptsAnyWellFormedTag() {
    // AC-1.6: a tenant that offers no languages accepts any well-formed tag, so the existing es,
    // en and test-only qaa pins keep passing byte-identical. The tag is trimmed and lowercased,
    // exactly as before feature 089.
    for (String tag : new String[] {"es", "en", "qaa"}) {
      LanguageNegotiator.Selection selection =
          negotiator.negotiate(request(tag, null), noLanguageTenant());
      assertThat(selection.language())
          .as("?lang=%s on a tenant without languages", tag)
          .isEqualTo(tag);
      assertThat(selection.byHeader()).isFalse();
    }
    assertThat(negotiator.negotiate(request("nl-BE", null), noLanguageTenant()).language())
        .isEqualTo("nl-be");
  }

  @Test
  void aTenantWithoutLanguagesStillRejectsIllFormedTags() {
    LanguageNegotiator.Selection selection =
        negotiator.negotiate(request("<script>", null), noLanguageTenant());
    assertThat(selection.language()).isEqualTo(LanguageNegotiator.DEFAULT_LANGUAGE);
  }

  @Test
  void theParameterIsTrimmedAndLowercasedBeforeValidation() {
    LanguageNegotiator.Selection selection =
        negotiator.negotiate(
            request("  FR ", null), offeringTenant(List.of("nl", "en", "fr", "de")));
    assertThat(selection.language()).isEqualTo("fr");
  }

  @Test
  void withoutHintsTheTenantDefaultIsUsed() {
    LanguageNegotiator.Selection selection =
        negotiator.negotiate(request(null, null), offeringTenant(List.of("nl", "en", "fr", "de")));
    assertThat(selection.language()).isEqualTo("nl");
    assertThat(selection.byHeader()).isFalse();
    // A tenant without languages defaults to the platform default nl.
    assertThat(negotiator.negotiate(request(null, null), noLanguageTenant()).language())
        .isEqualTo(LanguageNegotiator.DEFAULT_LANGUAGE);
  }

  @Test
  void validatedLanguageParameterReturnsNullForAbsentBlankAndIllFormedValues() {
    assertThat(LanguageNegotiator.validatedLanguageParameter(request(null, null))).isNull();
    assertThat(LanguageNegotiator.validatedLanguageParameter(request("   ", null))).isNull();
    assertThat(LanguageNegotiator.validatedLanguageParameter(request("<script>", null))).isNull();
    assertThat(LanguageNegotiator.validatedLanguageParameter(request("nl-BE", null)))
        .isEqualTo("nl-be");
  }
}
