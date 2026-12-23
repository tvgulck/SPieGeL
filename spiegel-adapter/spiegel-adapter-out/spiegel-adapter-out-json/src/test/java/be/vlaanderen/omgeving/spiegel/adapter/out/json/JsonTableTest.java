package be.vlaanderen.omgeving.spiegel.adapter.out.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Tests of the two reading strategies of the JSON source (feature 066, ADR 0094): the in-memory
 * read of phase 1 (ADR 0072) and the streaming read for files above the threshold.
 */
class JsonTableTest {

  private static final URI COUNTRIES = URI.create("classpath:/countries.json");
  private static final JsonReaderSettings STREAM = new JsonReaderSettings(0);
  private static final JsonReaderSettings IN_MEMORY = new JsonReaderSettings(Long.MAX_VALUE);

  private static Path write(Path dir, String name, String content) throws Exception {
    Path json = dir.resolve(name);
    Files.writeString(json, content);
    return json;
  }

  @Test
  void aSmallClasspathFileIsReadInMemory() {
    JsonTable table = JsonTable.load(COUNTRIES, "/items");

    assertThat(table.isStreaming()).isFalse();
    assertThat(table.rows()).hasSize(4);
    assertThatThrownBy(table::rowOffsets).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aFileAboveTheThresholdIsStreamed(@TempDir Path dir) throws Exception {
    Path json = write(dir, "streamed.json", "{\"items\":[{\"code\":\"BE\"},{\"code\":\"NL\"}]}");

    JsonTable table = JsonTable.load(json.toUri(), "/items", STREAM);

    assertThat(table.isStreaming()).isTrue();
    assertThat(table.rowOffsets()).hasSize(2);
    assertThatThrownBy(table::rows).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aFileAtOrBelowTheThresholdIsReadInMemory(@TempDir Path dir) throws Exception {
    Path json = write(dir, "small.json", "{\"items\":[{\"code\":\"BE\"}]}");

    // The threshold is exclusive: a file exactly as large as the threshold stays in memory.
    JsonTable atThreshold =
        JsonTable.load(json.toUri(), "/items", new JsonReaderSettings(Files.size(json)));
    JsonTable belowThreshold = JsonTable.load(json.toUri(), "/items", IN_MEMORY);

    assertThat(atThreshold.isStreaming()).isFalse();
    assertThat(atThreshold.rows()).hasSize(1);
    assertThat(belowThreshold.isStreaming()).isFalse();
    assertThatThrownBy(belowThreshold::rowOffsets).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aClasspathLocationAboveTheThresholdStreams() {
    // Feature 075 (ADR 0103): a classpath: resource above the threshold is spooled to a temporary
    // file and streamed — ADR 0094 kept every classpath: location in memory.
    JsonTable table = JsonTable.load(COUNTRIES, "/items", STREAM);

    assertThat(table.isStreaming()).isTrue();
    assertThat(table.rowOffsets()).hasSize(4);
    assertThatThrownBy(table::rows).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aClasspathLocationAtOrBelowTheThresholdIsReadInMemory() {
    JsonTable table = JsonTable.load(COUNTRIES, "/items", IN_MEMORY);

    assertThat(table.isStreaming()).isFalse();
    assertThat(table.rows()).hasSize(4);
    assertThatThrownBy(table::rowOffsets).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void useStreamingDecidesByTheSize(@TempDir Path dir) throws Exception {
    Path json = write(dir, "sized.json", "{\"items\":[{\"code\":\"BE\"}]}");

    assertThat(JsonTable.useStreaming(json.toUri(), STREAM)).isTrue();
    assertThat(JsonTable.useStreaming(json.toUri(), IN_MEMORY)).isFalse();
    // Feature 075 (ADR 0103): a classpath: resource decides by its size too, measured by spooling.
    assertThat(JsonTable.useStreaming(COUNTRIES, STREAM)).isTrue();
    assertThat(JsonTable.useStreaming(COUNTRIES, IN_MEMORY)).isFalse();
    assertThatThrownBy(() -> JsonTable.useStreaming(dir.resolve("missing.json").toUri(), STREAM))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> JsonTable.useStreaming(null, STREAM))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(
            () -> JsonTable.useStreaming(URI.create("http://example.org/x.json"), STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void resolveSourceSpoolsAClasspathResourceAboveTheThreshold() throws Exception {
    JsonTable.Source source = JsonTable.resolveSource(COUNTRIES, STREAM);

    assertThat(source.streaming()).isTrue();
    assertThat(source.spooled()).isTrue();
    assertThat(source.path()).isNotNull();
    try {
      // The spool holds exactly the resource's bytes.
      byte[] resource;
      try (InputStream in =
          JsonTableTest.class.getClassLoader().getResourceAsStream("countries.json")) {
        resource = in.readAllBytes();
      }
      assertThat(Files.readAllBytes(source.path())).isEqualTo(resource);
    } finally {
      Files.deleteIfExists(source.path());
    }
  }

  @Test
  void resolveSourceKeepsASmallClasspathResourceInMemoryWithoutASpool() {
    JsonTable.Source source = JsonTable.resolveSource(COUNTRIES, IN_MEMORY);

    assertThat(source.streaming()).isFalse();
    assertThat(source.spooled()).isFalse();
    assertThat(source.path()).isNull();
  }

  @Test
  void resolveSourceKeepsTheFileBasedDecisionUnchanged(@TempDir Path dir) throws Exception {
    Path json = write(dir, "sized.json", "{\"items\":[{\"code\":\"BE\"}]}");

    JsonTable.Source streaming = JsonTable.resolveSource(json.toUri(), STREAM);
    assertThat(streaming.streaming()).isTrue();
    assertThat(streaming.spooled()).isFalse();
    assertThat(streaming.path()).isEqualTo(json);

    JsonTable.Source inMemory = JsonTable.resolveSource(json.toUri(), IN_MEMORY);
    assertThat(inMemory.streaming()).isFalse();
    assertThat(inMemory.spooled()).isFalse();
    assertThat(inMemory.path()).isNull();
  }

  @Test
  void resolveSourceFailsFastOnAMissingClasspathResource() {
    assertThatThrownBy(
            () -> JsonTable.resolveSource(URI.create("classpath:/does-not-exist.json"), STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void resolveSourceFailsFastOnAMissingUrl() {
    assertThatThrownBy(() -> JsonTable.resolveSource(null, STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingYieldsTheSameRecordsAsTheInMemoryRead(@TempDir Path dir) throws Exception {
    Path json =
        write(
            dir,
            "records.json",
            "{\"items\":[{\"code\":\"BE\",\"name\":\"België\",\"population\":11700000},"
                + "{\"code\":\"NL\",\"note\":\"Low lands\",\"capital\":{\"name\":\"Amsterdam\"}}]}");

    List<JsonNode> inMemory = JsonTable.load(json.toUri(), "/items", IN_MEMORY).rows();
    List<Long> offsets = new ArrayList<>();
    List<JsonNode> streamed = new ArrayList<>();
    JsonTable.streamRows(
        json.toUri(),
        "/items",
        (offset, record) -> {
          offsets.add(offset);
          streamed.add(record);
        });

    // Same records, same order; the offsets are strictly increasing and seek back to the record.
    assertThat(streamed).isEqualTo(inMemory);
    assertThat(offsets).isSorted();
    assertThat(offsets).doesNotHaveDuplicates();
    for (int i = 0; i < offsets.size(); i++) {
      assertThat(JsonTable.readRow(json, offsets.get(i))).isEqualTo(inMemory.get(i));
    }
    // The streaming load holds exactly these offsets.
    assertThat(JsonTable.load(json.toUri(), "/items", STREAM).rowOffsets()).isEqualTo(offsets);
  }

  @Test
  void streamingResolvesANestedRowsPointer(@TempDir Path dir) throws Exception {
    Path json =
        write(dir, "nested.json", "{\"data\":{\"items\":[{\"code\":\"BE\"},{\"code\":\"NL\"}]}}");

    List<JsonNode> records = new ArrayList<>();
    JsonTable.streamRows(json.toUri(), "/data/items", (offset, record) -> records.add(record));

    assertThat(records).hasSize(2);
    assertThat(records.get(0).at("/code").asText()).isEqualTo("BE");
  }

  @Test
  void streamingResolvesAnArrayIndexSegment(@TempDir Path dir) throws Exception {
    Path json =
        write(
            dir, "indexed.json", "{\"payload\":[{\"items\":[{\"code\":\"BE\"}]},{\"items\":[]}]}");

    List<JsonNode> records = new ArrayList<>();
    JsonTable.streamRows(json.toUri(), "/payload/0/items", (offset, record) -> records.add(record));

    assertThat(records).hasSize(1);
    assertThat(records.get(0).at("/code").asText()).isEqualTo("BE");
  }

  @Test
  void streamingResolvesAnEscapedSegment(@TempDir Path dir) throws Exception {
    Path json = write(dir, "escaped.json", "{\"a/b\":[{\"code\":\"BE\"}]}");

    List<JsonNode> records = new ArrayList<>();
    JsonTable.streamRows(json.toUri(), "/a~1b", (offset, record) -> records.add(record));

    assertThat(records).hasSize(1);
  }

  @Test
  void streamingABlankPointerTakesTheRootArray(@TempDir Path dir) throws Exception {
    Path json = write(dir, "root.json", "[{\"code\":\"BE\"},{\"code\":\"NL\"}]");

    List<JsonNode> records = new ArrayList<>();
    JsonTable.streamRows(json.toUri(), null, (offset, record) -> records.add(record));

    assertThat(records).hasSize(2);
  }

  @Test
  void streamingFailsOnAMalformedDocument(@TempDir Path dir) throws Exception {
    // The syntax error sits after the rows array, inside the root value: the in-memory reader
    // parses the whole document, so the streaming reader must fail here too.
    Path json = write(dir, "malformed.json", "{\"items\":[{\"code\":\"BE\"}],\"tail\": }");

    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/items", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> JsonTable.load(json.toUri(), "/items", STREAM))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsOnContentTrailingTheRootValue(@TempDir Path dir) throws Exception {
    Path json = write(dir, "trailing.json", "{\"items\":[{\"code\":\"BE\"}]} {\"x\":1}");

    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/items", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsOnATruncatedDocument(@TempDir Path dir) throws Exception {
    Path json = write(dir, "truncated.json", "{\"items\":[{\"code\":\"BE\"}");

    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/items", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAMissingFile(@TempDir Path dir) {
    assertThatThrownBy(
            () -> JsonTable.streamRows(dir.resolve("missing.json").toUri(), "/items", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAnInvalidRowsPointer(@TempDir Path dir) throws Exception {
    Path json = write(dir, "pointer.json", "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "items", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastWhenTheRowsPointerDoesNotExist(@TempDir Path dir) throws Exception {
    Path json = write(dir, "missing-pointer.json", "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/nope", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastWhenTheRowsPointerDoesNotHoldAnArray(@TempDir Path dir) throws Exception {
    Path json = write(dir, "not-array.json", "{\"items\":[{\"code\":\"BE\"}]}");

    // /items/0 holds the first record (an object), not an array.
    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/items/0", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastWhenTheRowsPointerEndsInAScalar(@TempDir Path dir) throws Exception {
    Path json = write(dir, "scalar.json", "{\"items\":[{\"code\":\"BE\"}]}");

    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/items/0/code", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/items/0/code/x", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAnEmptyFile(@TempDir Path dir) throws Exception {
    Path json = write(dir, "empty.json", "");

    assertThatThrownBy(() -> JsonTable.streamRows(json.toUri(), "/items", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void streamingFailsFastOnAMissingUrl() {
    assertThatThrownBy(() -> JsonTable.streamRows(null, "/items", (o, r) -> {}))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void readRowFailsLoudlyOnABogusOffset(@TempDir Path dir) throws Exception {
    Path json = write(dir, "bogus.json", "{\"items\":[{\"code\":\"BE\"}]}");

    // Offset 3 lands inside the root object's first token, not on a record boundary.
    assertThatThrownBy(() -> JsonTable.readRow(json, 3)).isInstanceOf(SourceException.class);
  }
}
