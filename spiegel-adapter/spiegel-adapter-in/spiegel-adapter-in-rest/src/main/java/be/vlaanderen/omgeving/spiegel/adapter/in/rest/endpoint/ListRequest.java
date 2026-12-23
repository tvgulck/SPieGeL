package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * A parsed list request on a document URI (ADR 0015, decision 3): the reserved query parameters
 * {@code _property}, {@code _inverse} and {@code _page}.
 *
 * <ul>
 *   <li>{@code _property=<prefixed name>} asks for the values of one large property of the
 *       document's resource; only properties the tenant declares large are answered (the handler
 *       checks that against the tenant configuration).
 *   <li>{@code _inverse=<prefixed name>} asks for the resources that refer to the resource through
 *       one predicate; bare {@code _inverse} asks for the overview of all incoming predicates, with
 *       a count each.
 *   <li>{@code _page=N} is the 1-based page number, {@code 1} by default.
 *   <li>{@code _search=keyword} (feature 041, FR-HTML-05) filters the members of a {@code
 *       _property} or {@code _inverse=<predicate>} list by their label: case-insensitive {@code
 *       CONTAINS}. Blank is no search. The bare {@code _inverse} overview lists predicates, not
 *       labelled members, so it ignores the keyword.
 * </ul>
 *
 * <p>The list's URI is the document URI plus these parameters in a canonical form: {@code
 * _property} or {@code _inverse} first, then {@code _search} when present (percent-encoded, because
 * a keyword holds arbitrary text), then {@code _page} when it is greater than one, e.g. {@code
 * /doc/collectie/dossier?_property=co:element&_search=benzeen&_page=2}. Values are prefixed names,
 * which need no percent-encoding in a query string; the keyword does.
 *
 * @param property the {@code _property} value, or {@code null} when the request has none
 * @param inverse the {@code _inverse} value, empty for the bare overview, or {@code null} when the
 *     request has none
 * @param page the 1-based {@code _page} value, {@code 1} by default
 * @param search the trimmed {@code _search} keyword, or {@code null} when the request has none (or
 *     a blank one)
 */
public record ListRequest(String property, String inverse, int page, String search) {

  /** A prefixed name as the {@code _inverse} value must be shaped: {@code prefix:local}. */
  private static final Pattern PREFIXED_NAME =
      Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]*:[A-Za-z0-9_][A-Za-z0-9_.-]*$");

  /**
   * Parses the list parameters of the request.
   *
   * @param request the incoming request
   * @return the list request, or {@code null} when the request carries neither {@code _property}
   *     nor {@code _inverse}, so it is a plain description request
   * @throws InvalidRequestException when {@code _property} and {@code _inverse} are combined, when
   *     the {@code _inverse} value is not a prefixed name, or when {@code _page} is not a positive
   *     integer
   */
  public static ListRequest of(HttpServletRequest request) {
    String property = request.getParameter("_property");
    String inverse = request.getParameter("_inverse");
    if (property == null && inverse == null) {
      return null;
    }
    if (property != null && inverse != null) {
      throw new InvalidRequestException(
          "The _property and _inverse parameters cannot be combined in one list request");
    }
    if (inverse != null && !inverse.isEmpty() && !PREFIXED_NAME.matcher(inverse).matches()) {
      throw new InvalidRequestException(
          "The _inverse parameter must be a prefixed name such as imjv:stof: " + inverse);
    }
    return new ListRequest(
        property,
        inverse,
        pageOf(request.getParameter("_page")),
        searchOf(request.getParameter("_search")));
  }

  /**
   * The {@code _search} keyword: trimmed, and {@code null} when absent or blank, so a blank keyword
   * is no search at all. The keyword is untrusted input; it reaches the store only as an escaped
   * string literal (the SPARQL side binds it as a plain literal and substitutes it parameterized),
   * never as query text.
   */
  private static String searchOf(String searchParameter) {
    if (searchParameter == null) {
      return null;
    }
    String trimmed = searchParameter.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  /**
   * Parses a page-only list request (FR-EP-06, feature 042): the {@code _page} parameter of a
   * collection endpoint that lists a configured query's results, where the listing — not a {@code
   * _property} or {@code _inverse} parameter — makes the request a list.
   *
   * @param request the incoming request
   * @return the list request with only its page set
   * @throws InvalidRequestException when {@code _page} is not a positive integer
   */
  public static ListRequest ofPage(HttpServletRequest request) {
    return new ListRequest(null, null, pageOf(request.getParameter("_page")), null);
  }

  private static int pageOf(String pageParameter) {
    if (pageParameter == null || pageParameter.isBlank()) {
      return 1;
    }
    int page;
    try {
      page = Integer.parseInt(pageParameter.trim());
    } catch (NumberFormatException exception) {
      throw new InvalidRequestException(
          "The _page parameter must be a positive integer: " + pageParameter);
    }
    if (page < 1) {
      throw new InvalidRequestException(
          "The _page parameter must be a positive integer: " + pageParameter);
    }
    return page;
  }

  /**
   * Whether this is a list request at all, i.e. it carries {@code _property} or {@code _inverse}.
   */
  public boolean isList() {
    return property != null || inverse != null;
  }

  /**
   * The canonical query string of this list, without the leading {@code ?}: {@code _property} or
   * {@code _inverse} first, then {@code _search} when present, then {@code _page} when greater than
   * one.
   */
  public String query() {
    return query(page);
  }

  /**
   * The canonical query string of the list at another page.
   *
   * @param page the 1-based page number
   */
  public String query(int page) {
    StringBuilder query = new StringBuilder();
    if (property != null) {
      query.append("_property=").append(property);
    }
    if (inverse != null) {
      if (query.length() > 0) {
        query.append('&');
      }
      if (inverse.isEmpty()) {
        query.append("_inverse");
      } else {
        query.append("_inverse=").append(inverse);
      }
    }
    if (search != null) {
      if (query.length() > 0) {
        query.append('&');
      }
      // A keyword holds arbitrary text, so it is percent-encoded; the prefixed names above are
      // not. The pagination links built from this query string keep the search (feature 041).
      query.append("_search=").append(URLEncoder.encode(search, StandardCharsets.UTF_8));
    }
    if (page > 1) {
      if (query.length() > 0) {
        query.append('&');
      }
      query.append("_page=").append(page);
    }
    return query.toString();
  }

  /**
   * Whether this list has labelled members a keyword can filter (feature 041): a {@code _property}
   * list or an {@code _inverse=<predicate>} list. The bare {@code _inverse} overview lists
   * predicates, not labelled members, so it ignores {@code _search}.
   */
  public boolean isSearchable() {
    return property != null || (inverse != null && !inverse.isEmpty());
  }

  /**
   * The URI of this list: the document URI plus the canonical query string of this page.
   *
   * @param documentUri the document URI, without query string
   */
  public String uri(String documentUri) {
    return uri(documentUri, page);
  }

  /**
   * The URI of the list at another page: the document URI plus the canonical query string of that
   * page (ADR 0015, decision 3); the document URI itself when the query string is empty, as on the
   * first page of a page-only list (FR-EP-06, feature 042).
   *
   * @param documentUri the document URI, without query string
   * @param page the 1-based page number
   */
  public String uri(String documentUri, int page) {
    String query = query(page);
    return query.isEmpty() ? documentUri : documentUri + "?" + query;
  }
}
