package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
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
}
