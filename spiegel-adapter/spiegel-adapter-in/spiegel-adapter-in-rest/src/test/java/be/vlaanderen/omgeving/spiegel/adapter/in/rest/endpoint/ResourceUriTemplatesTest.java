package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ResourceUriTemplates}: the parsing attribution of feature 087 (follow-up of
 * A5) — a filled resource URI or document URI that does not parse is refused as a client error
 * ({@link InvalidRequestException}, the existing {@code 400} {@code invalid-request} problem)
 * exactly when the trusted skeleton does parse, and the original {@link IllegalArgumentException}
 * propagates as a server error when the skeleton itself does not parse — plus the feature 087
 * follow-up (raw fill, narrowed scope): the per-piece proof of endpoint path templates by Spring's
 * own parser and matcher against the ACTUAL raw request pieces (no candidate values, no
 * hand-written regex grammar, no global name-set comparison), the raw captures it proves for the
 * approved shapes, the one-pass raw fill, and the legacy iterative fill that the approved residual
 * keeps byte-identical.
 */
class ResourceUriTemplatesTest {

  private static final String BASE = "https://data.example.org";

  private static TenantConfiguration tenant(EndpointConfiguration endpoint) {
    return new TenantConfiguration(
        "example", URI.create(BASE), "data.example.org", null, List.of(endpoint));
  }

  private static EndpointConfiguration documentEndpoint(String resource) {
    return new EndpointConfiguration(
        EndpointConfiguration.Kind.DOCUMENT, "/doc/{concept}/{id}", null, 0, resource);
  }

