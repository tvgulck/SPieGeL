package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterSortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidListParameterException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidListParameterException.Reason;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Enumeration;
import java.util.Map;
import java.util.TreeMap;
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
 *   <li>{@code _filter.<name>=<value>} and {@code _sort=<name>} (feature 087, FR-EP-06, ADR 0115)
 *       filter and sort a <em>query collection</em> — a {@code collection} endpoint with its own
 *       configured query — by the fields its {@code filter-sort} configuration declares. They are
 *       parsed only by {@link #ofQueryCollection}; on every other list they do not apply.
 * </ul>
 *
 * <p>The list's URI is the document URI plus these parameters in a canonical form: {@code
 * _property} or {@code _inverse} first, then the {@code _filter.*} parameters (names sorted, values
 * percent-encoded), then {@code _search} when present (percent-encoded, because a keyword holds
 * arbitrary text), then {@code _sort}, then {@code _page} when it is greater than one, e.g. {@code
 * /doc/collectie/dossier?_property=co:element&_search=benzeen&_page=2} or {@code
 * /collection/emissions?_filter.year=2024&_sort=-date&_page=2}. Values are prefixed names, which
 * need no percent-encoding in a query string; the keyword and the filter values do.
 *
 * @param property the {@code _property} value, or {@code null} when the request has none
 * @param inverse the {@code _inverse} value, empty for the bare overview, or {@code null} when the
 *     request has none
 * @param page the 1-based {@code _page} value, {@code 1} by default
 * @param search the trimmed {@code _search} keyword, or {@code null} when the request has none (or
 *     a blank one)
 * @param sort the requested {@code _sort} name with its optional leading {@code -} (reversed
 *     direction), or the applied {@code default-sort} when the request carries none, or {@code
 *     null} when the endpoint configures no sorts (feature 087). Appended at the END of the record,
 *     per the insertion-position rule
 * @param filters the {@code _filter.<name>} values by configured filter name, raw as the client
 *     sent them; empty when the request has none (feature 087). Appended at the END of the record,
 *     per the insertion-position rule
 */
