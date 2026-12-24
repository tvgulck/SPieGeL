package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The shared structural accessibility assertions of feature 089 (ADR 0117, decision 1; spec 089,
 * AC-4.1): jsoup parses the rendered HTML of an existing MockMvc test and asserts the structural
 * rules — the {@code <html lang>} attribute is present, well-formed and equal to the {@code
 * Content-Language} header; a skip link is the first focusable element of the body and its fragment
 * target exists; every {@code <nav>} landmark has an accessible name; every property table carries
 * a {@code <caption>} and scoped row headers; and no inline executable {@code <script>} appears
 * outside the documented exception list. The helper is wired into the existing MockMvc integration
 * tests, not into a parallel suite, so a structural regression fails the ordinary module build.
 *
 * <p>Bodies are decoded as UTF-8 explicitly — the templates declare {@code <meta charset="utf-8">}
 * while the content type carries no charset parameter, so the mock response's default {@code
 * getContentAsString()} would decode them as ISO-8859-1 and mojibake every non-ASCII translation
 * (the pattern features 074/078 introduced).
 *
 * <p>These are necessary but not sufficient conditions for WCAG conformance: browser-based axe-core
 * checks are a documented follow-up feature (ADR 0117, decision 1), and the traceability matrix
 * stays "not assessed" until then.
 */
public final class HtmlStructureAsserts {

  private HtmlStructureAsserts() {}

  /** The conservative BCP-47 shape of a well-formed language tag (mirrors LanguageNegotiator). */
  private static final Pattern WELL_FORMED_TAG =
      Pattern.compile("[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*");

  /** The fragment id the skip link of every page targets. */
  public static final String SKIP_LINK_TARGET = "main-content";

  /**
   * The documented exception list of inline executable {@code <script>} blocks (ADR 0117, decision
   * 6; AC-4.3): the interactive map island of {@code description.html} (feature 053). That is a
   * known NFR-UI-03 violation whose extraction to an external file is a scheduled follow-up
   * feature; the guard lets exactly this through — recognised by a distinctive marker of its
   * content — and fails if a <em>new</em> inline executable script appears on any checked page. The
   * inert JSON-LD and JSON data islands ({@code type="application/ld+json"} / {@code
   * type="application/json"}) are not executable and are never flagged.
   *
   * <p>Feature 096 phase 1 (ADR 0124, decision 7; spec 096 AC-3.3) shrank this list: the {@code
   * editor.html} Comunica wiring moved into the external, pinned island script and its {@code
   * 'unsafe-inline'} CSP deviation left the policy, so its entry was removed in the same feature.
   * The map island of {@code description.html} stays that follow-up feature's own scope.
   */
  private static final List<String> DOCUMENTED_INLINE_SCRIPT_EXCEPTIONS =
      List.of("getElementById('map-geojson')"); // description.html map island (feature 053)

  /** Parses the response body of a mock result as UTF-8 HTML. */
  public static Document parse(MvcResult result) {
    String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    return Jsoup.parse(body);
  }

  /**
   * AC-4.1 / story 1: the {@code <html lang>} attribute is present, well-formed and equal to the
   * {@code Content-Language} header — the page declares the language it renders in (WCAG 3.1.1).
   */
  public static void assertLanguageDeclaration(MvcResult result) {
    Document document = parse(result);
    Element html = document.selectFirst("html");
    assertThat(html).as("an <html> element is present").isNotNull();
    String lang = html.attr("lang");
    assertThat(lang).as("<html lang> is present").isNotBlank();
    assertThat(WELL_FORMED_TAG.matcher(lang).matches())
        .as("<html lang>%s</html> is a well-formed language tag", lang)
        .isTrue();
    String contentLanguage = result.getResponse().getHeader("Content-Language");
    assertThat(contentLanguage)
        .as("the HTML response carries a Content-Language header (ADR 0039)")
        .isNotBlank();
    assertThat(lang.equalsIgnoreCase(contentLanguage))
        .as("<html lang>%s</html> equals Content-Language %s", lang, contentLanguage)
        .isTrue();
  }

  /**
   * AC-4.1 / story 2: a skip link is the first focusable element of the body, and its fragment
   * target exists (WCAG 2.4.1). Focusable elements are {@code <a href>}, {@code <button>}, {@code
   * <input>}, {@code <select>}, {@code <textarea>} and any element with a {@code tabindex}.
   */
  public static void assertSkipLink(MvcResult result) {
    Document document = parse(result);
    Element body = document.selectFirst("body");
    assertThat(body).as("a <body> element is present").isNotNull();
    Element firstFocusable = null;
    for (Element element : body.getAllElements()) {
      if (isFocusable(element)) {
        firstFocusable = element;
        break;
      }
    }
    assertThat(firstFocusable).as("the body has a focusable element").isNotNull();
    assertThat(firstFocusable.tagName()).as("the first focusable element is an <a>").isEqualTo("a");
    assertThat(firstFocusable.hasClass("skip-link"))
        .as("the first focusable element is the skip link")
        .isTrue();
    String href = firstFocusable.attr("href");
    assertThat(href).as("the skip link targets a fragment").startsWith("#");
    String targetId = href.substring(1);
    assertThat(document.getElementById(targetId))
        .as("the skip link fragment target #%s exists", targetId)
        .isNotNull();
  }

