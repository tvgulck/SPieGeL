package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import java.util.List;
import java.util.Map;

/**
 * The default SPARQL query templates of the profile {@code list} (ADR 0015, decisions 6 to 8). A
 * list request arrives through {@link QueryCatalog#lookupQueries} with the profile name {@code
 * list} and the variables of the resource in {@code SpResource.variables()}:
 *
 * <ul>
 *   <li>{@code property} — the full IRI of the property whose values are listed ({@code
 *       _property=co:element}); the web side resolves the tenant's prefixed name against its
 *       configuration (FR-SPARQL-03), so the templates receive a full IRI;
 *   <li>{@code inverse} — the full IRI of the predicate whose referring subjects are listed ({@code
 *       _inverse=imjv:stof}), or blank for the bare {@code _inverse} overview;
 *   <li>{@code collection} — the URI of the list itself, the resource's doc URI plus the query
 *       string;
 *   <li>{@code page} — the 1-based page number;
 *   <li>{@code pageSize} — the number of members per page;
 *   <li>{@code search} — the {@code _search} keyword of feature 041 (FR-HTML-05), present only when
 *       the request carries one; it selects the search variants of the templates below, which
 *       filter the members by their label before the paging window is applied.
 * </ul>
 *
 * <p>The resource IRI is bound as {@code ?resource}, as for every profile. The templates
 * additionally use {@code ?collection}, {@code ?property} and {@code ?inverse}, and the paging
 * window {@code ?listLimit}, {@code ?listOffset}, {@code ?pageSizeLimit}, {@code ?hasMoreLimit},
 * {@code ?hasMoreOffset} and the count ceiling {@code ?countCeiling}. Those are derived from {@code
 * page} and {@code pageSize} by {@code SparqlEndpointRepository} when it builds the binding map,
 * because the SPARQL grammar does not allow a variable in a {@code LIMIT} or {@code OFFSET} clause:
 * the repository substitutes the bindings into the template text before it parses the query, so
 * that a bound variable may stand in those positions.
 *
 * <p>Every template is a CONSTRUCT query, so that the repository can run the whole list as it runs
 * a description: the page queries emit one {@code hydra:member} triple and one label triple per
 * member, the has-more queries emit {@code ?collection spiegel:hasMore "true"} only when the extra
 * row exists, and the overview emits per incoming predicate {@code hydra:totalItems} when the count
 * is exact and a has-more marker when the count ran into the ceiling.
 *
 * <p>Feature 041 (FR-HTML-05) adds a search variant of the page and has-more templates of the
 * {@code _property} and {@code _inverse=<predicate>} lists, chosen when the request carries a
 * {@code search} variable: the member-selection subquery keeps only the members whose label
 * contains the keyword (case-insensitive {@code CONTAINS} over {@code LCASE}), before the paging
 * window, so the page and the has-more marker page over the same filtered set. The bare {@code
 * _inverse} overview lists predicates, not labelled members, so it has no search variant.
 */
public final class ListQueries {

  private ListQueries() {}

  /** The name of the profile that serves paged lists (ADR 0015, decision 1). */
  public static final String LIST_PROFILE = "list";

  /** Variable holding the full IRI of the listed property. */
  public static final String PROPERTY_VARIABLE = "property";

  /** Variable holding the full IRI of the listed inverse predicate; blank for the overview. */
  public static final String INVERSE_VARIABLE = "inverse";

  /** Variable holding the URI of the list itself (doc URI plus query string). */
  public static final String COLLECTION_VARIABLE = "collection";

  /** Variable holding the 1-based page number. */
  public static final String PAGE_VARIABLE = "page";

  /** Variable holding the number of members per page. */
  public static final String PAGE_SIZE_VARIABLE = "pageSize";

  /**
   * The ceiling up to which the count of the inverse overview is reported exactly (ADR 0015,
   * decision 8). Above it the overview carries a has-more marker instead of {@code
   * hydra:totalItems}.
   */
  public static final int COUNT_CEILING = 1000;

  /** The page used when a list request carries no {@code page} variable (ADR 0015, decision 7). */
  public static final int DEFAULT_PAGE = 1;

  /** The page size used when a list request carries no {@code pageSize} variable (decision 7). */
  public static final int DEFAULT_PAGE_SIZE = 100;

