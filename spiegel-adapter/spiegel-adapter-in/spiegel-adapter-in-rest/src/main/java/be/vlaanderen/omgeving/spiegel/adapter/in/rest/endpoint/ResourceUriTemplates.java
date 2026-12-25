package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidResourceUriException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.springframework.http.server.PathContainer;
import org.springframework.util.StringUtils;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * The URI template arithmetic of the endpoint kinds that resolve a resource URI from their path
 * variables (ADR 0031, decision 11): the {@code document} endpoint (feature 002) and the {@code
 * collection} endpoint (feature 022, FR-HTML-05) are both configured with a path template and a
 * resource template, fill the latter with the path variables and the tenant's base, and map a moved
 * resource's new URI back to a document URL of the same endpoint (FR-URI-08).
 *
 * <p>Feature 087 security review follow-up (raw fill, narrowed scope): a request whose endpoint
 * path template proves — per piece, by Spring's own parser and matcher against the ACTUAL raw
 * request pieces plus the independent structural checks documented in {@link #rawPathVariables} —
 * to consist of literals and clear whole-segment, single-capture placeholders such as {@code
 * {concept}}, {@code {id}} or {@code {id:[0-9]+}} is filled with the path values as they appear in
 * the raw request target ({@link #fillResourceUriRaw}), so a decoded {@code ?} or {@code #} can
 * never reclassify path data as query or fragment and no percent-escape is spliced across a
 * value/template boundary. Every other shape — mixed segments such as {@code {a}-{b}}, catch-alls
 * such as {@code {*path}}, wildcards, templates without variables, templates Spring's own parser
 * rejects — is the approved residual and keeps the legacy decoded fill ({@link #fillResourceUri}),
 * byte-identical to the behaviour before this follow-up, dangerous values included. A raw path that
 * contradicts the authoritative decoded route match on an otherwise proven template is a
 * server-side wrapping or context-path misconfiguration and surfaces as a server error, never as a
 * client 400 and never as a silent decoded fallback.
 *
 * <p>Since the follow-up of A5 of the feature 087 security review this class also parses the filled
 * resource URI and the request URI, attributing a parse failure to its cause: the filled URI mixes
 * the trusted configuration (the resource template and the tenant's base, a parsed {@link URI})
 * with the client-controlled path values and request target. When the filled URI does not parse
 * while the trusted skeleton — the same template with the path variables replaced by a safe
 * placeholder — does, the client's values are necessarily the cause (the fill is a pure string
 * substitution) and the request is refused as a client error with {@link InvalidRequestException}
 * (the existing {@code 400} {@code invalid-request} problem), where it previously surfaced as an
 * untranslated {@link IllegalArgumentException} answered with a {@code 500}. When the skeleton
 * itself does not parse, the template or the base is misconfigured — a server error — and the
 * original exception propagates, so no {@code IllegalArgumentException} is blanket-mapped to a
 * client error.
 */
final class ResourceUriTemplates {

  private ResourceUriTemplates() {}

  /**
   * The detail of the {@code 400} when a client-controlled value makes the URI unparseable:
   * generic, so the client's raw value stays out of the response.
   */
  private static final String INVALID_URI_DETAIL =
      "The request path contains a character that is not valid in a URI.";

  /**
   * The placeholder a path variable is replaced with in the trusted skeleton: a single unreserved
   * character, valid in every position of a URI template.
   */
  private static final String PLACEHOLDER = "x";

  /** The token of a URI template: {@code {name}}, {@code {base}} included. */
  private static final Pattern TEMPLATE_TOKEN = Pattern.compile("\\{([^}]+)\\}");

  /** Path-container options with decoding enabled: Spring's own route-match segment semantics. */
  private static final PathContainer.Options DECODED_SEGMENTS =
      PathContainer.Options.create('/', true);

  /**
   * The outcome of proving the raw alignment of a request against an endpoint path template
   * (feature 087 security review follow-up, raw fill, narrowed scope). The proof combines Spring's
   * own per-piece mini match on the ACTUAL request pieces — variable count, exposed variable name,
   * captured value — with independent outer-structure, static-wildcard and Java-regex checks and a
   * full-piece span comparison. No candidate values are ever tried and no global name-set
   * comparison is made; the independent checks are hand-written predicates, not a balanced-capture
   * parser — see {@link #rawPathVariables} for the exact proof and its limits (review turns 6-8).
   */
  sealed interface RawAlignment {

    /**
     * Every piece proven by Spring's own parser and matcher to be a literal or one whole-segment
     * single capture, with every capture's decoded value confirmed against the authoritative
     * decoded route match. {@code variables} holds the original raw pieces verbatim, with the
     * matrix suffix cut exactly like the route capture cuts it.
     */
    record Proven(Map<String, String> variables) implements RawAlignment {}

    /**
     * At least one piece proved cross-segment, mixed, multi-capture or wildcard structure, or
     * Spring's own parser rejects the template or a piece, or there is no capture to fill raw. The
     * approved residual: the legacy decoded fill answers, byte-identical to the behaviour before
     * the follow-up, dangerous values included, with no new refusal class.
     */
    record Complex() implements RawAlignment {}

    /**
     * The raw request path contradicts the authoritative decoded route match on an otherwise proven
     * simple template: a required variable missing from the map, a decoded value contradicting the
     * map, a piece that does not match or decode, or a piece count the template cannot match.
     * Server-side request wrapping or context-path misconfiguration, not a client error — the
     * caller answers it as a server error, never as a client 400 and never with a silent fallback
     * to the decoded values.
     */
    record Contradiction() implements RawAlignment {}
  }

  /** The parsed pieces of an endpoint path template, cached by template string. */
  private record ParsedTemplate(String[] pieces, PathPattern[] piecePatterns, PathPattern full) {}

  /** The parsed endpoint path templates, cached by template string. */
  private static final ConcurrentHashMap<String, ParsedTemplate> PARSED_TEMPLATES =
      new ConcurrentHashMap<>();

  /**
   * The parsed endpoint path template: the pieces split on {@code /} with empty pieces preserved,
   * one mini pattern {@code "/"+piece} per piece, and the full pattern. A {@code null} full pattern
   * means Spring's own parser rejects the template — no route can exist for it, so the legacy fill
   * answers; a {@code null} piece pattern means Spring rejects that piece. Always parsed with
   * {@link PathPatternParser#defaultInstance}; see {@link #rawPathVariables} for the parser-
   * congruence limit for custom deployments.
   */
  private static ParsedTemplate parsedTemplate(String template) {
    return PARSED_TEMPLATES.computeIfAbsent(template, ResourceUriTemplates::parseTemplate);
  }

  private static ParsedTemplate parseTemplate(String template) {
    PathPattern full;
    try {
      full = PathPatternParser.defaultInstance.parse(template);
    } catch (RuntimeException exception) {
      full = null;
    }
    String[] pieces = template.split("/", -1);
    PathPattern[] patterns = new PathPattern[pieces.length];
    for (int i = 0; i < pieces.length; i++) {
      try {
        patterns[i] = PathPatternParser.defaultInstance.parse("/" + pieces[i]);
      } catch (RuntimeException exception) {
        patterns[i] = null;
      }
    }
    return new ParsedTemplate(pieces, patterns, full);
  }

  /**
   * Spring's own full-pattern match of the raw request path, or {@code null} when the path does not
   * match the template or does not parse.
   */
  private static PathPattern.PathMatchInfo fullMatch(PathPattern full, String rawPath) {
    try {
      return full.matchAndExtract(PathContainer.parsePath(rawPath, DECODED_SEGMENTS));
    } catch (RuntimeException exception) {
      return null;
    }
  }

  /** The index of the first unescaped {@code :} of a capture body, or -1 when there is none. */
  private static int captureColon(String body) {
    for (int i = 0; i < body.length(); i++) {
      char c = body.charAt(i);
      if (c == '\\') {
        i++;
      } else if (c == ':') {
        return i;
      }
    }
    return -1;
  }

  /** The variable name of a capture body: the text before the first unescaped {@code :}. */
  private static String captureName(String body) {
    int colon = captureColon(body);
    return colon < 0 ? body : body.substring(0, colon);
  }

  /**
   * The index of the brace closing the capture opened at {@code open}, or -1 when there is none.
   * Brace-aware (quantified regexes such as {@code {id:.{1,10}}} nest) and escape-aware (an escaped
   * brace inside a constraint regex never closes the capture). Used only by the trusted-skeleton
   * substitution below — never for raw-fill eligibility, which Spring's own parser and matcher
   * prove from the actual request pieces (review turn 6).
   */
  private static int captureEnd(String piece, int open) {
    int depth = 0;
    for (int i = open; i < piece.length(); i++) {
      char c = piece.charAt(i);
      if (c == '\\') {
        i++;
      } else if (c == '{') {
        depth++;
      } else if (c == '}' && --depth == 0) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Substitutes every capture span of a template using the shared brace-aware scanner: the text
   * before each capture is copied verbatim and each capture span — nested braces and escaped braces
   * included — is replaced by {@code replacement.apply(name)}. An unbalanced capture is left
   * verbatim, as the previous regex substitution left it. Used only to build the trusted
   * document-URI skeleton (parse-failure attribution, review H3), never for raw-fill eligibility.
   */
  private static String substituteCaptures(String template, Function<String, String> replacement) {
    StringBuilder out = new StringBuilder();
    int last = 0;
    int i = 0;
    while (i < template.length()) {
      char c = template.charAt(i);
      if (c == '\\' && i + 1 < template.length()) {
        i += 2;
        continue;
      }
      if (c != '{') {
        i++;
        continue;
      }
      int end = captureEnd(template, i);
      if (end < 0) {
        i++;
        continue;
      }
      out.append(template, last, i);
      out.append(replacement.apply(captureName(template.substring(i + 1, end))));
      i = end + 1;
      last = i;
    }
    return out.append(template, last, template.length()).toString();
  }

  /**
   * The raw alignment of a request against an endpoint path template, proved by Spring itself from
   * the ACTUAL request pieces plus independent outer-structure checks (feature 087 security review
   * follow-up, raw fill, narrowed scope; review turns 6-7). The decoded route match is
   * authoritative — the request reached the handler, so Spring matched the lookup path against the
   * endpoint's path template and put the decoded, matrix-stripped captures in {@code
   * decodedVariables}. The template and the raw request path are split on {@code /} with empty
   * pieces preserved, and each template piece is proved against the actual raw request piece at the
   * same position with Spring's own parser and matcher: the mini pattern {@code "/"+piece} is
   * matched against the raw piece in a decoding path container — exactly the segment semantics of
   * the route match. No constraint regex is ever matched against raw text by this class, and no
   * candidate value is ever tried.
   *
   * <p><b>Independent structural checks (review turns 7-8) — what they are and what they are
   * not.</b> Decoded equality and span alone are not sufficient — a self-spelling raw piece such
   * as {@code a*} would otherwise pass the literal relationship of a wildcard template piece.
   * The actual checks, all hand-written predicates rather than a balanced-capture parser: a piece
   * containing braces that fails the {@code startsWith("{")/endsWith("}")} predicate is a mixed
   * form — complex, legacy; a zero-variable piece containing any static {@code ?}, {@code *} or
   * {@code \} proves wildcard semantics — complex, legacy; a one-variable piece must pass that
   * outer-brace predicate, its inner name (read with the hand-written escape-aware colon scan
   * {@link #captureColon}) must agree with the variable name Spring's own mini match exposes, and
   * its inner pattern must compile as a Java regex — otherwise complex, legacy. The predicate
   * alone is NOT a balanced-capture proof (it would accept {@code {id}*}), and the colon scan and
   * regex compilation are hand-written checks; the load-bearing Spring-native evidence is the
   * per-piece variable count, the name agreement with Spring's exposed name, and the full-piece
   * span. Limits, probed rather than assumed: Spring's own parser rejects {@code {id}*{} and
   * similar unbalanced forms before the predicate matters (review turn 8 probe), constrained
   * adjacent captures such as {@code {id:[0-9]+}{x:[a-z]+}} route but expose two variables and
   * prove complex, and no request-backed bypass was found in the probed batteries (review turn 7
   * and turn 8 probes) — approved regex bodies ({@code .*}, {@code \d+}, {@code [?]}, {@code %},
   * alternation, anchors, empty alternatives, quantified and nested braces, character classes,
   * escaped braces) all pass, while {@code {id}*}, {@code *{id}}, {@code {id}?}, {@code
   * {id}suffix}, {@code x{id}}, {@code {a}-{b}}, {@code {id}{x}} and {@code {*path}} are
   * rejected — including zero-width cases where {@code *} matches empty and the capture span
   * appears whole ({@code {id}*} against raw {@code %3F}), which the span check alone would
   * miss.
   *
   * <p>A piece whose mini match exposes zero variables must additionally satisfy the literal
   * relationship: the piece's decoded content ({@link #valueToMatch}) must equal the template text
   * as written — the static-as-written comparison the live probes established (Spring 7.0.11, real
   * routed requests): a template static written percent-encoded, such as {@code /doc%25/{id}},
   * routes only the request whose decoded piece equals the raw static text ({@code /doc%2525/42});
   * a matrix-bearing static such as {@code /doc;x=1/{id}} routes via an encoded semicolon ({@code
   * /doc%3Bx=1/42}); of the probed forms against {@code /%64oc/{id}}, {@code /doc/42} and {@code
   * /%64oc/42} answer 404 while the double-encoded {@code /%2564oc/42} routes.
   *
   * <p>A piece whose mini match exposes exactly one variable must span the whole piece: the
   * captured decoded value must equal the piece's entire decoded content. That is what separates a
   * whole-segment single capture from a mixed piece such as {@code {id}suffix} and from a catch-all
   * such as {@code {*path}}, whose capture carries a leading {@code /}. A variable named {@code
   * base} collides with the reserved {@code {base}} token of the resource template and keeps the
   * legacy fill (review H2). Two or more variables prove a mixed or multi-capture piece — complex,
   * legacy. The raw capture is the original raw piece verbatim with the matrix suffix cut at the
   * raw {@code ;} exactly like the route capture cuts it; that it spans the capture is proved by
   * the decode chain — the raw piece decodes, with Spring's segment semantics, to exactly the
   * captured value, which the map check below confirms against the authoritative route match.
   *
   * <p>When the piece counts differ, only a difference of trailing empty pieces may continue, and
   * only when Spring's own full-pattern match of the raw path is non-null, agrees with every
   * per-piece capture, and every per-piece check passes; any other difference is a cross-segment
   * structure (a catch-all → complex, legacy) or a path the template cannot match at all
   * (contradiction). Probed on this stack: Spring 7 answers 404 for trailing-slash forms, so the
   * continuation path is defensive for deployments with optional trailing separators.
   *
   * <p>Only when every piece is proven does the authoritative map decide: a required variable
   * missing from the map, or a decoded value contradicting it, is a {@link Contradiction}
   * (server/wrapper misconfiguration, answered as a server error). Extra map entries are irrelevant
   * to the pieces actually present in the template and never change the raw fill (review B1).
   *
   * <p><b>Direct invocation contract (review turns 8-9, exact branches).</b> Direct non-request-
   * backed calls are outside the approved request-backed contract, and their answer varies by
   * where complexity is proven — there is no universal direct-call rule. The {@link Contradiction}
   * (server error) answer applies to <em>otherwise-proven simple</em> templates whose raw path
   * contradicts the authoritative route match, and to outer-braced pieces whose mini match is
   * null on a mismatched direct call (for example {@code /doc/{a}-{b}} with raw {@code /doc/42}:
   * the piece passes the outer-brace predicate, the mini match fails on the missing {@code -},
   * and the proof answers Contradiction). Early structure failures return {@link Complex} before
   * any mini match — brace-containing pieces failing the outer-brace predicate, pieces Spring's
   * parser rejects — so direct calls on those keep the legacy fill (for example {@code
   * /doc/{id}suffix} with raw {@code /doc/42} and map {@code id=?} answers the legacy {@code
   * .../id/?/tail}); pieces whose mini match succeeds but fail a later structural check (static
   * wildcard scan, literal relationship, name agreement, span, variable count, {@code base})
   * likewise return Complex and keep the legacy fill on direct calls. No-capture templates keep
   * the legacy map-driven fill even with extra map entries and a non-empty matching request URI,
   * and direct invocation with an empty request URI keeps the legacy fill via the resolver's
   * documented residual, which cannot affect request processing because a routed request always
   * carries a non-empty request URI. Request-backed calls are unaffected by these branches: the
   * route match guarantees the mini match succeeds, so complex templates prove Complex and simple
   * templates prove Proven, with Contradiction only on a genuine wrapper or context mismatch.
   *
   * <p><b>Deliberate deviation from the review turn 6 letter, with probe evidence.</b> The review
   * asked for a second mini match of each piece against a raw (non-decoding) container and against
   * the decoded piece. Probed on this stack, a raw-container match fails for every constrained
   * capture whose regex cannot match encoded text ({@code {id:[?]}} against {@code %3F}, {@code
   * {id:%}} against {@code %25}, {@code {id:\d+}} against {@code %34%32}, alternation, empty
   * alternatives, restrictive classes) and for every percent-encoded literal ({@code doc} against
   * {@code %64oc}, {@code %64oc} against {@code %2564oc}, {@code doc%25} against {@code doc%2525},
   * {@code doc;x=1} against {@code doc%3Bx=1}) — all live routed shapes that must raw-fill — and a
   * decoded-piece match fails whenever the decoded piece contains a {@code /} from an encoded
   * solidus, because the container splits it into two segments. Requiring either would reopen the
   * decoded ?/#/% behaviour for exactly the shapes this follow-up exists to fix, so neither is
   * required; the single decoding-container match above is Spring's own routing semantics and
   * proves the structure, and the independent outer-structure, span, literal and map checks
   * complete the proof. Spring 7's public {@link PathContainer.Element} exposes no decoded segment
   * value, so the decoded content is computed by {@link #valueToMatch}, which was
   * differential-validated against Spring's segment semantics on a 19-sample battery.
   *
   * <p><b>Deployment limits (review turn 8, for ADR/spec evidence).</b> This class always parses
   * with {@link PathPatternParser#defaultInstance}; the shipped {@code WebConfig} configures no
   * custom path-match parser (verified in the repository), so the proof is congruent with routing
   * for the default shipped configuration. A custom deployment that installs a different
   * path-match parser — for example one with optional trailing separators — is NOT covered: the
   * proof would need the same parser injected, or separate congruence tests; the trailing-empty
   * continuation path above exists for that case but is unproven end-to-end (probed: Spring 7
   * default answers 404 for trailing-slash forms). Retained residual limits, none of which is a
   * proven request-backed bypass: interior duplicate separators are aligned by position and
   * decoded content with mismatches answering {@link Contradiction} (pinned only by the listed
   * tests, not exhaustively probed); matrix-only empty segments align through {@link
   * #valueToMatch}; empty-capture regexes such as {@code {id:}} are rejected by Spring's own
   * parser; the {@link #valueToMatch} differential is a 19-sample battery, not exhaustive;
   * reachability through request wrappers, firewalls, connectors, Tomcat encoded-solidus or
   * reverse-solidus overrides, and the security-auto-configured shipped filter chain is not
   * measured — those are deployment-specific mitigations, not the fix, and the handler-seam tests
   * make no claim about them.
   */
  static RawAlignment rawPathVariables(
      String template, String rawPath, Map<String, String> decodedVariables) {
    if (template == null || rawPath == null || decodedVariables == null) {
      return new RawAlignment.Complex();
    }
    ParsedTemplate parsed = parsedTemplate(template);
    if (parsed.full() == null) {
      // Spring's own parser rejects the template: no route can exist for it, legacy answers.
      return new RawAlignment.Complex();
    }
    String[] rawPieces = rawPath.split("/", -1);
    int alignLength = parsed.pieces().length;
    PathPattern.PathMatchInfo fullMatchInfo = null;
    if (rawPieces.length != alignLength) {
      // Only a difference of trailing empty pieces may continue, and only when Spring's own full
      // match and every per-piece check agree; any other difference is a cross-segment structure
      // (complex, legacy) or a path the template cannot match at all (contradiction).
      int common = Math.min(rawPieces.length, alignLength);
      String[] longer = rawPieces.length > alignLength ? rawPieces : parsed.pieces();
      boolean trailingOnly = true;
      for (int i = common; i < longer.length; i++) {
        if (!longer[i].isEmpty()) {
          trailingOnly = false;
          break;
        }
      }
      fullMatchInfo = fullMatch(parsed.full(), rawPath);
      if (!trailingOnly) {
        return fullMatchInfo != null
            ? new RawAlignment.Complex()
            : new RawAlignment.Contradiction();
      }
      if (fullMatchInfo == null) {
        // Trailing empty pieces only, but Spring's own full match does not agree: the raw path
        // contradicts the authoritative route match (probed on this stack: Spring 7 answers 404
        // for trailing-slash forms, so a reached handler means a wrapper mismatch).
        return new RawAlignment.Contradiction();
      }
      alignLength = common;
    }
    Map<String, String> raw = new LinkedHashMap<>();
    Map<String, String> decodedValues = new LinkedHashMap<>();
    for (int i = 0; i < alignLength; i++) {
      String piece = parsed.pieces()[i];
      PathPattern pattern = parsed.piecePatterns()[i];
      if (pattern == null) {
        // Spring's own parser rejects the piece: no route can exist for it, legacy answers.
        return new RawAlignment.Complex();
      }
      // Independent outer-structure check (review turns 7-9): a piece containing braces that
      // fails the startsWith("{")/endsWith("}") predicate is a mixed form — complex, legacy —
      // regardless of what the request piece looks like. The predicate is only a predicate, not
      // a balanced-capture proof; the load-bearing evidence remains Spring's own variable count,
      // name agreement and full-piece span (see the rawPathVariables javadoc).
      boolean outerBraced = piece.length() >= 2 && piece.startsWith("{") && piece.endsWith("}");
      if ((piece.contains("{") || piece.contains("}")) && !outerBraced) {
        return new RawAlignment.Complex();
      }
      String rawPiece = rawPieces[i];
      PathPattern.PathMatchInfo info;
      String decoded;
      try {
        info = pattern.matchAndExtract(PathContainer.parsePath("/" + rawPiece, DECODED_SEGMENTS));
        decoded = valueToMatch(rawPiece);
      } catch (RuntimeException exception) {
        // A piece that does not decode contradicts the matched route segment.
        return new RawAlignment.Contradiction();
      }
      if (info == null) {
        // The raw piece does not match its template piece under Spring's own semantics, although
        // the route match succeeded: the raw path contradicts the authoritative route match.
        return new RawAlignment.Contradiction();
      }
      Map<String, String> variables = info.getUriVariables();
      if (variables.isEmpty()) {
        if (outerBraced) {
          // Defensive: Spring never parses an outer-braced piece as literal text.
          return new RawAlignment.Complex();
        }
        // Independent static-wildcard check (review turn 7 B1): any ?, * or \ in the template
        // piece proves wildcard semantics — decoded equality is not enough, because a
        // self-spelling raw piece such as a* would otherwise pass the literal relationship.
        if (piece.indexOf('?') >= 0 || piece.indexOf('*') >= 0 || piece.indexOf('\\') >= 0) {
          return new RawAlignment.Complex();
        }
        if (!decoded.equals(piece)) {
          // The mini match succeeded although the decoded content differs from the static text
          // as written — complex, legacy.
          return new RawAlignment.Complex();
        }
      } else if (variables.size() == 1) {
        Map.Entry<String, String> capture = variables.entrySet().iterator().next();
        // Independent outer-structure check (review turns 7-9): the outer-brace predicate only
        // gates candidacy — it is not a balanced-capture proof. The load-bearing evidence is
        // Spring's own mini match: exactly one variable whose exposed name agrees with the inner
        // name read here and whose captured value spans the whole piece; the inner pattern must
        // also compile as a Java regex. Approved regex bodies — operators, character classes,
        // alternation, anchors, quantified and nested braces, escaped braces — all pass.
        if (!outerBraced) {
          return new RawAlignment.Complex();
        }
        String inner = piece.substring(1, piece.length() - 1);
        int colon = captureColon(inner);
        String outerName = colon < 0 ? inner : inner.substring(0, colon);
        if (colon >= 0) {
          try {
            Pattern.compile(inner.substring(colon + 1));
          } catch (PatternSyntaxException exception) {
            return new RawAlignment.Complex();
          }
        }
        if (!capture.getKey().equals(outerName)) {
          // Spring's own match exposes a different structure than the outer braces suggest (a
          // catch-all such as {*path} exposes path, not *path) — complex, legacy.
          return new RawAlignment.Complex();
        }
        if (capture.getKey().equals("base")) {
          // Review H2 residual: a path variable named base collides with the reserved {base}
          // token of the resource template; the legacy fill lets the path variable win.
          return new RawAlignment.Complex();
        }
        if (!capture.getValue().equals(decoded)) {
          // The capture does not span the whole piece: a mixed piece such as {id}suffix or a
          // catch-all such as {*path} (whose capture carries a leading /) — complex, legacy.
          return new RawAlignment.Complex();
        }
        raw.put(capture.getKey(), withoutMatrix(rawPiece));
        decodedValues.put(capture.getKey(), capture.getValue());
      } else {
        // Two or more variables: a mixed or multi-capture piece — complex, legacy.
        return new RawAlignment.Complex();
      }
    }
    if (raw.isEmpty()) {
      // No capture to fill raw: the legacy fill answers. It is map-driven while the raw fill is
      // template-driven, and only the legacy fill preserves the pre-follow-up behaviour for a
      // map whose entries the template does not capture.
      return new RawAlignment.Complex();
    }
    for (Map.Entry<String, String> capture : decodedValues.entrySet()) {
      if (!capture.getValue().equals(decodedVariables.get(capture.getKey()))) {
        // A required variable missing from the authoritative map, or a decoded value
        // contradicting it: server/wrapper misconfiguration, never a silent decoded fallback.
        // Extra map entries are irrelevant and never reach this check (review B1).
        return new RawAlignment.Contradiction();
      }
    }
    if (fullMatchInfo != null && !fullMatchInfo.getUriVariables().equals(decodedValues)) {
      // The trailing-empty continuation requires Spring's own full match to agree with every
      // per-piece capture as well.
      return new RawAlignment.Contradiction();
    }
    return new RawAlignment.Proven(raw);
  }

  /**
   * The raw piece without its matrix suffix: the route match never includes matrix parameters in a
   * variable value, and it cuts them at the raw {@code ;} before decoding, so the raw capture is
   * cut at the same raw {@code ;}. Encoded semicolons ({@code %3B}) are data and survive.
   */
  private static String withoutMatrix(String piece) {
    int semicolon = piece.indexOf(';');
    return semicolon < 0 ? piece : piece.substring(0, semicolon);
  }

  /**
   * The decoded content of a raw request piece, with exactly the semantics of the route match's
   * segment comparison: the matrix suffix is cut at the raw {@code ;} first, then the remainder is
   * percent-decoded once as UTF-8 (a raw {@code +} is not a space, an encoded {@code %2F} decodes
   * inside its one segment). Differential-validated against Spring's own segment semantics on a
   * 19-sample battery (Spring 7's public {@link PathContainer.Element} exposes no decoded segment
   * value, so the semantics are mirrored here). Throws {@link IllegalArgumentException} when the
   * piece does not decode — the route match fails on such a request before the handler, so the
   * caller treats it as a contradiction with the authoritative route match.
   */
  private static String valueToMatch(String piece) {
    return StringUtils.uriDecode(withoutMatrix(piece), StandardCharsets.UTF_8);
  }

  /**
   * The legacy fill of the endpoint's resource URI template with the decoded path variables and the
   * tenant's base — the behaviour before the raw-fill follow-up, kept byte-identical for the
   * approved residual: every path template that is not an approved simple shape, and direct
   * invocation without a raw request target. The fill is iterative — each variable is replaced in
   * turn and the whole string is rescanned after every replacement, with {@code {base}} replaced
   * last — so a value that carries a literal {@code {base}} or another variable's token <em>is</em>
   * expanded, and the result depends on the iteration order of the value map. That is the
   * documented residual of the narrowed scope, dangerous values included; the approved simple
   * shapes are filled with {@link #fillResourceUriRaw} instead.
   */
  static String fillResourceUri(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> pathVariables) {
    String resource = endpoint.resource();
    for (Map.Entry<String, String> variable : pathVariables.entrySet()) {
      resource = resource.replace("{" + variable.getKey() + "}", variable.getValue());
    }
    return resource.replace("{base}", tenant.base().toString());
  }

  /**
   * Fills the endpoint's resource URI template with the raw path values and the tenant's base, in
   * ONE substitution pass over the tokens of the original template (feature 087 security review
   * follow-up, raw fill, approved simple shapes): each {@code {token}} is replaced by its value
   * exactly where it stands in the template, and a substituted value is never rescanned, so a raw
   * value that carries a literal {@code {base}} or another variable's token stays data and the
   * result does not depend on the iteration order of the value map. {@code {base}} is reserved for
   * the tenant's base. A token without a value keeps its braces, exactly as the legacy fill left
   * it, so the parse attribution of {@link #parseResourceUri} still indicts the configuration
   * rather than the client.
   *
   * <p>The values are the path values as they appear in the request target — still percent-encoded,
   * see {@link #rawPathVariables} — so a decoded {@code ?} or {@code #} can never reclassify path
   * data as query or fragment and no percent-escape is spliced across a value/template boundary.
   * <b>Compatibility impact, for the product documentation:</b> the filled resource URI keeps the
   * client's raw spelling in <em>all</em> cases, not only the structural ones — encoded unreserved
   * characters ({@code %41} stays {@code %41}, not {@code A}), UTF-8 percent-encoded octets ({@code
   * %C3%A9} stays encoded, not the raw character) and hex case ({@code %3f} versus {@code %3F}) all
   * survive, where the legacy decoded fill re-spelled them. The decoded identity of the resource is
   * unchanged, but the URI spelling — and with it the namespace/pad/localid split, the cache key
   * and any spelling-sensitive downstream comparison — follows the raw request target; the {@code
   * SpResource} variables keep the decoded values.
   */
  static String fillResourceUriRaw(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> rawVariables) {
    String template = endpoint.resource();
    StringBuilder filled = new StringBuilder();
    Matcher matcher = TEMPLATE_TOKEN.matcher(template);
    int last = 0;
    while (matcher.find()) {
      filled.append(template, last, matcher.start());
      String name = matcher.group(1);
      String value = name.equals("base") ? tenant.base().toString() : rawVariables.get(name);
      filled.append(value != null ? value : matcher.group());
      last = matcher.end();
    }
    return filled.append(template, last, template.length()).toString();
  }

  /**
   * Parses the filled resource URI of a document or collection endpoint, attributing a parse
   * failure (feature 087 security review, follow-up of A5): when the URI does not parse and the
   * trusted skeleton — the resource template with every path variable replaced by a safe
   * placeholder and {@code {base}} by the tenant's base — does parse, the client-controlled path
   * values are necessarily the cause, and the request is refused with {@link
   * InvalidRequestException} (the existing {@code 400} {@code invalid-request} problem) instead of
   * an untranslated {@link IllegalArgumentException} (500). When the skeleton itself does not
   * parse, the resource template or the base is misconfigured and the original exception propagates
   * as a server error.
   */
  static URI parseResourceUri(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> pathVariables,
      String resourceUri) {
    try {
      return URI.create(resourceUri);
    } catch (IllegalArgumentException exception) {
      if (parses(trustedSkeleton(tenant, endpoint, pathVariables))) {
        throw new InvalidRequestException(INVALID_URI_DETAIL);
      }
      throw exception;
    }
  }

  /**
   * Parses the document URI of a request — the tenant's base plus the raw request target — with the
   * analogous attribution to {@link #parseResourceUri}: the base, the servlet context path and the
   * endpoint's static path prefix are trusted configuration, the path variable values and any extra
   * request-target bits are client-controlled, so a parse failure is refused as a client error when
   * the trusted skeleton parses; a skeleton that does not parse indicts the configuration and keeps
   * the server-error mapping.
   *
   * <p>The trusted skeleton here is the tenant's base, the servlet context path and the endpoint's
   * path template with every variable replaced by a safe placeholder (ADR 0115 residual: the
   * skeleton previously contained only the base and a minimal path, so an illegal character in the
   * trusted static configuration — the static path prefix or the context path — could be
   * misattributed to the client as a 400 instead of a 500).
   */
  static URI parseDocumentUri(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      String contextPath,
      String documentUri) {
    try {
      return URI.create(documentUri);
    } catch (IllegalArgumentException exception) {
      if (parses(documentSkeleton(tenant, endpoint, contextPath))) {
        throw new InvalidRequestException(INVALID_URI_DETAIL);
      }
      throw exception;
    }
  }

  /**
   * The trusted skeleton of a request's document URI: the tenant's base, the servlet context path
   * and the endpoint's path template with every {@code {variable}} replaced by the safe
   * placeholder. A request target that does not parse while this skeleton does owes its failure to
   * the client-controlled values; a skeleton that does not parse itself indicts the configuration.
   */
  private static String documentSkeleton(
      TenantConfiguration tenant, EndpointConfiguration endpoint, String contextPath) {
    if (tenant.base() == null) {
      return null;
    }
    StringBuilder skeleton = new StringBuilder(tenant.base().toString());
    if (contextPath != null && !contextPath.isEmpty()) {
      skeleton.append(contextPath);
    }
    String path = endpoint == null ? null : endpoint.path();
    if (path == null) {
      return skeleton.append('/').toString();
    }
    return skeleton.append(substituteCaptures(path, name -> PLACEHOLDER)).toString();
  }

  /**
   * The namespace/pad/localid split of a parsed URI (ADR 0031, decision 11), lossless by
   * construction: {@code namespace + pad + "/" + localid} reconstructs the URI exactly as parsed.
   * {@code namespace} is the scheme and the authority as sent — the host with its port when one is
   * present, so a port-bearing resource URI survives the round trip (decision 11's losslessness
   * clause prevails over its "scheme and host" wording, which predates port-bearing bases); {@code
   * pad} is the raw path without its last segment; {@code localid} is what follows the last {@code
   * /} of the path, with the query and fragment, if any — taken from the parsed URI, not from the
   * raw string, so a {@code /} inside the query or fragment can no longer truncate the localid (ADR
   * 0115 residual).
   *
   * @throws IllegalArgumentException when the URI is not absolute with an authority, or has no path
   *     to split: a bare authority cannot be represented, because the reconstruction always inserts
   *     the {@code /} before the localid. Client-controlled values are refused upstream ({@link
   *     InvalidResourceUriException.Kind#NO_PATH}, ADR 0121); a trusted template that produces one
   *     is a misconfiguration and surfaces here as a server error.
   */
  static ResourceUriSplit split(URI uri) {
    String authority = uri.getRawAuthority();
    String rawPath = uri.getRawPath();
    if (uri.getScheme() == null
        || authority == null
        || rawPath == null
        || rawPath.isEmpty()
        || rawPath.lastIndexOf('/') < 0) {
      throw new IllegalArgumentException(
          "The URI cannot be split into namespace, pad and localid: " + uri);
    }
    int lastSlash = rawPath.lastIndexOf('/');
    StringBuilder localid = new StringBuilder(rawPath.substring(lastSlash + 1));
    if (uri.getRawQuery() != null) {
      localid.append('?').append(uri.getRawQuery());
    }
    if (uri.getRawFragment() != null) {
      localid.append('#').append(uri.getRawFragment());
    }
    return new ResourceUriSplit(
        uri.getScheme() + "://" + authority, rawPath.substring(0, lastSlash), localid.toString());
  }

  /** The three parts of a resource URI (ADR 0031, decision 11); see {@link #split(URI)}. */
  record ResourceUriSplit(String namespace, String pad, String localid) {}

  /**
   * The trusted skeleton of an endpoint's resource URI: the resource template with every path
   * variable replaced by a safe placeholder and {@code {base}} by the tenant's base. A filled
   * resource URI that does not parse while this skeleton does owes its failure to the
   * client-controlled values the fill spliced in; a skeleton that does not parse itself indicts the
   * configuration. A template variable without a path value keeps its braces, which are not valid
   * in a URI, so that misconfiguration indicts the configuration too.
   */
  private static String trustedSkeleton(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> pathVariables) {
    String template = endpoint.resource();
    if (template == null || tenant.base() == null) {
      return null;
    }
    String skeleton = template;
    for (String name : pathVariables.keySet()) {
      skeleton = skeleton.replace("{" + name + "}", PLACEHOLDER);
    }
    return skeleton.replace("{base}", tenant.base().toString());
  }

  /** Whether the string parses as a URI. */
  private static boolean parses(String uri) {
    if (uri == null) {
      return false;
    }
    try {
      URI.create(uri);
      return true;
    } catch (IllegalArgumentException exception) {
      return false;
    }
  }

  /**
   * The document URL of a moved resource (FR-URI-08): the new resource URI matched against the
   * endpoint's resource template, then filled into the endpoint's path template; the new URI itself
   * when it does not match.
   */
  static String documentUrlOf(
      TenantConfiguration tenant, EndpointConfiguration endpoint, String newUri) {
    String documentUrl = documentUrlIfMatches(tenant, endpoint, newUri);
    return documentUrl != null ? documentUrl : newUri;
  }

  /**
   * The document URL of a resource URI on one endpoint, or {@code null} when the URI does not match
   * the endpoint's resource template (or the endpoint configures none): the variant of {@link
   * #documentUrlOf} that reports the non-match instead of returning the URI itself, so a caller can
   * try the next endpoint (feature 085, ADR 0113). The mapping itself is identical to {@link
   * #documentUrlOf} — the same arithmetic a move's {@code Location} uses (FR-URI-08, ADR 0038).
   */
  static String documentUrlIfMatches(
      TenantConfiguration tenant, EndpointConfiguration endpoint, String uri) {
    String base = tenant.base().toString();
    String template = endpoint.resource();
    if (template == null) {
      return null;
    }
    StringBuilder regex = new StringBuilder();
    Map<String, String> vars = new LinkedHashMap<>();
    java.util.regex.Matcher matcher =
        java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(template);
    int last = 0;
    while (matcher.find()) {
      String token = matcher.group(1);
      String literal = token.equals("base") ? base : null;
      regex.append(
          java.util.regex.Matcher.quoteReplacement(template.substring(last, matcher.start())));
      if (literal != null) {
        regex.append(literal);
      } else {
        regex.append("(?<").append(token).append(">[^/]+)");
      }
      last = matcher.end();
    }
    regex.append(java.util.regex.Matcher.quoteReplacement(template.substring(last)));
    java.util.regex.Matcher match = java.util.regex.Pattern.compile(regex.toString()).matcher(uri);
    if (!match.matches()) {
      return null;
    }
    String path = endpoint.path();
    for (String var : variableNames(template)) {
      String value = match.group(var);
      if (value != null) {
        vars.put(var, value);
      }
    }
    for (Map.Entry<String, String> entry : vars.entrySet()) {
      path = path.replace("{" + entry.getKey() + "}", entry.getValue());
    }
    return tenant.base() + path;
  }

  /** The variable names of a URI template, in order. */
  private static List<String> variableNames(String template) {
    List<String> names = new ArrayList<>();
    java.util.regex.Matcher matcher =
        java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(template);
    while (matcher.find()) {
      if (!matcher.group(1).equals("base")) {
        names.add(matcher.group(1));
      }
    }
    return names;
  }
}
