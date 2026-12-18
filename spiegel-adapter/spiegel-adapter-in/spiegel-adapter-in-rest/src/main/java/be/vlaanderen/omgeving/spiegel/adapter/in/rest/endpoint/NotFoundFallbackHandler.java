package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * Fallback for requests that match no endpoint: a {@code 404} problem response (RFC 9457) with the
 * stable type {@code not-found} for {@code GET} and {@code HEAD} (FR-4, AC-1.4, AC-1.6, AC-1.7,
 * AC-2.8), and a {@code 405} problem with type {@code method-not-allowed} and {@code Allow: GET,
 * HEAD} for every other method (AC-4.6), without querying any data source. Every problem carries
 * the request identifier as {@code instance} (AC-4.1). Registered as the least specific route for
 * all methods, so every configured endpoint wins over it.
 */
public class NotFoundFallbackHandler {

  private final org.thymeleaf.spring6.SpringTemplateEngine templateEngine;

  public NotFoundFallbackHandler(org.thymeleaf.spring6.SpringTemplateEngine templateEngine) {
    this.templateEngine = templateEngine;
  }

  /** The problem type of a {@code 404} (FR-4). */
  public static final URI NOT_FOUND_TYPE = URI.create("https://w3id.org/spiegel/problem/not-found");

  /** The problem type of a {@code 405} (FR-4). */
  public static final URI METHOD_NOT_ALLOWED_TYPE =
      URI.create("https://w3id.org/spiegel/problem/method-not-allowed");

  /** The methods the endpoints of feature 001 allow (AC-4.6). */
  public static final String ALLOWED_METHODS = "GET, HEAD";

  /**
   * Answers a request that no endpoint matched.
   *
   * @param request the incoming request
   * @return the {@code 404} problem response for {@code GET} and {@code HEAD}, the {@code 405}
   *     problem response with {@code Allow: GET, HEAD} for every other method
   */
  public ResponseEntity<?> handle(HttpServletRequest request) {
    if (be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.HtmlErrorPages.prefersHtml(
        request)) {
      boolean get =
          HttpMethod.GET.matches(request.getMethod())
              || HttpMethod.HEAD.matches(request.getMethod());
      return be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.HtmlErrorPages.render(
          templateEngine,
          request,
          get ? HttpStatus.NOT_FOUND : HttpStatus.METHOD_NOT_ALLOWED,
          get ? "Not Found" : "Method Not Allowed",
          get ? "No endpoint matches this request" : "Only GET and HEAD requests are allowed",
          RequestIdFilter.instanceOf(request).toString());
    }
    String method = request.getMethod();
    if (HttpMethod.GET.matches(method) || HttpMethod.HEAD.matches(method)) {
      return notFound(request);
    }
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.METHOD_NOT_ALLOWED, "Only GET and HEAD requests are allowed");
    problem.setType(METHOD_NOT_ALLOWED_TYPE);
    problem.setTitle("Method Not Allowed");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.ALLOW, ALLOWED_METHODS)
        .body(problem);
  }

  /**
   * Answers a {@code GET} or {@code HEAD} request that no endpoint matched.
   *
   * @param request the incoming request
   * @return the {@code 404} problem response
   */
  private ResponseEntity<ProblemDetail> notFound(HttpServletRequest request) {
    return notFoundResponse(request);
  }

  /**
   * The {@code 404} problem response for a request that no endpoint or file matched, reused by the
   * {@code static} endpoint kind for a missing file (FR-4).
   *
   * @param request the incoming request
   * @return the {@code 404} problem response with the stable {@code not-found} type
   */
  static ResponseEntity<ProblemDetail> notFoundResponse(HttpServletRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No endpoint matches this request");
    problem.setType(NOT_FOUND_TYPE);
    problem.setTitle("Not Found");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
