package be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception;

/**
 * A {@code uri} parameter that cannot be honoured as sent (ADR 0121, feature 093). Answered as the
 * existing {@code 400} problem with type {@code invalid-request} (FR-4), like every other bad
 * request; the {@link Kind} gives each violation a stable detail message. Deliberate reading,
 * documented in ADR 0121's implementation note: the kinds share the existing problem type instead
 * of each getting a problem type of their own.
 */
public class InvalidResourceUriException extends InvalidRequestException {

  /** The violation kinds of the {@code uri} parameter (ADR 0121, decisions 2-5). */
  public enum Kind {
    MISSING,
    REPEATED,
    EMPTY,
    TOO_LONG,
    INVALID_URI,
    NOT_ABSOLUTE,
    NO_PATH,
    BAD_SCHEME,
    USERINFO,
    OUTSIDE_ALLOWLIST,
    LIST_COMBINATION
  }

  private final Kind kind;

  public InvalidResourceUriException(Kind kind, String parameter) {
    super(message(kind, parameter));
    this.kind = kind;
  }

  public Kind kind() {
    return kind;
  }

  private static String message(Kind kind, String parameter) {
    return switch (kind) {
      case MISSING ->
          "The uri parameter is required on an endpoint with the uri-parameter resolver";
      case REPEATED -> "The uri parameter may appear only once";
      case EMPTY -> "The uri parameter must not be blank";
      case TOO_LONG -> "The uri parameter exceeds the bound of 2048 characters";
      case INVALID_URI -> "The uri parameter is not a valid URI as sent";
      case NOT_ABSOLUTE -> "The uri parameter must be an absolute URI with a host";
      case NO_PATH ->
          "The uri parameter must include a path after the host (a bare authority cannot be"
              + " split into namespace, pad and localid)";
      case BAD_SCHEME ->
          "The uri parameter must use https (http only when the tenant base itself is http)";
      case USERINFO -> "The uri parameter must not contain userinfo";
      case OUTSIDE_ALLOWLIST -> "The uri parameter is outside the endpoint's accept allowlist";
      case LIST_COMBINATION -> "The uri parameter cannot be combined with " + parameter;
    };
  }
}
