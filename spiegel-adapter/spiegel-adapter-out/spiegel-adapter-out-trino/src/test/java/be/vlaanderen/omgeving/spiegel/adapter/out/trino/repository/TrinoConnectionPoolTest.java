package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Tests of the JDK-only connection pool (feature 064, ADR 0092) against H2 in-memory: reuse of
 * returned connections, borrow/return accounting, concurrent borrowers never exceeding the maximum,
 * and no leaks (a closed pool closes every physical connection, a broken connection is discarded, a
 * timed-out borrow frees no slot, a double close returns a connection only once). The physical
 * connections are counted through an injected {@link TrinoConnectionPool.ConnectionProvider}.
 */
class TrinoConnectionPoolTest {

  private static final String URL = "jdbc:h2:mem:trinopool;DB_CLOSE_DELAY=-1";

  /**
   * Opens real H2 connections and counts them: how many were opened, how many physically closed,
   * how many are open right now, the high-water mark of simultaneously open connections, and the
   * raw physical connections (so a test can break one underneath the pool).
   */
  private static final class CountingProvider implements TrinoConnectionPool.ConnectionProvider {

    private final String url;
    final AtomicInteger opened = new AtomicInteger();
    final AtomicInteger closed = new AtomicInteger();
    final AtomicInteger open = new AtomicInteger();
    final AtomicInteger maxOpen = new AtomicInteger();
    final List<Connection> physicals = new CopyOnWriteArrayList<>();

    CountingProvider(String url) {
      this.url = url;
    }

    @Override
    public Connection open() throws SQLException {
      Connection raw = DriverManager.getConnection(url);
      opened.incrementAndGet();
      maxOpen.accumulateAndGet(open.incrementAndGet(), Math::max);
      physicals.add(raw);
      AtomicBoolean closedOnce = new AtomicBoolean();
      return (Connection)
          Proxy.newProxyInstance(
              Connection.class.getClassLoader(),
              new Class<?>[] {Connection.class},
              (proxy, method, args) -> {
                if (method.getName().equals("close") && closedOnce.compareAndSet(false, true)) {
                  closed.incrementAndGet();
                  open.decrementAndGet();
                }
                try {
                  return method.invoke(raw, args);
                } catch (InvocationTargetException exception) {
                  throw exception.getCause();
                }
              });
    }
  }

