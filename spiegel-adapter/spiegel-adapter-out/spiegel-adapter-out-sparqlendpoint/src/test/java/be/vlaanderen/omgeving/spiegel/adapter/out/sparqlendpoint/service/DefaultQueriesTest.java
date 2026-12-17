package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.Syntax;
import org.junit.jupiter.api.Test;

class DefaultQueriesTest {

  @Test
  void shipsTheSubjectBlankNodeAndLabelQueries() {
    assertThat(DefaultQueries.DEFAULT_QUERIES).hasSize(3);
  }

  @Test
  void everyDefaultQueryParsesAsArqAndIsAConstruct() {
    assertThat(DefaultQueries.DEFAULT_QUERIES)
        .allSatisfy(
            queryString -> {
              Query query = QueryFactory.create(queryString, Syntax.syntaxARQ);
              assertThat(query.isConstructType()).isTrue();
            });
  }

  @Test
  void everyDefaultQueryIsATemplateThatBindsTheResource() {
    assertThat(DefaultQueries.DEFAULT_QUERIES)
        .allSatisfy(
            queryString -> {
              Query query = QueryFactory.create(queryString, Syntax.syntaxARQ);
              assertThat(query.toString()).contains("?resource");
            });
  }
}