  /** AC-4.1 / story 3: every {@code <nav>} landmark has a non-blank accessible name. */
  public static void assertNamedLandmarks(MvcResult result) {
    Document document = parse(result);
    Elements navs = document.select("nav");
    for (Element nav : navs) {
      String ariaLabel = nav.attr("aria-label");
      String ariaLabelledBy = nav.attr("aria-labelledby");
      boolean named =
          !ariaLabel.isBlank()
              || (!ariaLabelledBy.isBlank() && document.getElementById(ariaLabelledBy) != null);
      assertThat(named)
          .as("every <nav> landmark carries an accessible name (aria-label or aria-labelledby)")
          .isTrue();
    }
  }

  /**
   * AC-4.1 / story 3: every property table — a table whose rows carry row-header {@code <th>} cells
   * in the {@code <tbody>} — carries a {@code <caption>} and each of those row headers carries
   * {@code scope="row"} (WCAG 1.3.1). Tables with only column headers (the SPARQL results table,
   * the editor's results table) are out of scope for phase 1; the rule targets the property tables
   * of the description templates named in AC-3.1.
   */
  public static void assertTableStructure(MvcResult result) {
    Document document = parse(result);
    for (Element table : document.select("table")) {
      Elements rowHeaders = table.select("tbody th");
      if (rowHeaders.isEmpty()) {
        continue; // no row headers: not a property table
      }
      assertThat(table.selectFirst("caption"))
          .as("a property table carries a <caption>")
          .isNotNull();
      for (Element header : rowHeaders) {
        assertThat(header.attr("scope"))
            .as("a property-table row header carries scope=\"row\"")
            .isEqualTo("row");
      }
    }
  }

  /**
   * AC-4.1 / AC-4.3: no inline executable {@code <script>} block appears outside the documented
   * exception list. A script is inline when it carries no {@code src}; it is executable when it has
   * no {@code type} or a JavaScript/{@code module} type — the JSON-LD and JSON data islands are
   * inert and skipped.
   */
  public static void assertNoNewInlineScripts(MvcResult result) {
    Document document = parse(result);
    List<String> violations = new ArrayList<>();
    for (Element script : document.select("script")) {
      if (!script.attr("src").isBlank() || !isExecutable(script)) {
        continue; // external or inert data island
      }
      String content = script.data();
      boolean documented = DOCUMENTED_INLINE_SCRIPT_EXCEPTIONS.stream().anyMatch(content::contains);
      if (!documented) {
        violations.add(content.length() > 80 ? content.substring(0, 80) + "…" : content);
      }
    }
    assertThat(violations)
        .as("no inline executable <script> outside the documented exception list (NFR-UI-03)")
        .isEmpty();
  }

  /**
   * Feature 098 (ADR 0126): every data-entry form control — an {@code <input>} that is not hidden
   * or a button, a {@code <select>} or a {@code <textarea>} — has an associated label (WCAG 1.3.1 /
   * 3.3.2): an explicit {@code <label for="…">} matching the control's id, an {@code aria-label},
   * an {@code aria-labelledby} pointing at an existing element, or an implicit wrapping {@code
   * <label>}. Hidden inputs and buttons are skipped: they are not perceivable data-entry controls
   * (a submit button's text content is its accessible name).
   */
  public static void assertFormLabels(MvcResult result) {
    Document document = parse(result);
    List<String> unlabelled = new ArrayList<>();
    for (Element control : document.select("input, select, textarea")) {
      if (control.tagName().equals("input")) {
        String type = control.attr("type").trim().toLowerCase();
        if (type.equals("hidden") || type.equals("submit") || type.equals("button")) {
          continue;
        }
      }
      if (!hasAssociatedLabel(document, control)) {
        unlabelled.add(
            control.tagName() + "#" + control.attr("id") + "[name=" + control.attr("name") + "]");
      }
    }
    assertThat(unlabelled)
        .as("every form control has an associated label (WCAG 1.3.1/3.3.2)")
        .isEmpty();
  }

  /** Whether a form control has an associated label, by any of the four accepted mechanisms. */
  private static boolean hasAssociatedLabel(Document document, Element control) {
    if (!control.attr("aria-label").isBlank()) {
      return true;
    }
    String labelledBy = control.attr("aria-labelledby");
    if (!labelledBy.isBlank() && document.getElementById(labelledBy) != null) {
      return true;
    }
    String id = control.attr("id");
    if (!id.isBlank()) {
      for (Element label : document.select("label")) {
        if (label.attr("for").equals(id)) {
          return true;
        }
      }
    }
    return control.parents().stream().anyMatch(parent -> parent.tagName().equals("label"));
  }

  /**
   * The rules that apply to every HTML page: the language declaration, the skip link, the landmark
   * names and the inline-script guard. Wire this into an existing MockMvc test that renders an HTML
   * page; add {@link #assertTableStructure} on the description pages.
   */
  public static void assertAccessiblePage(MvcResult result) {
    assertLanguageDeclaration(result);
    assertSkipLink(result);
    assertNamedLandmarks(result);
    assertNoNewInlineScripts(result);
  }

  /** Whether an element is focusable (a keyboard tab stop). */
  private static boolean isFocusable(Element element) {
    String tag = element.tagName();
    if (element.hasAttr("tabindex")) {
      return true;
    }
    return switch (tag) {
      case "a", "area" -> element.hasAttr("href");
      case "button", "input", "select", "textarea" -> true;
      default -> false;
    };
  }

  /** Whether a {@code <script>} element is executable (as opposed to an inert data island). */
  private static boolean isExecutable(Element script) {
    String type = script.attr("type").trim().toLowerCase();
    if (type.isEmpty() || type.equals("module")) {
      return true;
    }
    return type.endsWith("javascript") || type.endsWith("ecmascript");
  }
}