  private static void assertAnswersSelectOne(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("SELECT 1")) {
      assertThat(result.next()).isTrue();
    }
  }

  @Test
  void aBorrowedConnectionAnswersQueriesAndClosingItReturnsItToThePool() throws SQLException {
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, new TrinoPoolConfig(2, Duration.ofSeconds(1)));

    try (Connection connection = pool.getConnection()) {
      assertAnswersSelectOne(connection);
      assertThat(connection.isClosed()).isFalse();
      assertThat(pool.borrowedCount()).isEqualTo(1);
      assertThat(pool.idleCount()).isZero();
    }

    // The close returned the connection to the pool; it is not physically closed.
    assertThat(pool.borrowedCount()).isZero();
    assertThat(pool.idleCount()).isEqualTo(1);
    assertThat(provider.opened.get()).isEqualTo(1);
    assertThat(provider.closed.get()).isZero();
    pool.close();
  }

  @Test
  void returnedConnectionsAreReused() throws SQLException {
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, new TrinoPoolConfig(2, Duration.ofSeconds(1)));

    try (Connection first = pool.getConnection()) {
      assertAnswersSelectOne(first);
    }
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
      // No second physical connection was opened: the first one was reused.
      assertThat(provider.opened.get()).isEqualTo(1);
    }
    assertThat(provider.opened.get()).isEqualTo(1);

    pool.close();
    assertThat(provider.closed.get()).isEqualTo(1);
  }

  @Test
  void concurrentBorrowersNeverExceedTheMaximumPoolSize() throws Exception {
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, new TrinoPoolConfig(3, Duration.ofSeconds(10)));
    int threads = 8;
    int iterations = 25;
    ExecutorService executor = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Throwable> errors = new CopyOnWriteArrayList<>();
    List<Future<?>> futures = new ArrayList<>();
    for (int thread = 0; thread < threads; thread++) {
      futures.add(
          executor.submit(
              () -> {
                try {
                  start.await();
                  for (int i = 0; i < iterations; i++) {
                    try (Connection connection = pool.getConnection()) {
                      assertAnswersSelectOne(connection);
                    } catch (Throwable error) {
                      errors.add(error);
                    }
                  }
                } catch (InterruptedException exception) {
                  Thread.currentThread().interrupt();
                }
              }));
    }
    start.countDown();
    for (Future<?> future : futures) {
      future.get();
    }
    executor.shutdown();

    assertThat(errors).isEmpty();
    // Never more physical connections than the maximum, at any moment or in total.
    assertThat(provider.maxOpen.get()).isLessThanOrEqualTo(3);
    assertThat(provider.opened.get()).isBetween(1, 3);
    // Every borrow was returned and none was discarded: all physical connections are idle.
    assertThat(pool.borrowedCount()).isZero();
    assertThat(pool.idleCount()).isEqualTo(provider.opened.get());
    assertThat(provider.open.get()).isEqualTo(provider.opened.get());

    pool.close();
    assertThat(provider.closed.get()).isEqualTo(provider.opened.get());
    assertThat(provider.open.get()).isZero();
  }

  @Test
  void aBorrowTimesOutWhenThePoolIsExhaustedAndLeaksNoSlot() throws SQLException {
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, new TrinoPoolConfig(1, Duration.ofMillis(300)));

    Connection first = pool.getConnection();
    long start = System.nanoTime();
    assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
    long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
    assertThat(elapsedMillis).isGreaterThanOrEqualTo(250);

    // The timed-out borrow leaked nothing: once the connection is returned, a borrow succeeds
    // and still reuses the same physical connection.
    first.close();
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(1);
    pool.close();
  }

  @Test
  void closingThePoolClosesIdleAndOutstandingConnectionsWithoutLeaks() throws SQLException {
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, new TrinoPoolConfig(3, Duration.ofSeconds(1)));

    Connection outstanding = pool.getConnection();
    Connection returned = pool.getConnection();
    returned.close();
    assertThat(provider.opened.get()).isEqualTo(2);

    pool.close();
    // The idle connection is physically closed, and borrowing after the close is refused.
    assertThat(provider.closed.get()).isEqualTo(1);
    assertThat(pool.idleCount()).isZero();
    assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);

    // The still-borrowed connection is physically closed when it is returned, not leaked.
    outstanding.close();
    assertThat(provider.closed.get()).isEqualTo(2);
    assertThat(provider.open.get()).isZero();
    assertThat(pool.borrowedCount()).isZero();
  }

  @Test
  void aPhysicallyClosedConnectionIsDiscardedAndNeverReused() throws SQLException {
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, new TrinoPoolConfig(2, Duration.ofSeconds(1)));

    Connection first = pool.getConnection();
    provider.physicals.get(0).close(); // the connection breaks underneath the pool
    first.close(); // returning it discards it instead of pooling it
    assertThat(provider.closed.get()).isEqualTo(1);
    assertThat(pool.idleCount()).isZero();

    // The next borrow opens a fresh physical connection that answers queries.
    try (Connection second = pool.getConnection()) {
      assertThat(provider.opened.get()).isEqualTo(2);
      assertAnswersSelectOne(second);
    }
    pool.close();
    assertThat(provider.closed.get()).isEqualTo(2);
  }

  @Test
  void closingALogicalConnectionTwiceReturnsItOnlyOnce() throws SQLException {
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, new TrinoPoolConfig(2, Duration.ofSeconds(1)));

    Connection first = pool.getConnection();
    first.close();
    first.close(); // a second close is a no-op, not a second return
    assertThat(pool.idleCount()).isEqualTo(1);
    assertThat(pool.borrowedCount()).isZero();

    // Two simultaneous borrows get two distinct physical connections, never the same one twice.
    Connection a = pool.getConnection();
    Connection b = pool.getConnection();
    assertThat(provider.opened.get()).isEqualTo(2);
    assertThat(pool.borrowedCount()).isEqualTo(2);
    a.close();
    b.close();

    // A logical connection refuses work after its close.
    assertThatThrownBy(() -> assertAnswersSelectOne(a)).isInstanceOf(SQLException.class);
    assertThat(a.isClosed()).isTrue();

    pool.close();
    assertThat(provider.closed.get()).isEqualTo(2);
  }

  @Test
  void thePoolResolvesTheCredentialKeyOnceAtConstruction() throws SQLException {
    // A database of its own, created by the first connection with its credentials.
    String url = "jdbc:h2:mem:trinopoolcred;DB_CLOSE_DELAY=-1";
    Properties credentials = new Properties();
    credentials.setProperty("user", "sa");
    credentials.setProperty("password", "secret");
    try (Connection connection = DriverManager.getConnection(url, credentials);
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE TABLE countries (code VARCHAR(10))");
      statement.execute("INSERT INTO countries (code) VALUES ('BE')");
    }
    AtomicInteger lookups = new AtomicInteger();
    SecretStore store =
        key -> {
          lookups.incrementAndGet();
          return Optional.of("sa:secret");
        };

    TrinoConnectionPool pool =
        new TrinoConnectionPool(url, "key", store, new TrinoPoolConfig(2, Duration.ofSeconds(1)));
    try (Connection connection = pool.getConnection()) {
      assertAnswersSelectOne(connection);
    }
    try (Connection connection = pool.getConnection()) {
      assertAnswersSelectOne(connection);
    }
    // The secret is resolved once for the pool, not on every borrow.
    assertThat(lookups.get()).isEqualTo(1);
    pool.close();

    // Wrong credentials fail on the first borrow, like the boot-time probe of feature 049.
    TrinoConnectionPool wrong =
        new TrinoConnectionPool(
            url,
            "key",
            key -> Optional.of("sa:wrong"),
            new TrinoPoolConfig(1, Duration.ofSeconds(1)));
    assertThatThrownBy(wrong::getConnection).isInstanceOf(SQLException.class);
    wrong.close();
  }

  @Test
  void invalidPoolConfigurationIsRefused() {
    assertThatThrownBy(() -> new TrinoPoolConfig(0, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TrinoPoolConfig(-1, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TrinoPoolConfig(1, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TrinoPoolConfig(1, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TrinoPoolConfig(1, Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theDefaultsAreTheDocumentedOnes() {
    assertThat(TrinoPoolConfig.defaults().maximumPoolSize())
        .isEqualTo(TrinoPoolConfig.DEFAULT_MAXIMUM_POOL_SIZE)
        .isEqualTo(4);
    assertThat(TrinoPoolConfig.defaults().borrowTimeout())
        .isEqualTo(TrinoPoolConfig.DEFAULT_BORROW_TIMEOUT)
        .isEqualTo(Duration.ofSeconds(30));
  }
}
