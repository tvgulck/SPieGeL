package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.LanguageNegotiator;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.thymeleaf.context.IContext;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/**
 * Feature 089 (ADR 0117, decision 2; spec 089, AC-1.1, AC-1.2): the error page declares and renders
 * one consistent language — the negotiated page language drives the {@code <html lang>} attribute,
 * the Thymeleaf {@link Locale} and the {@code Content-Language} header together. When the request
 * matched a tenant the language is negotiated like on any HTML page; a request that matched no
 * tenant honours a well-formed {@code ?lang=} and otherwise falls back to the default language
 * ({@code nl}). Ill-formed {@code ?lang=} values are ignored (ADR 0117, decision 3).
 */
class HtmlErrorPagesTest {

  /** A tenant offering four languages. */
  private static TenantConfiguration offeringTenant() {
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
        List.of("nl", "en", "fr", "de"),
        null);
  }

  /** A real template engine that resolves the {@code error} template from the classpath. */
  private static SpringTemplateEngine templateEngine() {
    ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setTemplateMode(TemplateMode.HTML);
    resolver.setCharacterEncoding(StandardCharsets.UTF_8.name());
    resolver.setCacheable(false);
    SpringTemplateEngine engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);
    return engine;
  }

  private static MockHttpServletRequest request(TenantConfiguration tenant, String lang) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/doc/organisatie/999");
    if (tenant != null) {
      request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant);
    }
    if (lang != null) {
      request.setParameter("lang", lang);
    }
    return request;
  }

  private static ResponseEntity<String> render(
      SpringTemplateEngine engine, MockHttpServletRequest request) {
    return HtmlErrorPages.render(
        engine,
        request,
        HttpStatus.NOT_FOUND,
        "Not Found",
        "No endpoint matches this request",
        "urn:uuid:1234");
  }

  @Test
  void theNegotiatedLanguageDrivesLangAndContentLanguageTogether() {
    // AC-1.1: with a resolved tenant, ?lang=fr negotiates fr — the lang attribute, the rendered
    // words and the Content-Language header all carry fr.
    ResponseEntity<String> response = render(templateEngine(), request(offeringTenant(), "fr"));
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("fr");
    assertThat(response.getBody()).contains("lang=\"fr\"");
    assertThat(response.getBody()).contains("Identifiant de requête:");
  }

  @Test
  void withoutHintsTheTenantDefaultDrivesLangAndContentLanguage() {
    ResponseEntity<String> response = render(templateEngine(), request(offeringTenant(), null));
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("nl");
    assertThat(response.getBody()).contains("lang=\"nl\"");
  }

  @Test
  void withoutATenantTheDefaultLanguageIsUsedConsistently() {
    // AC-1.2: no tenant resolved and no ?lang= — the default language nl drives lang, the words
    // and Content-Language together.
    ResponseEntity<String> response = render(templateEngine(), request(null, null));
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("nl");
    assertThat(response.getBody()).contains("lang=\"nl\"");
  }

  @Test
  void withoutATenantAWellFormedLangParameterIsHonoured() {
    // The post-084 behaviour is preserved: a request that matched no tenant honours a well-formed
    // ?lang= (any well-formed tag, as for a tenant that offers no languages).
    ResponseEntity<String> response = render(templateEngine(), request(null, "es"));
    assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE)).isEqualTo("es");
    assertThat(response.getBody()).contains("lang=\"es\"");
  }

  @Test
  void anIllFormedLangParameterIsIgnored() {
    // AC-1.4: an ill-formed value never reaches lang or Content-Language; the default applies.
    for (String illFormed : new String[] {"<script>", "123"}) {
      ResponseEntity<String> withTenant =
          render(templateEngine(), request(offeringTenant(), illFormed));
      assertThat(withTenant.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE))
          .as("tenant + ill-formed ?lang=%s", illFormed)
          .isEqualTo("nl");
      assertThat(withTenant.getBody()).contains("lang=\"nl\"");
      ResponseEntity<String> withoutTenant = render(templateEngine(), request(null, illFormed));
      assertThat(withoutTenant.getHeaders().getFirst(HttpHeaders.CONTENT_LANGUAGE))
          .as("no tenant + ill-formed ?lang=%s", illFormed)
          .isEqualTo("nl");
      assertThat(withoutTenant.getBody()).contains("lang=\"nl\"");
    }
  }

  @Test
  void theThymeleafLocaleMatchesTheNegotiatedLanguage() {
    // AC-1.1: the Locale the template is processed with matches the negotiated page language
    // instead of being fixed at English. The engine is mocked to capture the context, because
    // TemplateEngine.process is final and the error template itself is not locale-sensitive.
    SpringTemplateEngine engine = mock(SpringTemplateEngine.class);
    when(engine.process(anyString(), any(IContext.class))).thenReturn("<html></html>");
    render(engine, request(offeringTenant(), "fr"));
    ArgumentCaptor<IContext> context = ArgumentCaptor.forClass(IContext.class);
    verify(engine).process(eq("error"), context.capture());
    assertThat(context.getValue().getLocale()).isEqualTo(Locale.forLanguageTag("fr"));

    SpringTemplateEngine defaultEngine = mock(SpringTemplateEngine.class);
    when(defaultEngine.process(anyString(), any(IContext.class))).thenReturn("<html></html>");
    render(defaultEngine, request(null, null));
    ArgumentCaptor<IContext> defaultContext = ArgumentCaptor.forClass(IContext.class);
    verify(defaultEngine).process(eq("error"), defaultContext.capture());
    assertThat(defaultContext.getValue().getLocale())
        .isEqualTo(Locale.forLanguageTag(LanguageNegotiator.DEFAULT_LANGUAGE));
  }
}