  /** Variable holding the {@code _search} keyword of feature 041 (FR-HTML-05). */
  public static final String SEARCH_VARIABLE = "search";

  private static final String PREFIXES =
      """
      PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
      PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
      PREFIX dct: <http://purl.org/dc/terms/>
      PREFIX hydra: <http://www.w3.org/ns/hydra/core#>
      PREFIX spiegel: <https://w3id.org/spiegel/ns/>
      """;

  /**
   * Chooses one label per member (ADR 0015, decision 6): the first of {@code rdfs:label}, {@code
   * skos:prefLabel} and {@code dct:title} that the member has, and within that predicate the
   * language {@code nl}, then {@code en}, then no language. The choice is a priority filter: the
   * label with the smallest key is kept, where the key orders the predicate first, then the
   * language, then the label text, so that the choice is deterministic and exactly one label
   * survives. A member without a label in one of those languages simply gets no label triple.
   */
  private static final String LABEL_OF_MEMBER =
      """
        OPTIONAL {
          {
            SELECT ?member (MIN(?candidateKey) AS ?bestKey)
            WHERE {
              ?member ?candidatePredicate ?candidate .
              FILTER(?candidatePredicate IN (rdfs:label, skos:prefLabel, dct:title))
              FILTER(LANG(?candidate) IN ("nl", "en", ""))
              BIND(CONCAT(
                STR(IF(?candidatePredicate = rdfs:label, 0, IF(?candidatePredicate = skos:prefLabel, 1, 2))),
                STR(IF(LANG(?candidate) = "nl", 0, IF(LANG(?candidate) = "en", 1, 2))),
                STR(?candidate)) AS ?candidateKey)
            }
            GROUP BY ?member
          }
          ?member ?labelPredicate ?label .
          FILTER(?labelPredicate IN (rdfs:label, skos:prefLabel, dct:title))
          FILTER(LANG(?label) IN ("nl", "en", ""))
          BIND(CONCAT(
            STR(IF(?labelPredicate = rdfs:label, 0, IF(?labelPredicate = skos:prefLabel, 1, 2))),
            STR(IF(LANG(?label) = "nl", 0, IF(LANG(?label) = "en", 1, 2))),
            STR(?label)) AS ?labelKey)
          FILTER(?labelKey = ?bestKey)
        }
      """;

  /**
   * The search filter of feature 041 (FR-HTML-05), for the member-selection subquery of a search
   * template: a member matches when one of its labels — {@code rdfs:label}, {@code skos:prefLabel}
   * or {@code dct:title}, in {@code nl}, {@code en} or without a language, the same labels the page
   * shows — contains the keyword, case-insensitively ({@code CONTAINS} over {@code LCASE}). The
   * keyword is the variable {@code ?search}, which the repository binds as a plain literal, so the
   * parameterized substitution escapes it and it cannot inject query syntax. The filter stands
   * before the paging window, so the page and the has-more marker page over the same filtered set;
   * a member without a label never matches a search.
   */
  private static String labelSearchFilter(String memberVariable) {
    return """
        ?%1$s ?labelPredicate ?label .
        FILTER(?labelPredicate IN (rdfs:label, skos:prefLabel, dct:title))
        FILTER(LANG(?label) IN ("nl", "en", ""))
        FILTER(CONTAINS(LCASE(?label), ?search))
        """
        .formatted(memberVariable);
  }

