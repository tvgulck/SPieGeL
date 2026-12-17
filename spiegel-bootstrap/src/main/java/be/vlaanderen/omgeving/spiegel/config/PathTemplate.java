package be.vlaanderen.omgeving.spiegel.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A parsed URI template path, such as {@code /doc/emissie/{id:[0-9]+}}.
 *
 * <p>A segment is a literal, a single-segment variable {@code {name}} or {@code {name:pattern}}, or
 * a multi-segment variable {@code {*name}} that must come last (ADR 0031, decision 9).
 */
public record PathTemplate(List<Segment> segments) {

  /** One segment of a path template. */
  public sealed interface Segment {
    /** A literal segment, matched as sent. */
    record Literal(String value) implements Segment {}

    /**
     * A variable segment {@code {name}} or {@code {name:pattern}}.
     *
     * @param name the variable's name
     * @param pattern the optional regex the decoded value must match; {@code null} matches any
     *     single segment
     * @param multi whether this is a multi-segment variable {@code {*name}}
     */
    record Variable(String name, String pattern, boolean multi) implements Segment {}
  }

  /**
   * Parses a path template into segments.
   *
   * @param path the template, starting with {@code /}
   * @return the parsed template
   * @throws IllegalArgumentException when the template is malformed
   */
  public static PathTemplate parse(String path) {
    if (path == null || path.isBlank()) {
      throw new IllegalArgumentException("path template is empty");
    }
    if (!path.startsWith("/")) {
      throw new IllegalArgumentException("path template must start with '/': " + path);
    }
    List<Segment> segments = new ArrayList<>();
    for (String part : path.substring(1).split("/", -1)) {
      segments.add(parseSegment(part, path));
    }
    for (int i = 0; i < segments.size(); i++) {
      if (segments.get(i) instanceof Segment.Variable v && v.multi() && i != segments.size() - 1) {
        throw new IllegalArgumentException(
            "a multi-segment variable must come last in path template: " + path);
      }
    }
    return new PathTemplate(List.copyOf(segments));
  }

  private static Segment parseSegment(String part, String path) {
    if (part.startsWith("{") && part.endsWith("}")) {
      String inner = part.substring(1, part.length() - 1);
      boolean multi = inner.startsWith("*");
      if (multi) {
        inner = inner.substring(1);
      }
      int colon = inner.indexOf(':');
      String name = colon < 0 ? inner : inner.substring(0, colon);
      String pattern = colon < 0 ? null : inner.substring(colon + 1);
      if (name.isBlank()) {
        throw new IllegalArgumentException("variable without a name in path template: " + path);
      }
      if (pattern != null) {
        try {
          Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
          throw new IllegalArgumentException(
              "pattern of variable {" + name + "} does not compile in path template " + path, e);
        }
      }
      return new Segment.Variable(name, pattern, multi);
    }
    if (part.contains("{") || part.contains("}")) {
      throw new IllegalArgumentException("malformed variable in path template: " + path);
    }
    return new Segment.Literal(part);
  }

  /** Returns the names of the template's variables, in order of appearance. */
  public Set<String> variableNames() {
    Set<String> names = new TreeSet<>();
    for (Segment segment : segments) {
      if (segment instanceof Segment.Variable v) {
        names.add(v.name());
      }
    }
    return names;
  }

  /**
   * Tells whether two templates can match the same path with equal precedence: the same number of
   * segments, the same number of variables, and each pair of segments either equal literals or at
   * least one variable. Used for the start-up check of AC-5.6.
   */
  public static boolean canMatchSamePathWithEqualPrecedence(PathTemplate a, PathTemplate b) {
    if (a.segments.size() != b.segments.size()) {
      return false;
    }
    long varsA = a.segments.stream().filter(s -> s instanceof Segment.Variable).count();
    long varsB = b.segments.stream().filter(s -> s instanceof Segment.Variable).count();
    if (varsA != varsB) {
      return false;
    }
    for (int i = 0; i < a.segments.size(); i++) {
      Segment sa = a.segments.get(i);
      Segment sb = b.segments.get(i);
      boolean compatible =
          (sa instanceof Segment.Variable || sb instanceof Segment.Variable) || sa.equals(sb);
      if (!compatible) {
        return false;
      }
    }
    return true;
  }
}
