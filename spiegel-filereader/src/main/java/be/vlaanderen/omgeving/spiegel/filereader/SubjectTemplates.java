package be.vlaanderen.omgeving.spiegel.filereader;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The subject-template mechanism both mirror repositories duplicated (feature 086, ADR 0114): the
 * {@code {placeholder}} pattern, the enumeration of a template's placeholders for validation, and
 * the rendering skeleton that replaces every placeholder by a value, quoting the replacement so
 * characters like {@code $} and {@code \} stay literal.
 *
 * <p>What a placeholder means stays the adapter's policy: the CSV adapter resolves a placeholder
 * against a row's column names and renders an absent cell as the empty string, the JSON adapter
 * resolves it as a JSONPointer against a record and refuses a container value. Both policies plug
 * into {@link #render(String, Function)} as the value function.
 */
public final class SubjectTemplates {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  private SubjectTemplates() {}

  /**
   * The placeholder names of a template, in order of appearance, without the braces.
   *
   * @param template the subject template, e.g. {@code https://example.org/id/{code}}
   * @return the placeholder names; empty when the template holds none
   */
  public static List<String> placeholders(String template) {
    List<String> names = new ArrayList<>();
    Matcher matcher = PLACEHOLDER.matcher(template);
    while (matcher.find()) {
      names.add(matcher.group(1));
    }
    return names;
  }

  /**
   * Renders a template: every {@code {placeholder}} is replaced by {@code valueAt} applied to its
   * name, quoted so the replacement stays literal, and the rest of the template is kept as-is.
   *
   * @param template the subject template
   * @param valueAt the value of a placeholder name; must not return {@code null} (an absent value
   *     is the adapter's policy to render, e.g. as the empty string)
   * @return the rendered subject IRI
   */
  public static String render(String template, Function<String, String> valueAt) {
    Matcher matcher = PLACEHOLDER.matcher(template);
    StringBuilder subject = new StringBuilder();
    while (matcher.find()) {
      matcher.appendReplacement(subject, Matcher.quoteReplacement(valueAt.apply(matcher.group(1))));
    }
    matcher.appendTail(subject);
    return subject.toString();
  }
}