public record ListRequest(
    String property,
    String inverse,
    int page,
    String search,
    String sort,
    Map<String, String> filters) {

  /** A prefixed name as the {@code _inverse} value must be shaped: {@code prefix:local}. */
  static final Pattern PREFIXED_NAME =
      Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]*:[A-Za-z0-9_][A-Za-z0-9_.-]*$");

  /** The query-parameter prefix of a filter on a query collection (feature 087). */
  static final String FILTER_PREFIX = "_filter.";

  public ListRequest {
    if (filters == null) {
      filters = Map.of();
    }
  }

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
        searchOf(request.getParameter("_search")),
        null,
        Map.of());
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
    return new ListRequest(null, null, pageOf(request.getParameter("_page")), null, null, Map.of());
  }

  /**
   * Parses the list request of a query collection (FR-EP-06, feature 087, ADR 0115; feature 098,
   * ADR 0126): {@code _page} as on every list, {@code _search} only when the endpoint explicitly
   * enables search, plus the {@code _filter.<name>} and {@code _sort} parameters the endpoint's
   * {@code filter-sort} configuration declares. The reserved {@code _filter.}, {@code _sort} and
   * {@code _search} namespace is strict: an unknown filter or sort name, a filter or sort parameter
   * on an endpoint that configures none, a repeated {@code _filter.<name>} or {@code _sort}, a
   * value that fails its datatype's lexical check, or a keyword on an endpoint without an enabled
   * search answers {@link InvalidListParameterException} — a subtype of {@link
   * InvalidRequestException}, so the machine answer stays the 400 problem of type {@code
   * invalid-request} (FR-4) while an HTML client gets a friendly error page (ADR 0126) — before any
   * query runs. A blank filter value, blank {@code _sort} or blank {@code _search} means the
   * parameter is absent.
   *
   * @param request the incoming request
   * @param endpoint the endpoint configuration, with its optional {@code filter-sort} group
   * @return the list request with the page, the keyword, the effective sort and the filter values
   * @throws InvalidListParameterException on any invalid list parameter
   */
  public static ListRequest ofQueryCollection(
      HttpServletRequest request, EndpointConfiguration endpoint) {
    FilterSortConfiguration filterSort = endpoint.filterSort();
    int page = pageOf(request.getParameter("_page"));
    String search = searchOfQueryCollection(request, filterSort);
    Map<String, String> filters = new TreeMap<>();
    Enumeration<String> parameterNames = request.getParameterNames();
    while (parameterNames.hasMoreElements()) {
      String parameterName = parameterNames.nextElement();
      if (!parameterName.startsWith(FILTER_PREFIX)) {
        continue;
      }
      String name = parameterName.substring(FILTER_PREFIX.length());
      FilterConfiguration filter = filterSort != null ? filterSort.filters().get(name) : null;
      if (filter == null) {
        // AC-4.1/AC-4.3: an unknown filter name, or a filter on an endpoint that configures none.
        throw new InvalidListParameterException(
            filterSort == null ? Reason.NOT_CONFIGURED : Reason.UNKNOWN_FILTER,
            "Unknown filter '"
                + name
                + "': this endpoint does not configure a filter by that name");
      }
      // AC-4.2: a repeated _filter.<name> answers 400.
      checkSingleValue(request, parameterName, Reason.REPEATED_FILTER);
      String value = request.getParameter(parameterName);
      if (value == null || value.isBlank()) {
        // AC-1.4: a blank filter value means the filter is absent, like a blank _search.
        continue;
      }
      value = value.trim();
      checkLexicalValue(name, value, filter.datatype());
      filters.put(name, value);
    }
    String sort = null;
    // Feature 098 (ADR 0126, decision 1): a repeated _sort answers 400 — until now the first value
    // silently won. Multi-field sort remains a non-goal.
    checkSingleValue(request, "_sort", Reason.REPEATED_SORT);
    String sortParameter = request.getParameter("_sort");
    if (sortParameter != null && !sortParameter.isBlank()) {
      sortParameter = sortParameter.trim();
      String name = sortParameter.startsWith("-") ? sortParameter.substring(1) : sortParameter;
      if (filterSort == null || !filterSort.sorts().containsKey(name)) {
        // AC-4.1/AC-4.3: an unknown sort name, or a sort on an endpoint that configures none.
        throw new InvalidListParameterException(
            filterSort == null ? Reason.NOT_CONFIGURED : Reason.UNKNOWN_SORT,
            "Unknown sort '" + name + "': this endpoint does not configure a sort by that name");
      }
      sort = sortParameter;
    } else if (filterSort != null && !filterSort.sorts().isEmpty()) {
      // AC-2.3: without a _sort parameter the configured default-sort applies.
      sort = filterSort.defaultSort();
    }
    return new ListRequest(null, null, page, search, sort, filters);
  }

  /**
   * The {@code _search} keyword of a query collection (feature 098, ADR 0126, decision 3): parsed
   * only when the endpoint explicitly enables search in its {@code filter-sort} group ({@code
   * search-enabled}). A present, non-blank keyword on an endpoint without an enabled search answers
   * 400 — a silently dropped keyword would mislead the client about what the list contains, the
   * same strict-namespace rationale ADR 0115 gives for {@code _filter.*} and {@code _sort}. A blank
   * keyword means absent, like on every list. The gating lives entirely here, so the handler's
   * {@code queryResource} needs no edit: with no keyword parsed, its existing {@code list.search()
   * != null} guard skips the variable.
   */
  private static String searchOfQueryCollection(
      HttpServletRequest request, FilterSortConfiguration filterSort) {
    String search = searchOf(request.getParameter("_search"));
    if (search != null && (filterSort == null || !filterSort.searchEnabled())) {
      throw new InvalidListParameterException(
          Reason.SEARCH_NOT_ENABLED,
          "The _search parameter requires a query collection with search-enabled: this endpoint"
              + " does not offer keyword search");
    }
    return search;
  }

  /**
   * Refuses a repeated list parameter: the parameter appears more than once in one request (feature
   * 087 for {@code _filter.<name>}; feature 098, decision 1, for {@code _sort}). Deliberately
   * isolated in one named method per the ADR 0126 seam record: a later multi-value filter or
   * multi-field sort feature relaxes exactly these checks, at a single point.
   */
  private static void checkSingleValue(
      HttpServletRequest request, String parameterName, Reason reason) {
    String[] values = request.getParameterValues(parameterName);
    if (values != null && values.length > 1) {
      throw new InvalidListParameterException(
          reason, "The " + parameterName + " parameter must not be repeated in one request");
    }
  }

  /**
   * The lexical check of a filter value against its configured datatype (AC-4.2): {@code integer}
   * parses as a long, {@code date} as an ISO local date, and {@code iri} is a prefixed name (which
   * the handler expands with the tenant's prefix map, an unknown prefix answering 400) or an
   * absolute IRI. A {@code string} value holds arbitrary text and is bound as an escaped plain
   * literal, so it needs no lexical check.
   *
   * @throws InvalidListParameterException {@link Reason#INVALID_FILTER_VALUE} on a mismatch
   */
  private static void checkLexicalValue(String name, String value, String datatype) {
    switch (datatype == null ? FilterConfiguration.DEFAULT_DATATYPE : datatype) {
      case "integer" -> {
        try {
          Long.parseLong(value);
        } catch (NumberFormatException exception) {
          throw new InvalidListParameterException(
              Reason.INVALID_FILTER_VALUE,
              "The _filter." + name + " value must be an integer: " + value);
        }
      }
      case "date" -> {
        try {
          LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
          throw new InvalidListParameterException(
              Reason.INVALID_FILTER_VALUE,
              "The _filter."
                  + name
                  + " value must be an ISO local date such as 2024-01-31: "
                  + value);
        }
      }
      case "iri" -> {
        if (!PREFIXED_NAME.matcher(value).matches() && !isAbsoluteIri(value)) {
          throw new InvalidListParameterException(
              Reason.INVALID_FILTER_VALUE,
              "The _filter."
                  + name
                  + " value must be a prefixed name or an absolute IRI: "
                  + value);
        }
      }
      default -> {
        // string: arbitrary text, bound as an escaped plain literal.
      }
    }
  }

  /** Whether the value is an absolute IRI (a scheme is present and the IRI parses). */
  private static boolean isAbsoluteIri(String value) {
    try {
      return URI.create(value).isAbsolute();
    } catch (IllegalArgumentException exception) {
      return false;
    }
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
   * {@code _inverse} first, then the {@code _filter.*} parameters (names sorted, values
   * percent-encoded), then {@code _search} when present, then {@code _sort}, then {@code _page}
   * when greater than one.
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
    // Feature 087 (AC-3.2): the filters first by sorted name, values percent-encoded because they
    // hold arbitrary text; the pagination links, alternates and cache key built from this query
    // string keep them.
    new TreeMap<>(filters)
        .forEach(
            (name, value) -> {
              if (query.length() > 0) {
                query.append('&');
              }
              query
                  .append(FILTER_PREFIX)
                  .append(name)
                  .append('=')
                  .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
            });
    if (search != null) {
      if (query.length() > 0) {
        query.append('&');
      }
      // A keyword holds arbitrary text, so it is percent-encoded; the prefixed names above are
      // not. The pagination links built from this query string keep the search (feature 041).
      query.append("_search=").append(URLEncoder.encode(search, StandardCharsets.UTF_8));
    }
    if (sort != null) {
      if (query.length() > 0) {
        query.append('&');
      }
      // The sort name matches [A-Za-z][A-Za-z0-9_-]* and the leading '-' is literal, so the value
      // needs no percent-encoding.
      query.append("_sort=").append(sort);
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
