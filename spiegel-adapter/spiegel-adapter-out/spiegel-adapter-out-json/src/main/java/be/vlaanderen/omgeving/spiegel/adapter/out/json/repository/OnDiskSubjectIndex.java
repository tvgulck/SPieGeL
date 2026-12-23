package be.vlaanderen.omgeving.spiegel.adapter.out.json.repository;

import be.vlaanderen.omgeving.spiegel.filereader.SettingsResolution;
import be.vlaanderen.omgeving.spiegel.filereader.TempFiles;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The on-disk subject index of the streaming strategy (feature 079, ADR 0107): the subject-IRI to
 * byte-offset index that ADR 0094 kept in heap memory, moved to disk so the memory of a streamed
 * source no longer grows with the number of distinct subjects.
 *
 * <p>The index is one file per source and configuration. A <strong>header</strong> pins the exact
 * source version the index was built from (the source key, the configuration key — rows pointer and
 * subject template —, the source size and modification time) plus a fixed table of {@value
 * #BUCKETS} bucket heads; the <strong>entries</strong> follow, each holding the full subject IRI
 * and the byte offset of one record, chained per bucket. A lookup hashes the requested subject to
 * its bucket and walks that chain with positional reads, comparing the full subject — so hash
 * collisions can never merge two subjects — and holds one entry at a time. Building streams the
 * records once and keeps only the bucket heads in memory, so neither building nor querying grows
 * with the number of distinct subjects. Offsets are answered in file order, like the in-memory
 * index.
 *
 * <p><strong>Lifecycle</strong> (ADR 0107): {@link #open(Path, String, String)} adopts a leftover
 * index file of the same source and configuration when its header still matches the current source
 * file — a boot then does not parse the file again, which is sound because the header pins the
 * version that was fully parsed when the index was built, and the streaming strategy reads the
 * record content at query time anyway, so a stale offset fails loudly instead of serving stale
 * content. A stale, corrupt or duplicate leftover that no live index of this JVM holds is deleted
 * and rebuilt. {@link #close()} deletes the index file when no other live index holds it; every
 * file is also registered delete-on-exit. A half-built index never validates (its placeholder
 * header carries a zero magic), so an unclean stop mid-build leaves a corrupt leftover that the
 * next boot deletes and rebuilds.
 *
 * <p>The index directory resolves from the system property {@value #INDEX_DIR_PROPERTY}, then the
 * environment variable {@value #INDEX_DIR_ENV}, then the documented default: a directory named
 * {@value #DEFAULT_INDEX_DIR_NAME} inside the system temporary directory. An unwritable directory
 * fails the boot of a streaming source as a {@link SourceException}; sources read in memory never
 * touch the index directory.
 *
 * <p>Feature 086 (ADR 0114) moves the settings-resolution chain to the shared {@link
 * SettingsResolution} and the temporary-file hygiene to the shared {@link TempFiles}; the index
 * format, the header pinning and the directory policy stay this class's own.
 */
final class OnDiskSubjectIndex implements AutoCloseable {

  /** The system property that overrides the index directory. */
  static final String INDEX_DIR_PROPERTY = "spiegel.json.index-dir";

  /**
   * The environment variable that overrides the index directory when the system property is absent.
   */
  static final String INDEX_DIR_ENV = "SPIEGEL_JSON_INDEX_DIR";

  /** The name of the default index directory inside the system temporary directory. */
  static final String DEFAULT_INDEX_DIR_NAME = "spiegel-json-index";

  private static final int MAGIC = 0x5350494A; // 'SPIJ'
  private static final int VERSION = 1;
  private static final int BUCKETS = 4096; // a power of two
  private static final long NO_NEXT = -1L;
  private static final int MAX_KEY_BYTES = 1024 * 1024;
  private static final String SUFFIX = ".index";

  /**
   * The index files held by live indexes of this JVM, with the number of holders, so a file a live
   * repository still reads is never deleted from under it — repositories of the same source and
   * configuration share one index file safely.
   */
  private static final Map<Path, Integer> LIVE = new HashMap<>();

  private final Path path;
  private final FileChannel channel;
  private final long[] heads;
  private final long headerLength;
  private final boolean reused;

  private long totalLength;
  private Build build;
  private boolean closed;

  private OnDiskSubjectIndex(
      Path path,
      FileChannel channel,
      long[] heads,
      long headerLength,
      long totalLength,
      boolean reused) {
    this.path = path;
    this.channel = channel;
    this.heads = heads;
    this.headerLength = headerLength;
    this.totalLength = totalLength;
    this.reused = reused;
  }

  /** The parsed header of a candidate index file. */
  private record Header(
      String sourceKey,
      String configKey,
      long sourceSize,
      long sourceModifiedMillis,
      long[] heads,
      long headerLength,
      long totalLength) {

    private boolean matches(
        String sourceKey, String configKey, long sourceSize, long sourceModifiedMillis) {
      return this.sourceKey.equals(sourceKey)
          && this.configKey.equals(configKey)
          && this.sourceSize == sourceSize
          && this.sourceModifiedMillis == sourceModifiedMillis;
    }
  }

  /** One entry of a bucket chain: the next entry, the full subject IRI and the record's offset. */
  private record Entry(long next, String subject, long recordOffset) {}

  /** The state of an index being built; {@code null} once the index is finished or adopted. */
  private static final class Build {
    private final String sourceKey;
    private final String configKey;
    private final long sourceSize;
    private final long sourceModifiedMillis;
    private long entryCount;
    private long writePosition;

    private Build(
        String sourceKey,
        String configKey,
        long sourceSize,
        long sourceModifiedMillis,
        long headerLength) {
      this.sourceKey = sourceKey;
      this.configKey = configKey;
      this.sourceSize = sourceSize;
      this.sourceModifiedMillis = sourceModifiedMillis;
      this.writePosition = headerLength;
    }
  }

  /**
   * Opens the index of a source file: adopts a still-current leftover of the same source key and
   * configuration key, deleting the stale, corrupt or duplicate leftovers no live index holds, or
   * creates a fresh index to build through {@link #put(String, long)} and {@link #finish()}.
   *
   * @param sourceFile the file the offsets point into — the source file itself, or the temporary
   *     spool of a {@code classpath:} resource
   * @param sourceKey the stable key of that file (its absolute, normalised path)
   * @param configKey the configuration the index was built with (rows pointer and subject template)
   * @return the index, ready to build or to answer lookups
   * @throws SourceException when the index directory or file cannot be created or read
   */
  static OnDiskSubjectIndex open(Path sourceFile, String sourceKey, String configKey) {
    Path directory = indexDirectory();
    long sourceSize = sizeOf(sourceFile);
    long sourceModifiedMillis = modifiedOf(sourceFile);
    String prefix = prefix(sourceKey, configKey);
    try {
      Files.createDirectories(directory);
    } catch (IOException e) {
      throw new SourceException(
          "The JSON subject index directory '" + directory + "' could not be created.", e);
    }
    OnDiskSubjectIndex adopted = null;
    try (DirectoryStream<Path> candidates =
        Files.newDirectoryStream(directory, prefix + "-*" + SUFFIX)) {
      for (Path candidate : candidates) {
        Header header = readHeader(candidate);
        if (header != null
            && header.matches(sourceKey, configKey, sourceSize, sourceModifiedMillis)
            && adopted == null) {
          adopted = adopt(candidate, header);
        } else if (!isLive(candidate)) {
          // A stale, corrupt or duplicate leftover that no live index of this JVM holds.
          TempFiles.deleteQuietly(candidate);
        }
      }
    } catch (IOException e) {
      if (adopted != null) {
        adopted.close();
      }
      throw new SourceException(
          "The JSON subject index directory '" + directory + "' could not be read.", e);
    }
    if (adopted != null) {
      return adopted;
    }
    return create(directory, prefix, sourceKey, configKey, sourceSize, sourceModifiedMillis);
  }

  /** Adopts a still-current leftover index file; the boot does not parse the source again. */
  private static OnDiskSubjectIndex adopt(Path candidate, Header header) {
    try {
      FileChannel channel = FileChannel.open(candidate, StandardOpenOption.READ);
      register(candidate);
      TempFiles.deleteOnExit(candidate);
      return new OnDiskSubjectIndex(
          candidate, channel, header.heads(), header.headerLength(), header.totalLength(), true);
    } catch (IOException e) {
      throw new SourceException(
          "The JSON subject index file '" + candidate + "' could not be opened.", e);
    }
  }

  /** Creates a fresh index file with a placeholder header (zero magic: never adopted mid-build). */
  private static OnDiskSubjectIndex create(
      Path directory,
      String prefix,
      String sourceKey,
      String configKey,
      long sourceSize,
      long sourceModifiedMillis) {
    Path path = directory.resolve(prefix + "-" + UUID.randomUUID() + SUFFIX);
    long headerLength = headerLength(sourceKey, configKey);
    try {
      FileChannel channel =
          FileChannel.open(
              path,
              StandardOpenOption.CREATE_NEW,
              StandardOpenOption.WRITE,
              StandardOpenOption.READ);
      boolean keep = false;
      try {
        writeHeader(
            channel,
            0,
            sourceKey,
            configKey,
            sourceSize,
            sourceModifiedMillis,
            0,
            headerLength,
            emptyHeads());
        register(path);
        TempFiles.deleteOnExit(path);
        OnDiskSubjectIndex index =
            new OnDiskSubjectIndex(path, channel, emptyHeads(), headerLength, headerLength, false);
        index.build =
            new Build(sourceKey, configKey, sourceSize, sourceModifiedMillis, headerLength);
        keep = true;
        return index;
      } finally {
        if (!keep) {
          channel.close();
          Files.deleteIfExists(path);
        }
      }
    } catch (IOException e) {
      throw new SourceException(
          "The JSON subject index file '" + path + "' could not be created.", e);
    }
  }

  /**
   * Appends one subject-to-offset entry; only while building, from the single boot or reload
   * stream. The entry is chained at the head of its bucket, so a lookup walks the newest entry
   * first and {@link #offsetsFor(String)} reverses the matches back into file order.
   */
  void put(String subject, long recordOffset) {
    Build build = this.build;
    if (build == null) {
      throw new IllegalStateException("The JSON subject index is not being built.");
    }
    byte[] bytes = subject.getBytes(StandardCharsets.UTF_8);
    int bucket = bucket(subject);
    ByteBuffer entry = ByteBuffer.allocate(20 + bytes.length);
    entry.putLong(heads[bucket]);
    entry.putInt(bytes.length);
    entry.put(bytes);
    entry.putLong(recordOffset);
    entry.flip();
    try {
      writeFully(channel, entry, build.writePosition);
    } catch (IOException e) {
      throw new SourceException("The JSON subject index could not be written.", e);
    }
    heads[bucket] = build.writePosition;
    build.writePosition += 20 + bytes.length;
    build.entryCount++;
  }

  /** Writes the definitive header; after this call the index answers lookups. */
  void finish() {
    Build build = this.build;
    if (build == null) {
      throw new IllegalStateException("The JSON subject index is not being built.");
    }
    try {
      writeHeader(
          channel,
          MAGIC,
          build.sourceKey,
          build.configKey,
          build.sourceSize,
          build.sourceModifiedMillis,
          build.entryCount,
          build.writePosition,
          heads);
    } catch (IOException e) {
      throw new SourceException("The JSON subject index could not be written.", e);
    }
    this.totalLength = build.writePosition;
    this.build = null;
  }

  /**
   * The byte offsets of the records that render the given subject, in file order; an empty list
   * when the subject is unknown. Only one chain entry is held in memory at a time.
   *
   * @throws SourceException when the index file is corrupt or cannot be read — loudly, never
   *     silently empty
   */
  List<Long> offsetsFor(String subject) {
    if (closed) {
      throw new IllegalStateException("The JSON subject index is closed.");
    }
    List<Long> offsets = new ArrayList<>();
    long position = heads[bucket(subject)];
    while (position != NO_NEXT) {
      Entry entry = readEntry(position);
      if (entry.subject().equals(subject)) {
        offsets.add(entry.recordOffset());
      }
      position = entry.next();
    }
    // The chain holds the newest entry first; answer in file order, like the in-memory index.
    Collections.reverse(offsets);
    return offsets;
  }

  private Entry readEntry(long position) {
    if (position < headerLength || position + 20 > totalLength) {
      throw corrupt();
    }
    ByteBuffer fixed = ByteBuffer.allocate(12);
    readFully(fixed, position);
    long next = fixed.getLong(0);
    int length = fixed.getInt(8);
    if (length < 0 || position + 20 + length > totalLength) {
      throw corrupt();
    }
    ByteBuffer rest = ByteBuffer.allocate(length + 8);
    readFully(rest, position + 12);
    if (next != NO_NEXT && (next < headerLength || next + 20 > totalLength)) {
      throw corrupt();
    }
    return new Entry(
        next, new String(rest.array(), 0, length, StandardCharsets.UTF_8), rest.getLong(length));
  }

  private void readFully(ByteBuffer buffer, long position) {
    try {
      long pos = position;
      while (buffer.hasRemaining()) {
        int read = channel.read(buffer, pos);
        if (read < 0) {
          throw corrupt();
        }
        pos += read;
      }
    } catch (IOException e) {
      throw new SourceException("The JSON subject index could not be read.", e);
    }
  }

  private static SourceException corrupt() {
    return new SourceException(
        "The on-disk subject index of the JSON data source is corrupt; restart the deployment or"
            + " delete the index file so it is rebuilt.",
        null);
  }

  /** Whether this index was adopted from a still-current leftover instead of built. */
  boolean reused() {
    return reused;
  }

  /** The index file. */
  Path path() {
    return path;
  }

  /**
   * Closes the index and deletes its file when no other live index of this JVM holds it; a file
   * held by another repository of the same source survives until that repository closes too.
   * Idempotent.
   */
  @Override
  public void close() {
    if (closed) {
      return;
    }
    closed = true;
    try {
      channel.close();
    } catch (IOException e) {
      // Ignored: the file is registered delete-on-exit.
    }
    unregister(path);
  }

  /** The index directory: the system property, then the environment variable, then the default. */
  static Path indexDirectory() {
    // The property-then-environment chain is the shared SettingsResolution (feature 086, ADR
    // 0114); the property names and the default directory are this index's policy.
    String configured = SettingsResolution.resolve(INDEX_DIR_PROPERTY, INDEX_DIR_ENV);
    if (configured == null) {
      return Path.of(System.getProperty("java.io.tmpdir"), DEFAULT_INDEX_DIR_NAME)
          .toAbsolutePath()
          .normalize();
    }
    return Path.of(configured).toAbsolutePath().normalize();
  }

  private static String prefix(String sourceKey, String configKey) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest((sourceKey + "\n" + configKey).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash, 0, 16);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available.", e);
    }
  }

  private static int bucket(String subject) {
    int hash = subject.hashCode();
    return (hash ^ (hash >>> 16)) & (BUCKETS - 1);
  }

  private static long headerLength(String sourceKey, String configKey) {
    return headerLength(
        sourceKey.getBytes(StandardCharsets.UTF_8).length,
        configKey.getBytes(StandardCharsets.UTF_8).length);
  }

  private static long headerLength(int sourceKeyBytes, int configKeyBytes) {
    // magic, version, source size, source modified, both keys with their lengths, entry count,
    // total length, and the bucket heads.
    return 4 + 4 + 8 + 8 + 4 + sourceKeyBytes + 4 + configKeyBytes + 8 + 8 + 8L * BUCKETS;
  }

  private static long[] emptyHeads() {
    long[] heads = new long[BUCKETS];
    Arrays.fill(heads, NO_NEXT);
    return heads;
  }

  private static void writeHeader(
      FileChannel channel,
      int magic,
      String sourceKey,
      String configKey,
      long sourceSize,
      long sourceModifiedMillis,
      long entryCount,
      long totalLength,
      long[] heads)
      throws IOException {
    byte[] sourceKeyBytes = sourceKey.getBytes(StandardCharsets.UTF_8);
    byte[] configKeyBytes = configKey.getBytes(StandardCharsets.UTF_8);
    ByteBuffer header =
        ByteBuffer.allocate(
            Math.toIntExact(headerLength(sourceKeyBytes.length, configKeyBytes.length)));
    header.putInt(magic);
    header.putInt(VERSION);
    header.putLong(sourceSize);
    header.putLong(sourceModifiedMillis);
    header.putInt(sourceKeyBytes.length);
    header.put(sourceKeyBytes);
    header.putInt(configKeyBytes.length);
    header.put(configKeyBytes);
    header.putLong(entryCount);
    header.putLong(totalLength);
    for (long head : heads) {
      header.putLong(head);
    }
    header.flip();
    writeFully(channel, header, 0);
  }

  private static void writeFully(FileChannel channel, ByteBuffer buffer, long position)
      throws IOException {
    long pos = position;
    while (buffer.hasRemaining()) {
      pos += channel.write(buffer, pos);
    }
  }

  /**
   * The header of a candidate index file, or {@code null} when the file is corrupt, truncated or
   * unreadable — a candidate that is never adopted and, when no live index holds it, deleted.
   */
  private static Header readHeader(Path candidate) {
    try (FileChannel channel = FileChannel.open(candidate, StandardOpenOption.READ);
        DataInputStream in = new DataInputStream(Channels.newInputStream(channel))) {
      long fileLength = channel.size();
      if (in.readInt() != MAGIC || in.readInt() != VERSION) {
        return null;
      }
      long sourceSize = in.readLong();
      long sourceModifiedMillis = in.readLong();
      String sourceKey = readKey(in);
      String configKey = readKey(in);
      if (sourceKey == null || configKey == null) {
        return null;
      }
      long entryCount = in.readLong();
      long totalLength = in.readLong();
      long headerLength = headerLength(sourceKey, configKey);
      if (entryCount < 0 || totalLength != fileLength || headerLength > totalLength) {
        return null;
      }
      long[] heads = new long[BUCKETS];
      for (int i = 0; i < BUCKETS; i++) {
        heads[i] = in.readLong();
        if (heads[i] != NO_NEXT && (heads[i] < headerLength || heads[i] + 20 > totalLength)) {
          return null;
        }
      }
      return new Header(
          sourceKey, configKey, sourceSize, sourceModifiedMillis, heads, headerLength, totalLength);
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  private static String readKey(DataInputStream in) throws IOException {
    int length = in.readInt();
    if (length < 0 || length > MAX_KEY_BYTES) {
      return null;
    }
    byte[] bytes = new byte[length];
    in.readFully(bytes);
    return new String(bytes, StandardCharsets.UTF_8);
  }

  private static long sizeOf(Path sourceFile) {
    try {
      return Files.size(sourceFile);
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be inspected.", e);
    }
  }

  private static long modifiedOf(Path sourceFile) {
    try {
      return Files.getLastModifiedTime(sourceFile).toMillis();
    } catch (IOException e) {
      throw new SourceException("The JSON data source could not be inspected.", e);
    }
  }

  private static synchronized void register(Path path) {
    LIVE.merge(path, 1, Integer::sum);
  }

  private static synchronized boolean isLive(Path path) {
    return LIVE.containsKey(path);
  }

  /** Releases one holder of the file and deletes it when the last holder let go. */
  private static synchronized void unregister(Path path) {
    Integer holders = LIVE.get(path);
    if (holders == null) {
      return;
    }
    if (holders > 1) {
      LIVE.put(path, holders - 1);
      return;
    }
    LIVE.remove(path);
    TempFiles.deleteQuietly(path);
  }
}