  /**
   * The page of a {@code _property} list: the objects of {@code ?resource ?property}, ordered by
   * IRI, fetched with {@code LIMIT ?listLimit OFFSET ?listOffset} — ADR 0015, decision 7 binds
   * {@code ?listLimit} to {@code pageSize + 1} — each with one label. Only the first {@code
   * pageSize} rows are emitted as members ({@code LIMIT ?pageSizeLimit}); the extra row is dropped
   * here and serves only as the has-more marker of the companion query. Emits the members of the
   * collection {@code ?collection}.
   */
  private static final String PROPERTY_PAGE =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection hydra:member ?member .
            ?member ?labelPredicate ?label .
          }
          WHERE {
            {
              SELECT ?member
              WHERE {
                {
                  SELECT DISTINCT ?member
                  WHERE {
                    ?resource ?property ?member .
                  }
                  ORDER BY ?member
                  LIMIT ?listLimit OFFSET ?listOffset
                }
              }
              ORDER BY ?member
              LIMIT ?pageSizeLimit
            }
          """
          + LABEL_OF_MEMBER
          + """
          }
          """;

  /**
   * The has-more marker of a {@code _property} list: selects the N+1th row of the same ordering and
   * emits {@code ?collection spiegel:hasMore "true"} when it is present.
   */
  private static final String PROPERTY_HAS_MORE =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection spiegel:hasMore "true" .
          }
          WHERE {
            {
              SELECT ?extra
              WHERE {
                ?resource ?property ?extra .
              }
              ORDER BY ?extra
              LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset
            }
          }
          """;

  /**
   * The page of an {@code _inverse} list: the subjects of {@code ?member ?inverse ?resource},
   * ordered by IRI, fetched with {@code LIMIT ?listLimit OFFSET ?listOffset}, each with one label;
   * only the first {@code pageSize} rows are emitted as members.
   */
  private static final String INVERSE_PAGE =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection hydra:member ?member .
            ?member ?labelPredicate ?label .
          }
          WHERE {
            {
              SELECT ?member
              WHERE {
                {
                  SELECT DISTINCT ?member
                  WHERE {
                    ?member ?inverse ?resource .
                  }
                  ORDER BY ?member
                  LIMIT ?listLimit OFFSET ?listOffset
                }
              }
              ORDER BY ?member
              LIMIT ?pageSizeLimit
            }
          """
          + LABEL_OF_MEMBER
          + """
          }
          """;

  /**
   * The has-more marker of an {@code _inverse} list: selects the N+1th referring subject and emits
   * {@code ?collection spiegel:hasMore "true"} when it is present.
   */
  private static final String INVERSE_HAS_MORE =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection spiegel:hasMore "true" .
          }
          WHERE {
            {
              SELECT ?extra
              WHERE {
                ?extra ?inverse ?resource .
              }
              ORDER BY ?extra
              LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset
            }
          }
          """;

  /**
   * The page of a {@code _property} list with a {@code _search} keyword (feature 041): like {@link
   * #PROPERTY_PAGE}, but the member-selection subquery keeps only the members whose label contains
   * the keyword, before the paging window. The label of a member is still chosen by {@link
   * #LABEL_OF_MEMBER} for the emission.
   */
  private static final String PROPERTY_PAGE_SEARCH =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection hydra:member ?member .
            ?member ?labelPredicate ?label .
          }
          WHERE {
            {
              SELECT ?member
              WHERE {
                {
                  SELECT DISTINCT ?member
                  WHERE {
                    ?resource ?property ?member .
          """
          + labelSearchFilter("member")
          + """
                  }
                  ORDER BY ?member
                  LIMIT ?listLimit OFFSET ?listOffset
                }
              }
              ORDER BY ?member
              LIMIT ?pageSizeLimit
            }
          """
          + LABEL_OF_MEMBER
          + """
          }
          """;

  /**
   * The has-more marker of a {@code _property} list with a {@code _search} keyword (feature 041):
   * the N+1th row of the same filtered ordering as {@link #PROPERTY_PAGE_SEARCH}. {@code DISTINCT},
   * because a member with several matching labels would otherwise occupy several rows and distort
   * the offset.
   */
  private static final String PROPERTY_HAS_MORE_SEARCH =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection spiegel:hasMore "true" .
          }
          WHERE {
            {
              SELECT DISTINCT ?extra
              WHERE {
                ?resource ?property ?extra .
          """
          + labelSearchFilter("extra")
          + """
              }
              ORDER BY ?extra
              LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset
            }
          }
          """;

  /**
   * The page of an {@code _inverse} list with a {@code _search} keyword (feature 041): like {@link
   * #INVERSE_PAGE}, but filtered by label before the paging window.
   */
  private static final String INVERSE_PAGE_SEARCH =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection hydra:member ?member .
            ?member ?labelPredicate ?label .
          }
          WHERE {
            {
              SELECT ?member
              WHERE {
                {
                  SELECT DISTINCT ?member
                  WHERE {
                    ?member ?inverse ?resource .
          """
          + labelSearchFilter("member")
          + """
                  }
                  ORDER BY ?member
                  LIMIT ?listLimit OFFSET ?listOffset
                }
              }
              ORDER BY ?member
              LIMIT ?pageSizeLimit
            }
          """
          + LABEL_OF_MEMBER
          + """
          }
          """;

  /**
   * The has-more marker of an {@code _inverse} list with a {@code _search} keyword (feature 041):
   * the N+1th row of the same filtered ordering as {@link #INVERSE_PAGE_SEARCH}.
   */
  private static final String INVERSE_HAS_MORE_SEARCH =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection spiegel:hasMore "true" .
          }
          WHERE {
            {
              SELECT DISTINCT ?extra
              WHERE {
                ?extra ?inverse ?resource .
          """
          + labelSearchFilter("extra")
          + """
              }
              ORDER BY ?extra
              LIMIT ?hasMoreLimit OFFSET ?hasMoreOffset
            }
          }
          """;

  /**
   * The bare {@code _inverse} overview: every predicate through which the resource is referred to,
   * as a member of the collection, with the number of referring subjects. The count runs up to
   * {@code ?countCeiling} (ADR 0015, decision 8): {@code hydra:totalItems} is emitted only when the
   * count is exact and at most the ceiling, and above the ceiling the predicate carries a has-more
   * marker instead.
   */
  private static final String INVERSE_OVERVIEW =
      PREFIXES
          + """
          CONSTRUCT {
            ?collection hydra:member ?predicate .
            ?predicate hydra:totalItems ?count .
            ?predicate spiegel:hasMore ?more .
          }
          WHERE {
            {
              SELECT ?predicate (COUNT(?s) AS ?count)
              WHERE {
                ?s ?predicate ?resource .
              }
              GROUP BY ?predicate
              HAVING (COUNT(?s) <= ?countCeiling)
            }
            UNION
            {
              SELECT ?predicate (COUNT(?s) AS ?rawCount) ("true" AS ?more)
              WHERE {
                ?s ?predicate ?resource .
              }
              GROUP BY ?predicate
              HAVING (COUNT(?s) > ?countCeiling)
            }
          }
          ORDER BY ?predicate
          """;

  /** The templates of a {@code _property} list: the page, then the has-more marker. */
  public static List<String> propertyListQueries() {
    return List.of(PROPERTY_PAGE, PROPERTY_HAS_MORE);
  }

  /**
   * The templates of a {@code _property} list with a {@code _search} keyword (feature 041): the
   * filtered page, then the filtered has-more marker.
   */
  public static List<String> propertyListSearchQueries() {
    return List.of(PROPERTY_PAGE_SEARCH, PROPERTY_HAS_MORE_SEARCH);
  }

  /** The templates of an {@code _inverse} list: the page, then the has-more marker. */
  public static List<String> inverseListQueries() {
    return List.of(INVERSE_PAGE, INVERSE_HAS_MORE);
  }

  /**
   * The templates of an {@code _inverse} list with a {@code _search} keyword (feature 041): the
   * filtered page, then the filtered has-more marker.
   */
  public static List<String> inverseListSearchQueries() {
    return List.of(INVERSE_PAGE_SEARCH, INVERSE_HAS_MORE_SEARCH);
  }

  /** The template of the bare {@code _inverse} overview of incoming predicates. */
  public static List<String> inverseOverviewQueries() {
    return List.of(INVERSE_OVERVIEW);
  }

  /**
   * Chooses the list templates for the variables of a list request: a {@code property} variable
   * lists the values of that property, an {@code inverse} variable with a value lists the referring
   * subjects through that predicate, and a blank {@code inverse} (or no list variable at all) gives
   * the overview of the incoming predicates. A {@code property} variable takes precedence over an
   * {@code inverse} variable. A non-blank {@code search} variable (feature 041) selects the search
   * variants of the page and has-more templates, which filter the members by their label before
   * paging; the bare overview has no search variant, because it lists predicates, not labelled
   * members.
   *
   * @param variables the variables of the resource, as in {@code SpResource.variables()}
   */
  public static List<String> queriesFor(Map<String, String> variables) {
    String property = variables.get(PROPERTY_VARIABLE);
    String search = variables.get(SEARCH_VARIABLE);
    boolean filtered = search != null && !search.isBlank();
    if (property != null && !property.isBlank()) {
      return filtered ? propertyListSearchQueries() : propertyListQueries();
    }
    String inverse = variables.get(INVERSE_VARIABLE);
    if (inverse != null && !inverse.isBlank()) {
      return filtered ? inverseListSearchQueries() : inverseListQueries();
    }
    return inverseOverviewQueries();
  }
}
