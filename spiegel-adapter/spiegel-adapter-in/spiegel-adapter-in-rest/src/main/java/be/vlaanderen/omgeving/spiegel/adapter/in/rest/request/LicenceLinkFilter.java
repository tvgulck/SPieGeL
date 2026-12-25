package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.FilterWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Writer;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Normalizes the licence Link header for callers at a level with an override (FR-META-02, feature
 * 092, ADR 0120, decisions 4 and 5). {@link TenantFilter} adds the tenant default licence header
 * before authentication runs, so every response stays byte-compatible, including early ones such as
 * a security-chain {@code 401} that never reaches this filter; this filter runs right after {@link
 * AuthenticationFilter}, when the caller's level is known.
 *
 * <p>The normalization is response-aware and idempotent. The response is wrapped and, at every
 * commitment point — before each body write, flush or close, before {@code flushBuffer}, {@code
 * sendError} and {@code sendRedirect} delegate, and after the chain while the response is still
 * uncommitted and no async handling has started — the wrapper recomputes the licence the response
 * must carry from the current status and the handler the DispatcherServlet selected ({@link
 * org.springframework.web.servlet.HandlerMapping#BEST_MATCHING_HANDLER_ATTRIBUTE}): the tenant
 * default for a successful default-facing response (the dataset description, the front page, the
 * SPARQL service description), the resolved per-level licence for everything else, including error
 * responses and redirects (ADR 0120, decision 5). It then normalizes the current {@code Link}
 * headers to exactly that licence: when they already match, nothing is touched and bytes and order
 * are preserved (the tested exact-match no-op); otherwise the header is rebuilt — each piece is
 * trimmed, so outer whitespace is not guaranteed byte-for-byte — keeping the surviving non-licence
 * link-values, relations and their surviving parameters (parameters attached to a dropped
 * licence-only link-value may be discarded with it), and exactly one canonical licence link-value
 * is added, or none when the required licence is {@code null}. There is no one-shot state, so a
 * late status change, a {@code reset}, a {@code resetBuffer} or a handler that composes its {@code
 * Link} headers after the first body write are all re-evaluated at the next commitment point.
 *
 * <p>{@code sendError} and {@code sendRedirect} set their status before normalizing, because they
 * commit in the same call and the classification must see the error or redirect status. No header
 * is ever mutated after the response is committed. A classification failure leaves the headers
 * untouched; a normalization failure rolls them back to their original values on a best-effort
 * basis. Both are logged with the request id and the exception type only — never query or body
 * content — say accurately whether the headers were left unchanged, restored or may be partial, and
 * are retried at the next commitment point; neither ever fails the client response. Tenants without
 * an override pass through unwrapped (ADR 0120, decision 9), and error and async dispatches are
 * skipped, as before.
 *
 * <p>Residuals, deliberately bounded (standard synchronous Spring MVC, production {@code
 * ResponseEntity} redirects and the current streaming paths are in scope): async no-body completion
 * ({@code startAsync} + status + {@code complete()} without any write, flush, close or further
 * dispatch) commits whatever header was present when async handling started — that path is not
 * normalized and not claimed correct, and no production async handlers exist. Container behavior
 * other than embedded Tomcat 11.0.27 (which removes a header whose value is set to {@code null},
 * verified by bytecode) is unverified; null-rejecting containers get an empty fallback value that
 * later normalizations treat as missing, and any other mutation failure is handled by best-effort
 * rollback with accurate logging, not prevented. Link-values are parsed here because Spring 7
 * offers no Link-header parsing API; parameters attached to a dropped licence-only link-value may
 * be discarded with it (canonicalized away), and malformed link-values (any grammar failure) are
 * kept opaque as trimmed pieces rather than safely normalized — they neither count as licence
 * carriers nor are edited, and a rebuild does not preserve their outer whitespace byte-for-byte.
 */
@Component
// After AuthenticationFilter (-90), so the caller's level attribute is set; before the handlers.
@Order(-80)
public class LicenceLinkFilter extends OncePerRequestFilter {

  private static final Logger log = LoggerFactory.getLogger(LicenceLinkFilter.class);

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    Object attribute = request.getAttribute(TenantResolver.TENANT_ATTRIBUTE);
    if (!(attribute instanceof TenantConfiguration tenant)) {
      chain.doFilter(request, response);
      return;
    }
    URI resolved = tenant.licenceFor(LicenceResolver.levelOf(request));
    URI defaultLicence = tenant.dataset() != null ? tenant.dataset().licence() : null;
    if (resolved == null || resolved.equals(defaultLicence)) {
      // No per-level override applies: byte-compatible pass-through (ADR 0120, decision 9).
      chain.doFilter(request, response);
      return;
    }
    LicenceCorrectingResponse correcting =
        new LicenceCorrectingResponse(response, request, defaultLicence, resolved);
    chain.doFilter(request, correcting);
    correcting.correctIfUncommitted();
  }

  /**
   * Response wrapper that normalizes the licence Link header at every commitment point while the
   * response is still uncommitted. The required licence is recomputed from the current status and
   * selected handler each time, so late status changes, resets and late handler composition are
   * handled without any one-shot state.
   */
  private static final class LicenceCorrectingResponse extends HttpServletResponseWrapper {

    private final HttpServletRequest request;
    private final URI defaultLicence;
    private final URI resolved;
    private ServletOutputStream outputStream;
    private PrintWriter writer;

    LicenceCorrectingResponse(
        HttpServletResponse response,
        HttpServletRequest request,
        URI defaultLicence,
        URI resolved) {
      super(response);
      this.request = request;
      this.defaultLicence = defaultLicence;
      this.resolved = resolved;
    }

    @Override
    public void flushBuffer() throws IOException {
      correct();
      super.flushBuffer();
    }

    @Override
    public void sendError(int sc) throws IOException {
      if (!isCommitted()) {
        // sendError sets the status and commits in one call, so the status is set first: the
        // classification must see the error status, not the status the response had before.
        setStatus(sc);
        correct();
      }
      super.sendError(sc);
    }

    @Override
    public void sendError(int sc, String message) throws IOException {
      if (!isCommitted()) {
        setStatus(sc);
        correct();
      }
      super.sendError(sc, message);
    }

    @Override
    public void sendRedirect(String location) throws IOException {
      if (!isCommitted()) {
        // sendRedirect sets the 302 status and commits in one call; a redirect carries the
        // resolved licence whatever handler issued it (ADR 0120, decision 5).
        setStatus(HttpServletResponse.SC_FOUND);
        correct();
      }
      super.sendRedirect(location);
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
      if (outputStream == null) {
        outputStream = new CorrectingOutputStream(super.getOutputStream());
      }
      return outputStream;
    }

    @Override
    public PrintWriter getWriter() throws IOException {
      if (writer == null) {
        writer = new PrintWriter(new CorrectingWriter(super.getWriter()));
      }
      return writer;
    }

    @Override
    public void reset() {
      super.reset();
      // No correction state to re-arm: the normalization is idempotent and runs at every
      // commitment point. Only the cached writer and stream are dropped, so a fresh delegate is
      // obtained after the reset.
      writer = null;
      outputStream = null;
    }

    /**
     * Normalizes after the chain while the response is still uncommitted (HEAD, no-body and
     * redirect answers that never wrote or flushed).
     */
    void correctIfUncommitted() {
      // Once async handling has started, the async thread owns the response and the initial
      // dispatch must not mutate it any more.
      if (request.isAsyncStarted()) {
        return;
      }
      correct();
    }

    /**
     * Recomputes the required licence from the current status and selected handler and normalizes
     * the {@code Link} headers to exactly it. Does nothing once the response is committed. A
     * classification failure leaves the headers untouched; a normalization failure rolls them back
     * to their original values on a best-effort basis. Both are logged with the request id and the
     * exception type only — never query or body content — and retried at the next commitment point;
     * neither ever fails the client response.
     */
    private void correct() {
      if (isCommitted()) {
        return;
      }
      final URI required;
      try {
        required = LicenceResolver.isDefaultFacing(request, this) ? defaultLicence : resolved;
      } catch (Exception e) {
        log.warn(
            "Licence classification failed for request {} ({}); licence headers left unchanged",
            RequestIdFilter.requestIdOf(request),
            e.getClass().getSimpleName());
        return;
      }
      List<String> original = new ArrayList<>(getHeaders("Link"));
      try {
        normalizeLicenceLink(required);
      } catch (Exception e) {
        boolean restored = restoreLinkHeaders(original);
        log.warn(
            "Licence normalization failed for request {} ({}); licence headers {}",
            RequestIdFilter.requestIdOf(request),
            e.getClass().getSimpleName(),
            restored ? "restored to their original values" : "MAY BE PARTIAL");
      }
    }

    /** Best-effort rollback of the {@code Link} headers to their original values. */
    private boolean restoreLinkHeaders(List<String> original) {
      try {
        if (original.isEmpty()) {
          removeLinkHeader();
        } else {
          setHeader("Link", original.get(0));
          for (int i = 1; i < original.size(); i++) {
            addHeader("Link", original.get(i));
          }
        }
        return true;
      } catch (RuntimeException e) {
        return false;
      }
    }

    /**
     * Normalizes the current {@code Link} headers to exactly the required licence. Nothing is
     * touched when they already match (tested exact-match no-op: bytes and order preserved);
     * otherwise the header is rebuilt from trimmed pieces — outer whitespace is not guaranteed
     * byte-for-byte — keeping surviving non-licence link-values, relations and their surviving
     * parameters (parameters on dropped licence-only values may be discarded), and exactly one
     * canonical licence link-value is added, or none when the required licence is {@code null}.
     * Blank values left by a container that rejected a null header value are treated as missing and
     * dropped, never preserved as a no-op.
     */
    private void normalizeLicenceLink(URI required) {
      String requiredLink = required != null ? "<" + required + ">; rel=\"license\"" : null;
      List<LinkValue> pieces = new ArrayList<>();
      for (String headerValue : getHeaders("Link")) {
        for (String raw : splitLinkValues(headerValue)) {
          pieces.add(parseLinkValue(raw));
        }
      }
      long licenceCount = pieces.stream().filter(LinkValue::carriesLicence).count();
      boolean hasBlank = pieces.stream().anyMatch(piece -> piece.text().isEmpty());
      boolean exact =
          requiredLink == null
              ? licenceCount == 0 && !hasBlank
              : licenceCount == 1
                  && !hasBlank
                  && pieces.stream()
                      .filter(LinkValue::carriesLicence)
                      .findFirst()
                      .orElseThrow()
                      .text()
                      .equals(requiredLink);
      if (exact) {
        // Already exactly right: preserve bytes and order.
        return;
      }
      List<String> result = new ArrayList<>();
      for (LinkValue piece : pieces) {
        if (piece.text().isEmpty()) {
          continue; // blank fallback values are missing, not relations
        }
        if (!piece.carriesLicence()) {
          result.add(piece.text());
        } else if (piece.withoutLicence() != null) {
          result.add(piece.withoutLicence());
        }
        // A link-value that carried only the licence relation is dropped.
      }
      if (requiredLink != null) {
        result.add(requiredLink);
      }
      if (result.isEmpty()) {
        removeLinkHeader();
        return;
      }
      setHeader("Link", result.get(0));
      for (int i = 1; i < result.size(); i++) {
        addHeader("Link", result.get(i));
      }
    }

    /**
     * Removes the {@code Link} header altogether (the required licence is {@code null} and no other
     * relation remains). Tomcat removes a header whose value is set to {@code null} (verified
     * against embedded Tomcat 11.0.27); containers that reject a null value get an empty value
     * instead, which carries no link and is treated as missing by the next normalization. Any other
     * container-specific rejection propagates to {@link #correct()}, which rolls the headers back
     * on a best-effort basis.
     */
    private void removeLinkHeader() {
      try {
        setHeader("Link", null);
      } catch (RuntimeException e) {
        setHeader("Link", "");
      }
    }

    /** One parsed link-value of a {@code Link} header. */
    private record LinkValue(String text, boolean carriesLicence, String withoutLicence) {}

    /** A span replacement within a link-value text. */
    private record Edit(int start, int end, String replacement) {}

    /**
     * Splits a {@code Link} header value into its link-values: commas inside a URI reference
     * ({@code <...>}) or a quoted string do not split (RFC 8288).
     */
    private static List<String> splitLinkValues(String headerValue) {
      List<String> pieces = new ArrayList<>();
      int start = 0;
      boolean inUri = false;
      boolean inQuote = false;
      for (int i = 0; i < headerValue.length(); i++) {
        char c = headerValue.charAt(i);
        if (inQuote) {
          if (c == '\\') {
            i++; // quoted-pair: the escaped character cannot end the string
          } else if (c == '"') {
            inQuote = false;
          }
        } else if (inUri) {
          if (c == '>') {
            inUri = false;
          }
        } else if (c == '<') {
          inUri = true;
        } else if (c == '"') {
          inQuote = true;
        } else if (c == ',') {
          pieces.add(headerValue.substring(start, i));
          start = i + 1;
        }
      }
      pieces.add(headerValue.substring(start));
      return pieces;
    }

    /**
     * Parses one link-value: whether its {@code rel} parameters list the licence relation, and its
     * text with that relation removed ({@code null} when the licence was its only relation, so the
     * whole link-value is dropped). Relation lists are space-separated and compared
     * case-insensitively; quoted and unquoted values and whitespace around {@code =} are accepted;
     * repeated {@code rel} parameters accumulate on surviving values. Parsing is all-or-nothing on
     * the trimmed piece: the raw input is trimmed first, the complete piece must pass the
     * implemented structural checks before any edit is computed, and any failure returns the
     * trimmed piece unchanged — values failing those checks are kept opaque, never guessed at;
     * accepted valueless parameters are not failures. Outer whitespace of the raw input is
     * therefore not preserved byte-for-byte when a rebuild occurs.
     */
    private static LinkValue parseLinkValue(String raw) {
      String piece = raw.trim();
      if (piece.isEmpty()) {
        return new LinkValue(piece, false, piece); // blank: treated as missing by the caller
      }
      if (!isValidLinkValue(piece)) {
        return new LinkValue(piece, false, piece); // malformed: kept opaque as the trimmed piece
      }
      int uriEnd = piece.indexOf('>');
      boolean carriesLicence = false;
      boolean anyRelationRemains = false;
      List<Edit> edits = new ArrayList<>();
      int semicolon = findOutsideQuotes(piece, ';', uriEnd + 1);
      while (semicolon >= 0) {
        int next = findOutsideQuotes(piece, ';', semicolon + 1);
        int contentEnd = next < 0 ? piece.length() : next;
        int contentStart = semicolon + 1;
        String param = piece.substring(contentStart, contentEnd);
        int eq = findOutsideQuotes(param, '=', 0);
        if (eq >= 0 && param.substring(0, eq).trim().equalsIgnoreCase("rel")) {
          int valueStart = contentStart + eq + 1;
          while (valueStart < contentEnd && Character.isWhitespace(piece.charAt(valueStart))) {
            valueStart++;
          }
          int valueEnd = contentEnd;
          while (valueEnd > valueStart && Character.isWhitespace(piece.charAt(valueEnd - 1))) {
            valueEnd--;
          }
          List<String> relations = parseRelations(piece.substring(valueStart, valueEnd));
          List<String> remaining = new ArrayList<>();
          for (String relation : relations) {
            if (!relation.equalsIgnoreCase("license")) {
              remaining.add(relation);
            }
          }
          if (!remaining.isEmpty()) {
            // Relations survive across every rel parameter, repeated ones included.
            anyRelationRemains = true;
          }
          if (remaining.size() < relations.size()) {
            carriesLicence = true;
            if (remaining.isEmpty()) {
              edits.add(new Edit(semicolon, contentEnd, "")); // drop the whole parameter
            } else {
              edits.add(new Edit(valueStart, valueEnd, "\"" + String.join(" ", remaining) + "\""));
            }
          }
        }
        if (next < 0) {
          break;
        }
        semicolon = next;
      }
      if (!carriesLicence) {
        return new LinkValue(piece, false, piece);
      }
      if (!anyRelationRemains) {
        return new LinkValue(piece, true, null); // the licence was its only relation
      }
      StringBuilder rewritten = new StringBuilder(piece);
      edits.sort((a, b) -> Integer.compare(b.start(), a.start()));
      for (Edit edit : edits) {
        rewritten.replace(edit.start(), edit.end(), edit.replacement());
      }
      return new LinkValue(piece, true, rewritten.toString());
    }

    /**
     * Whether the piece passes the implemented structural checks for an RFC 8288 link-value: {@code
     * <} URI-reference {@code >} followed only by optional whitespace and semicolon-separated
     * parameters, each a token name with an optional {@code =} token or quoted-string value. RFC
     * 8288 §3.1 makes that value part optional, so a valueless parameter is accepted rather than
     * malformed. The complete trimmed piece is checked before any edit is computed, so a failure of
     * these checks anywhere leaves that trimmed piece opaque and unedited (the raw input was
     * trimmed first; outer whitespace is not preserved byte-for-byte on rebuild).
     */
    private static boolean isValidLinkValue(String piece) {
      if (!piece.startsWith("<")) {
        return false;
      }
      int uriEnd = piece.indexOf('>');
      if (uriEnd < 0) {
        return false;
      }
      for (int i = 1; i < uriEnd; i++) {
        char c = piece.charAt(i);
        if (Character.isWhitespace(c) || c < 0x20 || c == '<' || c == '"') {
          return false; // URI references carry no raw whitespace, '<' or quotes
        }
      }
      int pos = uriEnd + 1;
      while (true) {
        pos = skipOws(piece, pos);
        if (pos == piece.length()) {
          return true;
        }
        if (piece.charAt(pos) != ';') {
          return false; // e.g. garbage between '>' and ';'
        }
        pos = skipOws(piece, pos + 1);
        if (pos == piece.length()) {
          return false; // trailing ';' without a parameter
        }
        int nameStart = pos;
        while (pos < piece.length() && isTokenChar(piece.charAt(pos))) {
          pos++;
        }
        if (pos == nameStart) {
          return false; // empty parameter name
        }
        pos = skipOws(piece, pos);
        if (pos < piece.length() && piece.charAt(pos) == '=') {
          pos = skipOws(piece, pos + 1);
          if (pos == piece.length()) {
            return false; // '=' without a value
          }
          if (piece.charAt(pos) == '"') {
            pos++;
            boolean closed = false;
            while (pos < piece.length()) {
              char c = piece.charAt(pos);
              if (c == '\\' && pos + 1 < piece.length()) {
                pos += 2; // quoted-pair
              } else if (c == '"') {
                closed = true;
                pos++;
                break;
              } else {
                pos++;
              }
            }
            if (!closed) {
              return false; // unterminated quoted-string
            }
          } else {
            int valueStart = pos;
            while (pos < piece.length() && isTokenChar(piece.charAt(pos))) {
              pos++;
            }
            if (pos == valueStart) {
              return false; // empty token value
            }
          }
          pos = skipOws(piece, pos);
        }
        if (pos < piece.length() && piece.charAt(pos) != ';') {
          return false; // garbage after the parameter
        }
      }
    }

    /** Skips spaces and tabs (OWS/BWS) from {@code pos}. */
    private static int skipOws(String text, int pos) {
      while (pos < text.length() && (text.charAt(pos) == ' ' || text.charAt(pos) == '\t')) {
        pos++;
      }
      return pos;
    }

    /** RFC 7230 token characters: alphanumerics and {@code !#$%&'*+-.^_`|~}. */
    private static boolean isTokenChar(char c) {
      return Character.isLetterOrDigit(c) || "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
    }

    /** Index of {@code ch} at or after {@code from}, ignoring occurrences inside quoted strings. */
    private static int findOutsideQuotes(String text, char ch, int from) {
      boolean inQuote = false;
      for (int i = from; i < text.length(); i++) {
        char c = text.charAt(i);
        if (inQuote) {
          if (c == '\\') {
            i++;
          } else if (c == '"') {
            inQuote = false;
          }
        } else if (c == '"') {
          inQuote = true;
        } else if (c == ch) {
          return i;
        }
      }
      return -1;
    }

    /**
     * The relation types of a {@code rel} parameter value: quotes stripped, quoted-pairs unescaped,
     * split on whitespace (RFC 8288 relation lists are space-separated).
     */
    private static List<String> parseRelations(String rawValue) {
      String value = rawValue;
      if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
        StringBuilder unescaped = new StringBuilder();
        boolean escaped = false;
        for (int i = 1; i < value.length() - 1; i++) {
          char c = value.charAt(i);
          if (escaped) {
            unescaped.append(c);
            escaped = false;
          } else if (c == '\\') {
            escaped = true;
          } else {
            unescaped.append(c);
          }
        }
        value = unescaped.toString();
      }
      List<String> relations = new ArrayList<>();
      for (String token : value.split("\\s+")) {
        if (!token.isEmpty()) {
          relations.add(token);
        }
      }
      return relations;
    }

    /** Output stream that normalizes before every write, flush and close. */
    private final class CorrectingOutputStream extends ServletOutputStream {

      private final ServletOutputStream delegate;

      CorrectingOutputStream(ServletOutputStream delegate) {
        this.delegate = delegate;
      }

      @Override
      public void write(int b) throws IOException {
        correct();
        delegate.write(b);
      }

      @Override
      public void write(byte[] b, int off, int len) throws IOException {
        correct();
        delegate.write(b, off, len);
      }

      @Override
      public void flush() throws IOException {
        correct();
        delegate.flush();
      }

      @Override
      public void close() throws IOException {
        correct();
        delegate.close();
      }

      @Override
      public boolean isReady() {
        return delegate.isReady();
      }

      @Override
      public void setWriteListener(WriteListener writeListener) {
        delegate.setWriteListener(writeListener);
      }
    }

    /** Writer that normalizes before every write, flush and close. */
    private final class CorrectingWriter extends FilterWriter {

      CorrectingWriter(Writer delegate) {
        super(delegate);
      }

      @Override
      public void write(int c) throws IOException {
        correct();
        super.write(c);
      }

      @Override
      public void write(char[] cbuf, int off, int len) throws IOException {
        correct();
        super.write(cbuf, off, len);
      }

      @Override
      public void write(String str, int off, int len) throws IOException {
        correct();
        super.write(str, off, len);
      }

      @Override
      public void flush() throws IOException {
        correct();
        super.flush();
      }

      @Override
      public void close() throws IOException {
        correct();
        super.close();
      }
    }
  }
}
