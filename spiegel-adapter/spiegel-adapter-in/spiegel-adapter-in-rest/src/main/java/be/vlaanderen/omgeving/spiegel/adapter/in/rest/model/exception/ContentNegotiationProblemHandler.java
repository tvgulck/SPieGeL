package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.InterfaceTexts;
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
import org.thymeleaf.spring6.SpringTemplateEngine;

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
 *
 * <p>Since feature 098 (ADR 0126) it also answers a rejected list parameter of a query collection
 * ({@link InvalidListParameterException}) — for a machine client with the <em>unchanged</em> {@code
 * 400} {@code invalid-request} problem and its technical detail, and for an HTML-preferring client
 * with a friendly {@code 400} error page whose message is the interface text of the refusal reason
 * in the negotiated page language. The handler for the subtype sits in <em>this</em> advice, not in
 * a new one: Spring compares exception specificity only within one advice, so the deterministic
 * advice routing the unknown-document investigation fixed is untouched, and the plain {@link
 * InvalidRequestException} handler below keeps answering every other bad request (a bad {@code
 * _page}, for example) exactly as before.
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

  private final SpringTemplateEngine templateEngine;

  public ContentNegotiationProblemHandler(SpringTemplateEngine templateEngine) {
    this.templateEngine = templateEngine;
  }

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
   * A rejected list parameter of a query collection (feature 098, ADR 0126): a machine client gets
   * the unchanged {@code 400} problem of type {@code invalid-request} with the technical detail —
   * the subtype <em>is</em> an {@link InvalidRequestException}, so every feature 087 machine
   * contract and AC-4.x test is preserved — and an HTML-preferring client ({@link
   * HtmlErrorPages#prefersHtml}) gets a friendly {@code 400} {@code text/html} error page with the
   * translated interface text of the {@link InvalidListParameterException.Reason} plus the request
   * identifier. The status is 400 in both branches; the friendly texts are deliberately generic and
   * embed no client value, so nothing is reflected into the HTML.
   */
  @ExceptionHandler(InvalidListParameterException.class)
  public ResponseEntity<?> handleInvalidListParameter(
      InvalidListParameterException exception, HttpServletRequest request) {
    if (HtmlErrorPages.prefersHtml(request)) {
      return HtmlErrorPages.renderWithInterfaceText(
          templateEngine,
          request,
          HttpStatus.BAD_REQUEST,
          "Bad Request",
          friendlyTextKeyOf(exception.reason()),
          RequestIdFilter.instanceOf(request).toString());
    }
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
   * The interface-text key of the friendly message for a refusal reason (feature 098, ADR 0126). An
   * unknown prefix in an {@code iri} filter value is presented as an invalid value: the value does
   * not match the field's type, which is what the visitor needs to know.
   */
  private static String friendlyTextKeyOf(InvalidListParameterException.Reason reason) {
    return switch (reason) {
      case UNKNOWN_FILTER -> InterfaceTexts.LIST_ERROR_UNKNOWN_FILTER;
      case UNKNOWN_SORT -> InterfaceTexts.LIST_ERROR_UNKNOWN_SORT;
      case REPEATED_FILTER -> InterfaceTexts.LIST_ERROR_REPEATED_FILTER;
      case REPEATED_SORT -> InterfaceTexts.LIST_ERROR_REPEATED_SORT;
      case INVALID_FILTER_VALUE, UNKNOWN_PREFIX -> InterfaceTexts.LIST_ERROR_INVALID_VALUE;
      case NOT_CONFIGURED -> InterfaceTexts.LIST_ERROR_NOT_CONFIGURED;
      case SEARCH_NOT_ENABLED -> InterfaceTexts.LIST_ERROR_SEARCH_NOT_ENABLED;
    };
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
