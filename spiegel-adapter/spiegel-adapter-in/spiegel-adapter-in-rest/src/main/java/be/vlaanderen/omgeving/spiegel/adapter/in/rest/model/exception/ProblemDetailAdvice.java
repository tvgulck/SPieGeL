package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.QueryPolicy;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns the failures of the data source and of SPieGeL itself into problem responses (RFC 9457,
 * FR-4, ADR 0016): a {@code 502} with type {@code source-error} when the data source errors
 * (AC-4.2), a {@code 504} with type {@code source-timeout} when it does not answer within the
 * time-out (AC-4.3), and a {@code 500} with type {@code internal-error} for any other unexpected
 * exception (AC-4.8). Every body carries the request identifier as {@code instance} in {@code
 * urn:uuid:} form (AC-4.1) and every {@code 5xx} carries {@code Cache-Control: no-store} (AC-4.5,
 * AC-4.8). No body contains the data source's message, a query text or a stack trace: the cause is
 * only logged, under the request identifier (AC-4.2, AC-4.9).
 *
 * <p>The explicit lowest precedence makes the exception routing deterministic (follow-up of the
 * unknown-document investigation): Spring resolves an exception across {@code @ControllerAdvice}
 * beans in advice order, not by exception specificity, so the catch-all {@link
 * #handleUnexpected(Exception, HttpServletRequest)} must come last — after {@link
 * ContentNegotiationProblemHandler} (highest precedence) and after every specific handler such as
 * {@link ResourceNotFoundHandler} — whatever the component-scan or test-import order. Without this
 * order an unordered catch-all discovered before a specific handler shadows it, and every unknown
 * resource answered 500 instead of 404 in the full boot.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class ProblemDetailAdvice {

  /** The problem type of a {@code 502} (FR-4). */
  public static final URI SOURCE_ERROR_TYPE =
      URI.create("https://w3id.org/spiegel/problem/source-error");

  /** The problem type of a {@code 504} (FR-4). */
  public static final URI SOURCE_TIMEOUT_TYPE =
      URI.create("https://w3id.org/spiegel/problem/source-timeout");

  /** The problem type of a {@code 500} (FR-4). */
  public static final URI INTERNAL_ERROR_TYPE =
      URI.create("https://w3id.org/spiegel/problem/internal-error");

  private static final Logger log = LoggerFactory.getLogger(ProblemDetailAdvice.class);

  private final org.thymeleaf.spring6.SpringTemplateEngine templateEngine;

  public ProblemDetailAdvice(org.thymeleaf.spring6.SpringTemplateEngine templateEngine) {
    this.templateEngine = templateEngine;
  }

  @ExceptionHandler(SourceException.class)
  public ResponseEntity<?> handleSourceError(
      SourceException exception, HttpServletRequest request) {
    if (HtmlErrorPages.prefersHtml(request)) {
      return HtmlErrorPages.render(
          templateEngine,
          request,
          HttpStatus.BAD_GATEWAY,
          "Bad Gateway",
          "The data source answered with an error",
          RequestIdFilter.instanceOf(request).toString());
    }
    String requestId = RequestIdFilter.requestIdOf(request);
    // The data source's message, a query text and the stack trace stay in the log only (AC-4.2).
    log.error("Request {} failed: the data source answered with an error", requestId, exception);
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.BAD_GATEWAY, "The data source answered with an error");
    problem.setType(SOURCE_ERROR_TYPE);
    problem.setTitle("Bad Gateway");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(problem);
  }

  @ExceptionHandler(SourceTimeoutException.class)
  public ResponseEntity<?> handleSourceTimeout(
      SourceTimeoutException exception, HttpServletRequest request) {
    if (HtmlErrorPages.prefersHtml(request)) {
      return HtmlErrorPages.render(
          templateEngine,
          request,
          HttpStatus.GATEWAY_TIMEOUT,
          "Gateway Timeout",
          "The data source did not answer within the time-out",
          RequestIdFilter.instanceOf(request).toString());
    }
    String requestId = RequestIdFilter.requestIdOf(request);
    log.error(
        "Request {} failed: the data source did not answer within the time-out",
        requestId,
        exception);
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.GATEWAY_TIMEOUT, "The data source did not answer within the time-out");
    problem.setType(SOURCE_TIMEOUT_TYPE);
    problem.setTitle("Gateway Timeout");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(problem);
  }

  /**
   * A caller's query that breaks the query policy (ADR 0011) is refused with {@code 400} before it
   * reaches a store; the browser gets the HTML error page (FR-CN-10).
   */
  @ExceptionHandler(QueryPolicy.QueryViolation.class)
  public ResponseEntity<?> handleQueryViolation(
      QueryPolicy.QueryViolation exception, HttpServletRequest request) {
    if (HtmlErrorPages.prefersHtml(request)) {
      return HtmlErrorPages.render(
          templateEngine,
          request,
          HttpStatus.BAD_REQUEST,
          "Bad Request",
          exception.getMessage(),
          RequestIdFilter.instanceOf(request).toString());
    }
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    problem.setType(URI.create("https://w3id.org/spiegel/problem/query-policy-violation"));
    problem.setTitle("Bad Request");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<?> handleUnexpected(Exception exception, HttpServletRequest request) {
    if (HtmlErrorPages.prefersHtml(request)) {
      return HtmlErrorPages.render(
          templateEngine,
          request,
          HttpStatus.INTERNAL_SERVER_ERROR,
          "Internal Server Error",
          "An unexpected error occurred.",
          RequestIdFilter.instanceOf(request).toString());
    }
    String requestId = RequestIdFilter.requestIdOf(request);
    // A generic title and no detail: the cause is only in the log, under the request identifier
    // (AC-4.8, ADR 0016 decision 3).
    log.error("Request {} failed with an unexpected error", requestId, exception);
    ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
    problem.setType(INTERNAL_ERROR_TYPE);
    problem.setTitle("Internal Server Error");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .header(HttpHeaders.CACHE_CONTROL, "no-store")
        .body(problem);
  }
}
