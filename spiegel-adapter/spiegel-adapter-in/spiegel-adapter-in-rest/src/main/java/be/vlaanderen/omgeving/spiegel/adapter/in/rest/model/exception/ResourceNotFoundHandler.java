package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.NotFoundFallbackHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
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
 *
 * <p>The explicit order makes the exception routing deterministic (follow-up of the
 * unknown-document investigation): Spring resolves an exception across {@code @ControllerAdvice}
 * beans in advice order, not by exception specificity, so without this order the unordered
 * catch-all of {@link ProblemDetailAdvice} shadows this handler whenever that advice is discovered
 * first — the component-scan order of the full boot, where every unknown resource answered 500
 * instead of 404. This handler runs after {@link ContentNegotiationProblemHandler} (highest
 * precedence) and before the {@link ProblemDetailAdvice} catch-all (lowest precedence), whatever
 * the scan or import order.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class ResourceNotFoundHandler {

  private final org.thymeleaf.spring6.SpringTemplateEngine templateEngine;

  public ResourceNotFoundHandler(org.thymeleaf.spring6.SpringTemplateEngine templateEngine) {
    this.templateEngine = templateEngine;
  }

  @ExceptionHandler(ResourceNotFoundException.class)
  public ResponseEntity<?> handle(ResourceNotFoundException exception, HttpServletRequest request) {
    if (HtmlErrorPages.prefersHtml(request)) {
      return HtmlErrorPages.render(
          templateEngine,
          request,
          HttpStatus.NOT_FOUND,
          "Not Found",
          exception.getMessage(),
          RequestIdFilter.instanceOf(request).toString());
    }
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
