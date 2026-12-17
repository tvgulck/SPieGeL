package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.NotFoundFallbackHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns {@link ResourceNotFoundException} into a {@code 404} problem response (RFC 9457) with the
 * same stable type as the fallback handler, and the request identifier as {@code instance} (FR-4,
 * AC-2.6, AC-4.1).
 */
@RestControllerAdvice
public class ResourceNotFoundHandler {

  @ExceptionHandler(ResourceNotFoundException.class)
  public ResponseEntity<ProblemDetail> handle(
      ResourceNotFoundException exception, HttpServletRequest request) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
    problem.setType(NotFoundFallbackHandler.NOT_FOUND_TYPE);
    problem.setTitle("Not Found");
    problem.setInstance(RequestIdFilter.instanceOf(request));
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
