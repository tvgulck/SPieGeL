package be.vlaanderen.omgeving.spiegel.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.application.port.out.SearchHit;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link CrossSourceSearchService} (FR-SRCH-02, feature 054, ADR 0082): the hits of
 * several sources are merged in source order and deduplicated by resource IRI, the merged list is
 * bounded, each source is queried with its own time-out and ceiling, and a source that fails or
 * times out is skipped and reported to the failure listener instead of failing the whole search.
 */
class CrossSourceSearchServiceTest {

  private static final UserContext USER = UserContext.of("anonymous", Set.of());
  private static final Duration TIMEOUT = Duration.ofSeconds(3);

  private static SearchHit hit(String uri) {
    return new SearchHit(uri, "Label of " + uri);
  }

  private static SearchPort stub(List<SearchHit> hits) {
    return (userContext, keyword, timeout, maxResults) -> hits;
  }

  private static CrossSourceSearchService.Source source(String name, SearchPort port) {
    return new CrossSourceSearchService.Source(name, port, TIMEOUT, 100);
  }

  @Test
  void hitsOfTwoSourcesAreMergedInSourceOrderAndDeduplicatedByIri() {
    SearchHit one = hit("https://data.example.org/id/1");
    SearchHit two = hit("https://data.example.org/id/2");
    SearchHit twoAgain = hit("https://data.example.org/id/2");
    SearchHit three = hit("https://data.example.org/id/3");
    CrossSourceSearchService service =
        new CrossSourceSearchService(
            List.of(
                source("a", stub(List.of(one, two))), source("b", stub(List.of(twoAgain, three)))),
            50,
            null);

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    // The duplicate IRI of source b keeps the first occurrence (source a's hit).
    assertThat(result.hits()).containsExactly(one, two, three);
    assertThat(result.sourceCount()).isEqualTo(2);
    assertThat(result.failedSources()).isEmpty();
    assertThat(result.allFailed()).isFalse();
  }

