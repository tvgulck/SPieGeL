package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Tests of the JDK-only connection pool (feature 063, ADR 0091) against H2 in-memory in PostgreSQL
 * compatibility mode: connection reuse, borrow and return, concurrent borrowers, the borrow
 * time-out, validation on borrow, and that closing the pool really closes every physical connection
 * (no leaks).
 */
class PostgresqlConnectionPoolTest {

  private static final String URL = "jdbc:h2:mem:pool;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

  private static PostgresqlConnectionPool pool(String url, PostgresqlPoolOptions options) {
    return new PostgresqlConnectionPool(url, null, null, options);
  }

  private static PostgresqlPoolOptions options(int maxSize, Duration borrowTimeout) {
    return new PostgresqlPoolOptions(maxSize, borrowTimeout, Duration.ofSeconds(5));
  }

  private static void selectOne(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        var result = statement.executeQuery("SELECT 1")) {
      assertThat(result.next()).isTrue();
      assertThat(result.getInt(1)).isEqualTo(1);
    }
  }

  @Test
  void sequentialBorrowsReuseASinglePhysicalConnection() throws SQLException {
    try (PostgresqlConnectionPool pool = pool(URL, options(5, Duration.ofSeconds(5)))) {
      for (int i = 0; i < 5; i++) {
        try (Connection connection = pool.borrow()) {
          selectOne(connection);
          // The connection is borrowed: neither idle nor more than one physical connection.
          assertThat(pool.physicalCount()).isEqualTo(1);
          assertThat(pool.idleCount()).isZero();
        }
        // Returned to the pool, not closed.
        assertThat(pool.idleCount()).isEqualTo(1);
      }
      // Five borrow/return cycles needed exactly one physical connection: reuse works.
      assertThat(pool.totalCreated()).isEqualTo(1);
      assertThat(pool.physicalCount()).isEqualTo(1);
    }
  }

  @Test
  void aReturnedConnectionIsHandedOutAgain() throws SQLException {
    try (PostgresqlConnectionPool pool = pool(URL, options(5, Duration.ofSeconds(5)))) {
      Connection first = pool.borrow();
      Connection second = pool.borrow();
      // Two concurrent borrows need two physical connections.
      assertThat(pool.totalCreated()).isEqualTo(2);
      first.close();
      second.close();

      // The next borrow reuses a returned connection instead of opening a new one.
      try (Connection reused = pool.borrow()) {
        selectOne(reused);
        assertThat(pool.totalCreated()).isEqualTo(2);
      }
      // A logically closed connection reports itself closed.
      assertThat(first.isClosed()).isTrue();
    }
  }

  @Test
  void closingAConnectionTwiceReturnsItOnlyOnce() throws SQLException {
    try (PostgresqlConnectionPool pool = pool(URL, options(5, Duration.ofSeconds(5)))) {
      Connection connection = pool.borrow();
      connection.close();
      connection.close();

      assertThat(pool.idleCount()).isEqualTo(1);
      assertThat(pool.physicalCount()).isEqualTo(1);
      try (Connection borrowed = pool.borrow()) {
        selectOne(borrowed);
        assertThat(pool.totalCreated()).isEqualTo(1);
      }
    }
  }

  /**
   * NFR-OPS-02 (borrow-time-out clause): an exhausted pool reports a borrow time-out, and borrowing
   * recovers when a connection is returned.
   */
  @Test
  void anExhaustedPoolTimesOutAndRecoversWhenAConnectionIsReturned() throws SQLException {
    PostgresqlPoolOptions options = options(1, Duration.ofMillis(300));
    try (PostgresqlConnectionPool pool = pool(URL, options)) {
      Connection held = pool.borrow();

      // The single connection is borrowed: a second borrow waits, then fails with the time-out.
      assertThatThrownBy(pool::borrow)
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("borrow time-out");

      // Once the held connection is returned, borrowing works again.
      held.close();
      try (Connection connection = pool.borrow()) {
        selectOne(connection);
      }
      assertThat(pool.totalCreated()).isEqualTo(1);
    }
  }

  /**
   * NFR-OPS-02 (bounded-concurrency clause): concurrent borrowers and physical connections stay
   * within the configured maximum for this data source.
   */
  @Test
  void concurrentBorrowersNeverExceedThePoolSize() throws Exception {
    int maxSize = 3;
    int threads = 12;
    int borrowsPerThread = 25;
    AtomicInteger inUse = new AtomicInteger();
    AtomicInteger maxObserved = new AtomicInteger();
    try (PostgresqlConnectionPool pool = pool(URL, options(maxSize, Duration.ofSeconds(10)));
        ExecutorService executor = Executors.newFixedThreadPool(threads)) {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>();
      for (int t = 0; t < threads; t++) {
        futures.add(
            executor.submit(
                () -> {
                  start.await();
                  for (int i = 0; i < borrowsPerThread; i++) {
                    try (Connection connection = pool.borrow()) {
                      int current = inUse.incrementAndGet();
                      maxObserved.accumulateAndGet(current, Math::max);
                      selectOne(connection);
                      Thread.sleep(2);
                      inUse.decrementAndGet();
                    }
                  }
                  return null;
                }));
      }
      start.countDown();
      for (Future<?> future : futures) {
        // Any SQLException (time-out, broken connection) fails the test here.
        future.get(30, TimeUnit.SECONDS);
      }

      assertThat(maxObserved.get()).isLessThanOrEqualTo(maxSize);
      assertThat(pool.totalCreated()).isLessThanOrEqualTo(maxSize);
      assertThat(pool.physicalCount()).isLessThanOrEqualTo(maxSize);
      // Every borrowed connection came back: nothing is leaked, nothing is in use.
      assertThat(inUse.get()).isZero();
      assertThat(pool.idleCount()).isEqualTo(pool.physicalCount());
    }
  }

  @Test
  void aConnectionClosedBehindThePoolsBackIsDiscardedOnBorrow() throws SQLException {
    try (PostgresqlConnectionPool pool = pool(URL, options(5, Duration.ofSeconds(5)))) {
      Connection logical = pool.borrow();
      // H2's unwrap returns the physical connection itself; the proxy delegates the call.
      Connection physical = logical.unwrap(Connection.class);
      assertThat(physical).isNotSameAs(logical);
      logical.close();

      // The database side closes the pooled connection (a restart, an idle time-out, a network
      // drop): the next borrow must not hand out the dead connection but open a fresh one.
      physical.close();
      try (Connection connection = pool.borrow()) {
        selectOne(connection);
      }
      assertThat(pool.totalCreated()).isEqualTo(2);
      assertThat(pool.physicalCount()).isEqualTo(1);
    }
  }

  @Test
  void closePhysicallyClosesEveryConnectionAndForbidsNewBorrows() throws SQLException {
    // Without DB_CLOSE_DELAY=-1 the in-memory database disappears as soon as its last connection
    // closes, which makes a leaked physical connection observable from a fresh connection.
    String url = "jdbc:h2:mem:poolclose;MODE=PostgreSQL";
    PostgresqlConnectionPool pool = pool(url, options(3, Duration.ofSeconds(5)));
    Connection first = pool.borrow();
    try (Statement statement = first.createStatement()) {
      statement.execute("CREATE TABLE t (id INT)");
    }
    // A second concurrent borrow grows the pool to two physical connections.
    Connection second = pool.borrow();
    assertThat(pool.physicalCount()).isEqualTo(2);
    first.close();
    assertThat(pool.idleCount()).isEqualTo(1);

    pool.close();

    assertThat(pool.isClosed()).isTrue();
    // The idle connection is physically closed; the borrowed one is closed when returned.
    assertThat(pool.physicalCount()).isEqualTo(1);
    assertThatThrownBy(pool::borrow).isInstanceOf(SQLException.class);
    second.close();
    assertThat(pool.physicalCount()).isZero();

    // Proof that the physical connections are really closed, not just forgotten: the in-memory
    // database is gone, so a fresh connection finds an empty database without the table.
    try (Connection fresh = DriverManager.getConnection(url);
        Statement statement = fresh.createStatement()) {
      assertThatThrownBy(() -> statement.executeQuery("SELECT COUNT(*) FROM t"))
          .isInstanceOf(SQLException.class);
    }
  }

  @Test
  void theDocumentedDefaultsAreApplied() {
    PostgresqlPoolOptions defaults = PostgresqlPoolOptions.defaults();
    assertThat(defaults.maxSize()).isEqualTo(10);
    assertThat(defaults.borrowTimeout()).isEqualTo(Duration.ofSeconds(30));
    assertThat(defaults.validationTimeout()).isEqualTo(Duration.ofSeconds(5));
  }

  @Test
  void invalidOptionsAreRejected() {
    assertThatThrownBy(() -> options(0, Duration.ofSeconds(5)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> options(1, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> options(1, Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PostgresqlPoolOptions(1, Duration.ofSeconds(5), Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PostgresqlPoolOptions(1, null, Duration.ofSeconds(5)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
