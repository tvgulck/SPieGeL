package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.Map;
import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.Syntax;
import org.apache.jena.sparql.algebra.Op;
import org.apache.jena.sparql.algebra.op.OpService;

/**
 * The query policy of a tenant, checked in the web adapter before a caller's query reaches a store
 * (ADR 0011, decisions 1–3): the query is parsed with strict SPARQL 1.1 syntax — an update fails as
 * a parse error — and the tenant's configured prefixes are known, so a query using them parses
 * without declaring them (FR-SPARQL-03). The allowed forms are SELECT, CONSTRUCT, ASK and DESCRIBE;
 * every {@code SERVICE} is rejected, also nested in a subquery, {@code OPTIONAL}, {@code UNION} or
 * {@code FILTER EXISTS}, by walking the algebra rather than the syntax tree. A violation is a
 * {@code 400} problem; the check never matches on the query text.
 */
public class QueryPolicy {

  /** The parse failure or policy violation of a caller's query: answered as {@code 400}. */
  public static class QueryViolation extends RuntimeException {
    public QueryViolation(String message) {
      super(message);
    }
  }

  /**
   * Checks a caller's query against the policy of the tenant.
   *
   * @param tenant the tenant whose prefixes the query may use
   * @param queryText the query text
   * @return the parsed query
   * @throws QueryViolation when the query is no SPARQL 1.1 query, has a disallowed form, or uses
   *     {@code SERVICE}
   */
  public static Query check(TenantConfiguration tenant, String queryText) {
    Query query;
    try {
      query = parse(tenant, queryText);
    } catch (RuntimeException e) {
      throw new QueryViolation("The query is not a valid SPARQL 1.1 query.");
    }
    if (!query.isSelectType()
        && !query.isAskType()
        && !query.isConstructType()
        && !query.isDescribeType()) {
      throw new QueryViolation("Only SELECT, ASK, CONSTRUCT and DESCRIBE queries are allowed.");
    }
    rejectService(query);
    return query;
  }

  /**
   * Parses with strict SPARQL 1.1 syntax and the tenant's prefixes declared up front, so a query
   * using a configured prefix parses without declaring it (FR-SPARQL-03). The prefixes come from
   * trusted configuration; the check itself never matches on the query text.
   */
  private static Query parse(TenantConfiguration tenant, String queryText) {
    StringBuilder withPrefixes = new StringBuilder();
    Map<String, String> prefixes = tenant.prefixes();
    if (prefixes != null) {
      prefixes.forEach(
          (prefix, namespace) ->
              withPrefixes
                  .append("PREFIX ")
                  .append(prefix)
                  .append(": <")
                  .append(namespace)
                  .append(">\n"));
    }
    withPrefixes.append(queryText);
    return QueryFactory.create(withPrefixes.toString(), Syntax.syntaxSPARQL_11);
  }

  /** Rejects every SERVICE in the query, found by walking the algebra (ADR 0011, decision 3). */
  private static void rejectService(Query query) {
    Op algebra =
        query.getQueryPattern() != null
            ? org.apache.jena.sparql.algebra.Algebra.compile(query)
            : null;
    if (algebra == null) {
      return;
    }
    boolean[] found = {false};
    // Walker (not OpWalker) descends into expressions too, so a SERVICE inside FILTER EXISTS is
    // found.
    org.apache.jena.sparql.algebra.walker.Walker.walk(
        algebra,
        new org.apache.jena.sparql.algebra.OpVisitorBase() {
          @Override
          public void visit(OpService opService) {
            found[0] = true;
          }
        },
        new org.apache.jena.sparql.expr.ExprVisitorBase());
    if (found[0]) {
      throw new QueryViolation("SERVICE clauses are not allowed.");
    }
  }
}