  @Test
  void theMergedListIsBoundedAndEachSourceIsAskedForWhatIsStillMissing() {
    List<SearchHit> many = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      many.add(hit("https://data.example.org/id/" + i));
    }
    AtomicInteger askedOfB = new AtomicInteger(-1);
    SearchPort portB =
        (userContext, keyword, timeout, maxResults) -> {
          askedOfB.set(maxResults);
          return many;
        };
    CrossSourceSearchService service =
        new CrossSourceSearchService(List.of(source("a", stub(many)), source("b", portB)), 3, null);

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    assertThat(result.hits()).hasSize(3);
    // Source a already delivered 3 hits, so source b is not asked at all once the bound is met.
    assertThat(askedOfB.get()).isEqualTo(-1);
  }

  @Test
  void aSourceIsAskedForAtMostTheHitsStillMissing() {
    List<SearchHit> many = new ArrayList<>();
    for (int i = 1; i <= 5; i++) {
      many.add(hit("https://data.example.org/id/" + i));
    }
    AtomicInteger askedOfB = new AtomicInteger(-1);
    SearchPort portB =
        (userContext, keyword, timeout, maxResults) -> {
          askedOfB.set(maxResults);
          return many;
        };
    CrossSourceSearchService service =
        new CrossSourceSearchService(
            List.of(source("a", stub(List.of(many.get(0), many.get(1)))), source("b", portB)),
            3,
            null);

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    assertThat(result.hits()).hasSize(3);
    // Two hits are already merged, so source b is asked for at most one more.
    assertThat(askedOfB.get()).isEqualTo(1);
  }

  @Test
  void eachSourceIsQueriedWithItsOwnTimeoutAndCeiling() {
    AtomicInteger timeoutOfA = new AtomicInteger(-1);
    AtomicInteger ceilingOfA = new AtomicInteger(-1);
    SearchPort portA =
        (userContext, keyword, timeout, maxResults) -> {
          timeoutOfA.set((int) timeout.toSeconds());
          ceilingOfA.set(maxResults);
          return List.of(hit("https://data.example.org/id/1"));
        };
    CrossSourceSearchService service =
        new CrossSourceSearchService(
            List.of(
                new CrossSourceSearchService.Source("a", portA, Duration.ofSeconds(7), 42),
                source("b", stub(List.of()))),
            50,
            null);

    service.search(USER, "catalogue");

    assertThat(timeoutOfA.get()).isEqualTo(7);
    assertThat(ceilingOfA.get()).isEqualTo(42);
  }

  @Test
  void aFailingSourceIsSkippedAndReportedInsteadOfFailingTheSearch() {
    List<String> reported = new ArrayList<>();
    SearchPort broken =
        (userContext, keyword, timeout, maxResults) -> {
          throw new SourceException("store exploded", new RuntimeException());
        };
    CrossSourceSearchService service =
        new CrossSourceSearchService(
            List.of(
                source("a", stub(List.of(hit("https://data.example.org/id/1")))),
                source("b", broken)),
            50,
            (sourceName, failure) -> reported.add(sourceName));

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    assertThat(result.hits()).containsExactly(hit("https://data.example.org/id/1"));
    assertThat(result.failedSources()).containsExactly("b");
    assertThat(result.allFailed()).isFalse();
    assertThat(reported).containsExactly("b");
  }

  @Test
  void aTimedOutSourceIsSkippedLikeAnyOtherFailure() {
    List<String> reported = new ArrayList<>();
    SearchPort slow =
        (userContext, keyword, timeout, maxResults) -> {
          throw new SourceTimeoutException("too slow", new RuntimeException());
        };
    CrossSourceSearchService service =
        new CrossSourceSearchService(
            List.of(
                source("a", slow),
                source("b", stub(List.of(hit("https://data.example.org/id/2"))))),
            50,
            (sourceName, failure) -> reported.add(sourceName));

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    assertThat(result.hits()).containsExactly(hit("https://data.example.org/id/2"));
    assertThat(result.failedSources()).containsExactly("a");
    assertThat(reported).containsExactly("a");
  }

  @Test
  void theSearchFailsOnlyWhenEverySourceFailed() {
    SearchPort broken =
        (userContext, keyword, timeout, maxResults) -> {
          throw new SourceException("store exploded", new RuntimeException());
        };
    CrossSourceSearchService service =
        new CrossSourceSearchService(List.of(source("a", broken), source("b", broken)), 50, null);

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    assertThat(result.hits()).isEmpty();
    assertThat(result.failedSources()).containsExactly("a", "b");
    assertThat(result.allFailed()).isTrue();
  }

  @Test
  void noSourcesMeansAnEmptyResultThatNeverFails() {
    CrossSourceSearchService service = new CrossSourceSearchService(List.of(), 50, null);

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    assertThat(result.hits()).isEmpty();
    assertThat(result.sourceCount()).isZero();
    assertThat(result.allFailed()).isFalse();
  }

  @Test
  void anInvalidBoundIsRejected() {
    assertThatThrownBy(() -> new CrossSourceSearchService(List.of(), 0, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CrossSourceSearchService(List.of(), 10001, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void everySourceIsQueriedWithTheCallerContextUnchanged() {
    // Approval 2 (2026-12-25) evidence: the cross-source fan-out passes the caller's context
    // through to every source port unchanged, so the anonymous/public context the search endpoint
    // creates (SearchEndpointHandler.runSearch) reaches each fan-out source — the reachability
    // validation counts PUBLIC only for these routes. The context accessors are asserted directly
    // because UserContext.equals ignores the access level.
    List<UserContext> seen = new ArrayList<>();
    SearchPort capturing =
        (userContext, keyword, timeout, maxResults) -> {
          seen.add(userContext);
          return List.of(hit("https://data.example.org/id/" + seen.size()));
        };
    CrossSourceSearchService service =
        new CrossSourceSearchService(
            List.of(source("a", capturing), source("b", capturing)), 50, null);

    CrossSourceSearchService.Result result = service.search(USER, "catalogue");

    assertThat(result.failedSources()).isEmpty();
    assertThat(seen).hasSize(2);
    assertThat(seen)
        .allSatisfy(
            context -> {
              assertThat(context.username()).isEqualTo("anonymous");
              assertThat(context.roles()).isEmpty();
              assertThat(context.accessLevel()).isEqualTo("public");
            });
  }
}
