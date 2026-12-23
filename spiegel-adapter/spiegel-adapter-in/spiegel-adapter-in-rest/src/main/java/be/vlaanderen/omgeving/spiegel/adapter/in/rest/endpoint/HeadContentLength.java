package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotWritableException;

/**
 * FR-CN-09 (feature 039): a HEAD response carries the same {@code Content-Length} as the
 * corresponding GET response (RFC 9110, §9.3.2) and an empty body. The handlers detect a HEAD
 * request with {@link HttpMethod#HEAD} — the mechanism AC-3.10 introduced — and answer through this
 * helper: the GET body is serialised once, its length becomes the {@code Content-Length} of the
 * response, and a HEAD gets an empty body with that same header. The header is set on the GET as
 * well, so a HEAD and its GET always agree, also where the servlet container would otherwise answer
 * a GET with a chunked body and no {@code Content-Length} at all.
 */
public final class HeadContentLength {

  private HeadContentLength() {}

  /**
   * Answers the request with the GET body and its {@code Content-Length}, or — for a HEAD request —
   * with an empty body and that same {@code Content-Length}.
   *
   * @param response the response under construction, its status, content type and other headers
   *     already set
   * @param request the request, to detect a HEAD
   * @param body the GET body
   * @return the response to return from the handler
   */
  public static ResponseEntity<?> respond(
      ResponseEntity.BodyBuilder response, HttpServletRequest request, byte[] body) {
    response.header(HttpHeaders.CONTENT_LENGTH, Long.toString(body.length));
    if (HttpMethod.HEAD.matches(request.getMethod())) {
      return response.body(null);
    }
    return response.body(body);
  }

  /**
   * As {@link #respond(ResponseEntity.BodyBuilder, HttpServletRequest, byte[])}, for a textual
   * body, encoded as UTF-8 — the encoding the string message converter writes it in.
   */
  public static ResponseEntity<?> respond(
      ResponseEntity.BodyBuilder response, HttpServletRequest request, String body) {
    return respond(response, request, body.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * As {@link #respond(ResponseEntity.BodyBuilder, HttpServletRequest, byte[])}, for a Jena model,
   * serialised in the language of the response's content type — the same serialisation the Jena
   * model message converter writes for a GET.
   *
   * <p>A content type that no offered format matches — the plain {@code application/json} variant
   * of FR-CN-11 on an endpoint that serves the model itself — is left to the message converters,
   * exactly as before this helper: a GET keeps its model body, a HEAD an empty one.
   */
  public static ResponseEntity<?> respond(
      ResponseEntity.BodyBuilder response,
      HttpServletRequest request,
      Model model,
      MediaType contentType) {
    Lang lang;
    try {
      lang = RdfFormat.langOf(contentType);
    } catch (HttpMessageNotWritableException noOfferedFormat) {
      if (HttpMethod.HEAD.matches(request.getMethod())) {
        return response.body(null);
      }
      return response.body(model);
    }
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    RDFDataMgr.write(buffer, model, lang);
    return respond(response, request, buffer.toByteArray());
  }
}
