package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.model.exception.InvalidQueryBindingException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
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
 * Turns the content negotiation failures of feature 001 story 3 into problem responses (RFC 9457,
 * FR-4, ADR 0016): a {@code 406} with type {@code not-acceptable} when no offered format can be
 * served, and a {@code 400} with type {@code invalid-request} when the request itself is faulty. A
 * {@code 406} that depended on the {@code Accept} header carries {@code Vary: Accept} (FR-4). Every
 * problem carries the request identifier as {@code instance} (AC-4.1). The advice runs before
 * Spring Boot's own problem details handler.
 *
 * <p>Since follow-up A5 of the feature 087 security review it also answers a request value that
 * cannot be bound into the query template ({@link InvalidQueryBindingException}) with the same
 * {@code 400} {@code invalid-request} problem, where that failure previously surfaced as an
 * untranslated {@code ARQException} answered with a {@code 500}.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ContentNegotiationProblemHandler {

  /** The problem type of a {@code 406} (FR-4). */
  public static final URI NOT_ACCEPTABLE_TYPE =
      URI.create("https://w3id.org/spiegel/problem/not-acceptable");

  /** The problem type of a {@code 400} (FR-4). */
  public static final URI INVALID_REQUEST_TYPE =
      URI.create("https://w3id.org/spiegel/problem/invalid-request");

  @ExceptionHandler(NotAcceptableException.class)
  public ResponseEntity<ProblemDetail> handleNotAcceptable(
      NotAcceptableException exception, HttpServletRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_ACCEPTABLE, exception.getMessage());
    problem.setType(NOT_ACCEPTABLE_TYPE);
    problem.setTitle("Not Acceptable");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    ResponseEntity.BodyBuilder response =
        ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON);
    if (exception.isAcceptDependent()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT);
    }
    return response.body(problem);
  }

  @ExceptionHandler(InvalidRequestException.class)
  public ResponseEntity<ProblemDetail> handleInvalidRequest(
      InvalidRequestException exception, HttpServletRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    problem.setType(INVALID_REQUEST_TYPE);
    problem.setTitle("Bad Request");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }

  /**
   * A request value that cannot be bound into the query template is a client error, answered {@code
   * 400} with type {@code invalid-request} (feature 087 security review, follow-up A5): the SPARQL
   * endpoint adapter's parameterized substitution refused the term — Jena's injection guard, for
   * example a {@code >} in a client path segment bound as an IRI — so the query is never parsed or
   * run. This is not a failure of the data source and not an internal error; the refused value and
   * the query text stay out of the response (AC-4.9), the detail being the generic message the
   * adapter raised, never the guard's own text.
   */
  @ExceptionHandler(InvalidQueryBindingException.class)
  public ResponseEntity<ProblemDetail> handleInvalidQueryBinding(
      InvalidQueryBindingException exception, HttpServletRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    problem.setType(INVALID_REQUEST_TYPE);
    problem.setTitle("Bad Request");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