  @Test
  void aParseableResourceUriIsReturnedUnchanged() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "foo~bar", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    URI uri = ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri);

    assertThat(uri.toString()).isEqualTo(BASE + "/id/foo~bar/42");
  }

  @Test
  void aValueWithLegalButUnusualCharactersParsesUnchanged() {
    // Valid boundary inputs: sub-delimiters and non-ASCII characters are legal in a URI path and
    // must not be over-refused by the validation.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "fooé&bar", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    URI uri = ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri);

    assertThat(uri.toString()).isEqualTo(BASE + "/id/fooé&bar/42");
  }

  @Test
  void aClientPathValueThatBreaksTheResourceUriIsRefusedAsAnInvalidRequest() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "foo>bar", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("The request path contains a character that is not valid in a URI.");
  }

  @Test
  void aMisconfiguredResourceTemplateKeepsTheServerError() {
    // The template itself holds the illegal character, so the trusted skeleton does not parse
    // either: a configuration mistake, and the original IllegalArgumentException propagates.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id space/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "foo", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aResourceTemplateVariableWithoutAPathValueKeepsTheServerError() {
    // A template variable no path value fills keeps its braces, which are not valid in a URI, so
    // the skeleton does not parse either: a configuration mismatch, not a client error.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aParseableDocumentUriIsReturnedUnchanged() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    URI uri = ResourceUriTemplates.parseDocumentUri(tenant, endpoint, "", BASE + "/doc/foo/42");

    assertThat(uri.toString()).isEqualTo(BASE + "/doc/foo/42");
  }

  @Test
  void aClientValueInTheRequestTargetIsRefusedAsAnInvalidRequest() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseDocumentUri(
                    tenant, endpoint, "", BASE + "/doc/foo>bar/42"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("The request path contains a character that is not valid in a URI.");
  }

  @Test
  void anIllegalCharacterInTheStaticPathPrefixKeepsTheServerError() {
    // ADR 0115 residual (skeleton asymmetry), closed: the illegal character sits in the endpoint's
    // static path prefix — trusted configuration — so the extended skeleton (base + context path +
    // path template with placeholders) does not parse either and the original
    // IllegalArgumentException propagates as a server error, where the old base-only skeleton
    // parsed and misattributed the failure to the client as a 400.
    EndpointConfiguration endpoint =
        new EndpointConfiguration(
            EndpointConfiguration.Kind.DOCUMENT, "/do>c/{id}", null, 0, "{base}/id/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () -> ResourceUriTemplates.parseDocumentUri(tenant, endpoint, "", BASE + "/do>c/42"))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void anIllegalCharacterInTheContextPathKeepsTheServerError() {
    // The other half of the same residual: the servlet context path is trusted configuration and
    // now travels in the skeleton, so an illegal character there is not blamed on the client.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseDocumentUri(
                    tenant, endpoint, "/ctx space", BASE + "/ctx space/doc/foo/42"))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void theSplitReconstructsTheUriExactly() {
    // ADR 0031, decision 11, lossless by construction: namespace + pad + "/" + localid is the URI
    // as parsed. The table pins the residuals closed in this increment: a port survives in the
    // namespace (previously dropped), and a "/" inside the query no longer truncates the localid
    // (previously taken from the raw string after its last "/").
    assertSplit(
        "https://data.example.org/id/emissie/5", "https://data.example.org", "/id/emissie", "5");
    assertSplit("https://data.example.org/ns/cbb", "https://data.example.org", "/ns", "cbb");
    assertSplit("https://data.example.org:8443/id/5", "https://data.example.org:8443", "/id", "5");
    assertSplit("https://data.example.org/a/b?x=/y", "https://data.example.org", "/a", "b?x=/y");
    assertSplit(
        "https://data.example.org/ns/cbb#Term", "https://data.example.org", "/ns", "cbb#Term");
    assertSplit("https://data.example.org/a/b?x=1#f", "https://data.example.org", "/a", "b?x=1#f");
    assertSplit("https://data.example.org/", "https://data.example.org", "", "");
  }

  @Test
  void aBareAuthorityCannotBeSplit() {
    // The reconstruction always inserts the "/" before the localid, so a URI without a path slash
    // is not representable; client-controlled values are refused upstream (NO_PATH, ADR 0121) and
    // a trusted template that produces one is a misconfiguration surfacing as a server error.
    assertThatThrownBy(() -> ResourceUriTemplates.split(URI.create("https://data.example.org")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ResourceUriTemplates.split(URI.create("https://data.example.org?x=1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aRelativeUriCannotBeSplit() {
    assertThatThrownBy(() -> ResourceUriTemplates.split(URI.create("/id/5")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static void assertSplit(String uri, String namespace, String pad, String localid) {
    ResourceUriTemplates.ResourceUriSplit split = ResourceUriTemplates.split(URI.create(uri));
    assertThat(split.namespace()).isEqualTo(namespace);
    assertThat(split.pad()).isEqualTo(pad);
    assertThat(split.localid()).isEqualTo(localid);
    assertThat(split.namespace() + split.pad() + "/" + split.localid()).isEqualTo(uri);
  }

  // ---- Feature 087 follow-up, narrowed scope: the per-piece Spring proof ----

  private static ResourceUriTemplates.RawAlignment align(
      String template, String rawPath, Map<String, String> decoded) {
    return ResourceUriTemplates.rawPathVariables(template, rawPath, decoded);
  }

  private static Map<String, String> proven(
      String template, String rawPath, Map<String, String> decoded) {
    ResourceUriTemplates.RawAlignment alignment = align(template, rawPath, decoded);
    assertThat(alignment).isInstanceOf(ResourceUriTemplates.RawAlignment.Proven.class);
    return ((ResourceUriTemplates.RawAlignment.Proven) alignment).variables();
  }

  @Test
  void wholeSegmentSingleCapturePiecesAreProvenFromTheActualPieces() {
    assertThat(proven("/doc/{id}", "/doc/42", Map.of("id", "42"))).isEqualTo(Map.of("id", "42"));
    assertThat(
            proven(
                "/doc/{concept}/{id}",
                "/doc/organisatie/42",
                Map.of("concept", "organisatie", "id", "42")))
        .isEqualTo(Map.of("concept", "organisatie", "id", "42"));
    assertThat(proven("/doc/{id:[0-9]+}", "/doc/42", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "42"));
    assertThat(proven("/doc/{id:.{1,10}}", "/doc/42", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "42"));
    // Empty pieces are separator positions of the path structure, not variables.
    assertThat(proven("/doc//{id}", "/doc//42", Map.of("id", "42"))).isEqualTo(Map.of("id", "42"));
    assertThat(proven("/doc/{id}/", "/doc/42/", Map.of("id", "42"))).isEqualTo(Map.of("id", "42"));
  }

  @Test
  void theRegexLanguageInsideACaptureDoesNotAffectEligibility() {
    // Review turn 6: eligibility is proved by Spring's own parse and match of the actual piece,
    // never by a hand-written regex or brace grammar and never by candidate values — operators,
    // character classes, alternation, anchors, empty alternatives and quantified braces alike.
    assertThat(proven("/doc/{id:.*}", "/doc/%3F", Map.of("id", "?")))
        .isEqualTo(Map.of("id", "%3F"));
    assertThat(proven("/doc/{id:\\d+}", "/doc/%34%32", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "%34%32"));
    assertThat(proven("/doc/{id:[0-9]{2}}", "/doc/%34%32", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "%34%32"));
    assertThat(proven("/doc/{id:[{}]+}", "/doc/%7B%7D", Map.of("id", "{}")))
        .isEqualTo(Map.of("id", "%7B%7D"));
    assertThat(proven("/doc/{id:a\\}b}", "/doc/a%7Db", Map.of("id", "a}b")))
        .isEqualTo(Map.of("id", "a%7Db"));
    assertThat(proven("/doc/{id:[?]}", "/doc/%3F", Map.of("id", "?")))
        .isEqualTo(Map.of("id", "%3F"));
    assertThat(proven("/doc/{id:%}", "/doc/%25", Map.of("id", "%"))).isEqualTo(Map.of("id", "%25"));
    assertThat(proven("/doc/{id:a|b}", "/doc/%61", Map.of("id", "a")))
        .isEqualTo(Map.of("id", "%61"));
    assertThat(proven("/doc/{id:^a$}", "/doc/a", Map.of("id", "a"))).isEqualTo(Map.of("id", "a"));
    assertThat(proven("/doc/{id:a|}", "/doc/%61", Map.of("id", "a")))
        .isEqualTo(Map.of("id", "%61"));
    assertThat(proven("/doc/{id:[a-z]{3}}", "/doc/%61bc", Map.of("id", "abc")))
        .isEqualTo(Map.of("id", "%61bc"));
  }

  @Test
  void aCharacterClassBraceThatSpringItselfRejectsKeepsTheLegacyFill() {
    // Review turn 6 H1: {id:[{?]} is valid Java regex, but Spring's own PathPattern parser
    // rejects it ("Expected close capture character after variable name }" — probed), so no
    // route can exist for it. Eligibility mirrors Spring's parser exactly: parse failure keeps
    // the legacy fill, and no hand-written brace grammar decides anything.
    assertThat(align("/doc/{id:[{?]}", "/doc/%7B", Map.of("id", "{")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id:}", "/doc/x", Map.of("id", "x")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id}/{id}", "/doc/a/b", Map.of("id", "b")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id", "/doc/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void mixedAndMultiCapturePiecesProveComplexFromTheActualPieces() {
    // The mini match itself exposes the structure: two variables, or one variable whose value
    // does not span the whole piece.
    assertThat(align("/docm/{a}-{b}", "/docm/4%32-x", Map.of("a", "42", "b", "x")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id}suffix", "/doc/42suffix", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id}{x}", "/doc/42", Map.of("id", "42", "x", "")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/prefix-{id}", "/doc/prefix-42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void catchAllPiecesProveComplexFromTheActualPieces() {
    // Count-equal: the catch-all capture carries a leading /, so it does not span the piece.
    assertThat(align("/files/{*path}", "/files/x", Map.of("path", "/x")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    // Count-differ: Spring's own full-pattern match proves the cross-segment structure.
    assertThat(align("/files/{*path}", "/files/a%3Fb/c", Map.of("path", "/a?b/c")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void staticWildcardsProveComplexFromTheActualPieces() {
    // Review B1: the mini match succeeds (wildcard semantics) but the decoded content differs
    // from the static text as written, which proves the wildcard — complex, legacy.
    assertThat(align("/doc/a?/{id}", "/doc/ab/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/a*/{id}", "/doc/axyz/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void aPathVariableNamedBaseKeepsTheLegacyFill() {
    // Review H2 residual: the capture is structurally proven, but the name collides with the
    // reserved {base} token of the resource template.
    assertThat(align("/doc/{base}", "/doc/evil", Map.of("base", "evil")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void templatesWithoutCapturesProveComplex() {
    // Nothing to fill raw: the legacy (map-driven) fill answers, preserving the pre-follow-up
    // behaviour for a map whose entries the template does not capture.
    assertThat(align("/doc", "/doc", Map.of()))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc", "/doc", Map.of("extra", "x")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void anOrdinaryPathIsProvenPieceByPiece() {
    assertThat(
            proven(
                "/doc/{concept}/{id}",
                "/doc/organisatie/42",
                Map.of("concept", "organisatie", "id", "42")))
        .isEqualTo(Map.of("concept", "organisatie", "id", "42"));
  }

  @Test
  void aRawQuestionMarkIsCapturedVerbatim() {
    assertThat(proven("/doc/{id}", "/doc/%3F", Map.of("id", "?"))).isEqualTo(Map.of("id", "%3F"));
  }

  @Test
  void aRawPercentIsCapturedVerbatim() {
    assertThat(proven("/doc/{id:.{1,10}}", "/doc/%25", Map.of("id", "%")))
        .isEqualTo(Map.of("id", "%25"));
  }

  @Test
  void anEncodedUnreservedCharacterKeepsItsSpelling() {
    assertThat(proven("/doc/{id}", "/doc/%41", Map.of("id", "A"))).isEqualTo(Map.of("id", "%41"));
  }

  @Test
  void utf8OctetsKeepTheirSpelling() {
    assertThat(proven("/doc/{id}", "/doc/%C3%A9", Map.of("id", "\u00e9")))
        .isEqualTo(Map.of("id", "%C3%A9"));
  }

  @Test
  void theHexCaseIsPreserved() {
    assertThat(proven("/doc/{id}", "/doc/%3f", Map.of("id", "?"))).isEqualTo(Map.of("id", "%3f"));
    assertThat(proven("/doc/{id}", "/doc/a%2fb", Map.of("id", "a/b")))
        .isEqualTo(Map.of("id", "a%2fb"));
  }

  @Test
  void anEncodedSolidusStaysInsideItsOneSegment() {
    // Docs-review edge case: %2F is not a raw separator, so the mini match and the decoded
    // content both keep a%2Fb in one piece; the decoded content a/b anchors the capture to the
    // authoritative route value.
    assertThat(proven("/doc/{id}", "/doc/a%2Fb", Map.of("id", "a/b")))
        .isEqualTo(Map.of("id", "a%2Fb"));
    assertThat(proven("/doc/{id}", "/doc/%2F", Map.of("id", "/"))).isEqualTo(Map.of("id", "%2F"));
  }

  @Test
  void anEncodedBackslashStaysInsideItsOneSegment() {
    assertThat(proven("/doc/{id}", "/doc/a%5Cb", Map.of("id", "a\\b")))
        .isEqualTo(Map.of("id", "a%5Cb"));
  }

  @Test
  void anEncodedLiteralSegmentIsProvenByDecodedContent() {
    assertThat(proven("/doc/{id}", "/%64oc/42", Map.of("id", "42"))).isEqualTo(Map.of("id", "42"));
  }

  @Test
  void aMatrixSuffixIsCutAtTheRawSemicolon() {
    assertThat(proven("/doc/{id}", "/doc/42;a=b", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "42"));
    assertThat(proven("/doc/{id}", "/doc/%34%32;a=b", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "%34%32"));
    // An encoded semicolon is data, not a matrix suffix.
    assertThat(proven("/doc/{id}", "/doc/a%3Bb", Map.of("id", "a;b")))
        .isEqualTo(Map.of("id", "a%3Bb"));
  }

  @Test
  void aMatrixParameterOnALiteralSegmentStillAligns() {
    assertThat(proven("/doc/{id}", "/doc;x=1/42", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "42"));
  }

  @Test
  void aConstraintRegexIsNotMatchedAgainstTheRawTextByThisClass() {
    // Spring's own mini match checked [0-9]+ against the decoded 42; the raw piece 4%32 is
    // captured verbatim without this class running any regex over raw text.
    assertThat(proven("/doc/{id:[0-9]+}", "/doc/4%32", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "4%32"));
  }

  @Test
  void anEncodedStaticTemplateLiteralIsProvenOnItsLiveRoutedShape() {
    // Probed with a real routed request: /doc%25/{id} routes /doc%2525/42, because Spring
    // compares the request piece's decoded value (doc%25) against the static text as written.
    assertThat(proven("/doc%25/{id}", "/doc%2525/42", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "42"));
    // Review M1: /%64oc/{id} routes the double-encoded /%2564oc/42 (probed, 200).
    assertThat(proven("/%64oc/{id}", "/%2564oc/42", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "42"));
    assertThat(proven("/%64oc/{id}", "/%2564oc/%3F", Map.of("id", "?")))
        .isEqualTo(Map.of("id", "%3F"));
  }

  @Test
  void aMatrixBearingStaticTemplateLiteralIsProvenViaAnEncodedSemicolon() {
    // Probed with a real routed request: /doc;x=1/{id} routes /doc%3Bx=1/42.
    assertThat(proven("/doc;x=1/{id}", "/doc%3Bx=1/42", Map.of("id", "42")))
        .isEqualTo(Map.of("id", "42"));
  }

  @Test
  void anExtraAuthoritativeMapEntryDoesNotChangeTheProof() {
    // Review turn 6 B1, the exact counterexample: extra map entries are irrelevant to the pieces
    // actually present in the template and never force the legacy fill.
    assertThat(proven("/doc/{id}", "/doc/%3F", Map.of("id", "?", "extra", "x")))
        .isEqualTo(Map.of("id", "%3F"));
  }

  @Test
  void aRequiredNameMissingFromTheMapIsAContradiction() {
    // Review turn 6: a missing required entry on an otherwise proven simple piece is
    // server/wrapper misconfiguration, not automatic legacy and never a silent decoded fallback.
    assertThat(align("/doc/{id}", "/doc/%3F", Map.of("other", "x")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
    assertThat(align("/doc/{id}", "/doc/42", Map.of()))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
  }

  @Test
  void aDecodedValueContradictingTheMapIsAContradiction() {
    assertThat(align("/doc/{id}", "/doc/99", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
  }

  @Test
  void aPieceThatDoesNotMatchOrDecodeIsAContradiction() {
    // Literal contradiction: the raw piece does not match its template piece.
    assertThat(align("/doc/{id}", "/other/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
    // A piece that does not decode.
    assertThat(align("/doc/{id}", "/doc/%zz", Map.of("id", "?")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
    // Piece count the template cannot match: Spring's own full-pattern match is null.
    assertThat(align("/doc/{id}", "/doc/42/extra", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
  }

  @Test
  void selfSpellingStaticWildcardsProveComplexEvenWhenDecodedEqualityHolds() {
    // Review turn 7 B1, the exact counterexamples: the raw piece spells the wildcard template
    // piece verbatim (or in encoded form), so decoded equality holds — but the template piece
    // contains a static wildcard and must prove complex, legacy. Probed with real routed
    // requests: all of these route on this stack.
    assertThat(align("/doc/a*/{id}", "/doc/a*/%3F", Map.of("id", "?")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/a*/{id}", "/doc/a%2A/%3F", Map.of("id", "?")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/a?/{id}", "/doc/a%3F/%3F", Map.of("id", "?")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/a\\b/{id}", "/doc/a\\b/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    // Ordinary wildcard matches keep proving complex too.
    assertThat(align("/doc/a*/{id}", "/doc/ab/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/a?/{id}", "/doc/ab/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void mixedAndZeroWidthStructuresProveComplexIndependentlyOfSpan() {
    // Review turn 7 M2: the independent outer-structure check rejects mixed static wildcards even
    // when * matches empty and the capture span appears whole — probed: {id}* against raw %3F
    // exposes id=? spanning the whole piece, which the span check alone would accept.
    assertThat(align("/doc/{id}*", "/doc/%3F", Map.of("id", "?")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id}*", "/doc/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/*{id}", "/doc/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id}?", "/doc/42x", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/x{id}", "/doc/x42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    // Zero-width catch-all, count-equal: the name-agreement check rejects {*path} (Spring exposes
    // path, the outer structure reads *path) without relying on the leading-/ span evidence.
    assertThat(align("/files/{*path}", "/files/", Map.of("path", "/")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void trailingEmptyPieceDifferencesDoNotContinueUnlessTheFullMatchAgrees() {
    // Review turn 7 M1: probed on this stack, Spring 7 answers 404 for trailing-slash forms, so
    // Spring's own full match is null and the raw path contradicts the authoritative route match
    // — a server error, never a silent legacy fallback for a simple shape.
    assertThat(align("/doc/{id}", "/doc/42/", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
    assertThat(align("/doc/{id}/", "/doc/42", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
    // Non-trailing differences keep their existing meaning.
    assertThat(align("/doc/{id}", "/doc/42/extra", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Contradiction());
    assertThat(align("/files/{*path}", "/files/a%3Fb/c", Map.of("path", "/a?b/c")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void outerBraceEdgeCasesAndConstrainedAdjacentCapturesProveComplexWithoutABypass() {
    // Review turn 8 M2 battery additions, probed (Probe21): the outer-brace predicate alone would
    // accept {id}*}, but Spring's own parser rejects that template before the predicate matters;
    // constrained adjacent captures route but expose two variables and prove complex. No
    // request-backed bypass was found, so no code change was forced.
    assertThat(align("/doc/{id}*}", "/doc/42}", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id}*}", "/doc/%3F}", Map.of("id", "?")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id:[0-9]+}{x:[a-z]+}", "/doc/42ab", Map.of("id", "42", "x", "ab")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id:[0-9]+}{x:[a-z]+}", "/doc/%34%32ab", Map.of("id", "42", "x", "ab")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{a:x}{b:y}", "/doc/xy", Map.of("a", "x", "b", "y")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    assertThat(align("/doc/{id:[0-9]+}{id}", "/doc/4242", Map.of("id", "42")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  @Test
  void aComplexTemplateDirectCallWithAMismatchedRawUriKeepsTheLegacyFill() {
    // Review turn 8 M1, the qualified direct-invocation boundary at alignment level: the mixed
    // brace structure returns Complex BEFORE any mini match, so a non-empty template-mismatched
    // direct call on a complex template keeps the legacy residual — it is not a Contradiction.
    // (The mini match alone would have been null here.)
    assertThat(align("/doc/{id}suffix", "/doc/42", Map.of("id", "?")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
    // A no-capture template also keeps the legacy residual with extra map entries.
    assertThat(align("/doc", "/doc", Map.of("extra", "x")))
        .isEqualTo(new ResourceUriTemplates.RawAlignment.Complex());
  }

  // ---- Feature 087 follow-up: the two fills ----

  @Test
  void theOnePassRawFillNeverRescansASubstitutedValue() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    // A raw value carrying a literal {base} token stays data.
    assertThat(ResourceUriTemplates.fillResourceUriRaw(tenant, endpoint, Map.of("id", "{base}")))
        .isEqualTo(BASE + "/id/{base}");
  }

  @Test
  void theOnePassRawFillIsIndependentOfTheValueMapOrder() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/{a}/{b}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> first = new LinkedHashMap<>();
    first.put("a", "{b}");
    first.put("b", "X");
    Map<String, String> second = new LinkedHashMap<>();
    second.put("b", "X");
    second.put("a", "{b}");
    assertThat(ResourceUriTemplates.fillResourceUriRaw(tenant, endpoint, first))
        .isEqualTo(BASE + "/{b}/X");
    assertThat(ResourceUriTemplates.fillResourceUriRaw(tenant, endpoint, second))
        .isEqualTo(BASE + "/{b}/X");
  }

  @Test
  void theOnePassRawFillKeepsAnOrdinaryFillIdenticalToTheLegacyOne() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> values = Map.of("concept", "organisatie", "id", "42");
    assertThat(ResourceUriTemplates.fillResourceUriRaw(tenant, endpoint, values))
        .isEqualTo(ResourceUriTemplates.fillResourceUri(tenant, endpoint, values))
        .isEqualTo(BASE + "/id/organisatie/42");
  }

  @Test
  void aBracedRegexPathTemplateKeepsTheClientParseAttribution() {
    // Review H3: the document-URI skeleton must substitute captures brace-aware. With the path
    // template /docq2/{id:.{1,10}} the old regex substitution left a stray }, the skeleton did
    // not parse, and a client value that breaks the document URI surfaced as a 500 instead of
    // the existing 400 invalid-request attribution.
    EndpointConfiguration endpoint =
        new EndpointConfiguration(
            EndpointConfiguration.Kind.DOCUMENT, "/docq2/{id:.{1,10}}", null, 0, "{base}/id/fixed");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () -> ResourceUriTemplates.parseDocumentUri(tenant, endpoint, "", BASE + "/docq2/a>b"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("The request path contains a character that is not valid in a URI.");
  }

  @Test
  void aBracedRegexPathTemplateWithAnIllegalStaticPrefixKeepsTheServerError() {
    // Review H3, other half: the illegal character sits in the trusted static prefix, so the
    // brace-aware skeleton does not parse either and the original exception keeps the 500 mapping.
    EndpointConfiguration endpoint =
        new EndpointConfiguration(
            EndpointConfiguration.Kind.DOCUMENT, "/do>c/{id:.{1,10}}", null, 0, "{base}/id/fixed");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () -> ResourceUriTemplates.parseDocumentUri(tenant, endpoint, "", BASE + "/do>c/42"))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void theLegacyFillStillExpandsTokensInsideValuesAndDependsOnTheirOrder() {
    // Residual pin: the legacy iterative fill rescans substituted values, replaces {base} last and
    // depends on the iteration order — byte-identical to the pre-follow-up behaviour.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{a}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> values = new LinkedHashMap<>();
    values.put("a", "{base}");
    assertThat(ResourceUriTemplates.fillResourceUri(tenant, endpoint, values))
        .isEqualTo(BASE + "/id/" + BASE);

    EndpointConfiguration two = documentEndpoint("{a}/{b}");
    Map<String, String> ab = new LinkedHashMap<>();
    ab.put("a", "{b}");
    ab.put("b", "X");
    Map<String, String> ba = new LinkedHashMap<>();
    ba.put("b", "X");
    ba.put("a", "{b}");
    assertThat(ResourceUriTemplates.fillResourceUri(tenant, two, ab)).isEqualTo("X/X");
    assertThat(ResourceUriTemplates.fillResourceUri(tenant, two, ba)).isEqualTo("{b}/X");
  }
}
