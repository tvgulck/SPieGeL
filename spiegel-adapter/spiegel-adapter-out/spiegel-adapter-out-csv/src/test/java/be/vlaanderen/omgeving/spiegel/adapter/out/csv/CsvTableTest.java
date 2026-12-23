package be.vlaanderen.omgeving.spiegel.adapter.out.csv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests of the threshold-based CSV reading (feature 065, FR-DS-02, phase 3): a small file is
 * materialised exactly as in phase 1, a file beyond the threshold is parsed in one pass but not
 * retained, and the streaming reader delivers the header and every row without holding the file.
 */
class CsvTableTest {

  @Test
  void loadMaterialisesASmallFileAsBefore() {
    CsvTable table = CsvTable.load(URI.create("classpath:/countries.csv"));

    assertThat(table.materialised()).isTrue();
    assertThat(table.header()).containsExactly("code", "name", "population", "note");
    assertThat(table.rows()).hasSize(4);
    Map<String, String> first = table.rows().get(0);
    assertThat(first.get("code")).isEqualTo("BE");
    assertThat(first.get("name")).isEqualTo("Belgie");
    assertThat(first.get("population")).isEqualTo("11700000");
    // An empty cell is an empty string, not null.
    assertThat(first.get("note")).isEmpty();
  }

  @Test
  void loadRetainsRowsUpToTheThreshold(@TempDir Path dir) throws IOException {
    Path csv = writeCsv(dir, "three.csv", 3);

    CsvTable table = CsvTable.load(csv.toUri(), 3);

    assertThat(table.materialised()).isTrue();
    assertThat(table.rows()).hasSize(3);
  }

  @Test
  void loadDiscardsRowsBeyondTheThresholdButKeepsTheHeader(@TempDir Path dir) throws IOException {
    Path csv = writeCsv(dir, "four.csv", 4);

    CsvTable table = CsvTable.load(csv.toUri(), 3);

    assertThat(table.materialised()).isFalse();
    // Feature 075 (ADR 0103): rows() refuses on a non-materialised table, converged with the JSON
    // mirror's error contract — it formerly returned an empty list.
    assertThatThrownBy(table::rows).isInstanceOf(IllegalStateException.class);
    assertThat(table.header()).containsExactly("code", "name", "population", "note");
  }

  @Test
  void loadWithAZeroThresholdAlwaysStreams(@TempDir Path dir) throws IOException {
    Path csv = writeCsv(dir, "one.csv", 1);

    CsvTable table = CsvTable.load(csv.toUri(), 0);

    assertThat(table.materialised()).isFalse();
    assertThatThrownBy(table::rows).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void loadWithTheDefaultThresholdStreamsALargeGeneratedFile(@TempDir Path dir) throws IOException {
    Path csv = writeCsv(dir, "large.csv", CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS + 1);

    CsvTable table = CsvTable.load(csv.toUri());

    assertThat(table.materialised()).isFalse();
    assertThatThrownBy(table::rows).isInstanceOf(IllegalStateException.class);
    assertThat(table.header()).containsExactly("code", "name", "population", "note");
  }

  @Test
  void aNegativeThresholdFailsFast(@TempDir Path dir) throws IOException {
    Path csv = writeCsv(dir, "one.csv", 1);

    assertThatThrownBy(() -> CsvTable.load(csv.toUri(), -1))
        .isInstanceOf(SourceException.class)
        .hasMessageContaining("negative");
  }

  @Test
  void aMissingFileFailsFast() {
    assertThatThrownBy(() -> CsvTable.load(URI.create("classpath:/does-not-exist.csv")))
        .isInstanceOf(SourceException.class);
  }

  @Test
  void anUnparseableFileFailsFast(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("broken.csv");
    Files.writeString(csv, "code,name\nBE,Belgie\nNL,\"Nederland\n");

    assertThatThrownBy(() -> CsvTable.load(csv.toUri())).isInstanceOf(SourceException.class);
  }

  @Test
  void streamDeliversTheHeaderThenEveryRowInFileOrder(@TempDir Path dir) throws IOException {
    Path csv = dir.resolve("short.csv");
    Files.writeString(csv, "code,name,population\nBE,Belgie,11700000\nNL,Nederland\n");
    List<String> events = new ArrayList<>();

    CsvReader.stream(
        csv.toUri(),
        new CsvRowListener() {
          @Override
          public void onHeader(List<String> header) {
            events.add("header:" + header);
          }

          @Override
          public void onRow(Map<String, String> row) {
            events.add("row:" + row.get("code") + ":" + row.get("population"));
          }
        });

    assertThat(events)
        .containsExactly("header:[code, name, population]", "row:BE:11700000", "row:NL:null");
  }

  @Test
  void streamRefusesAnUnsupportedScheme() {
    assertThatThrownBy(
            () -> CsvReader.stream(URI.create("https://example.org/countries.csv"), row -> {}))
        .isInstanceOf(SourceException.class);
  }

  /** Writes a generated CSV of {@code rows} data rows with the countries header. */
  private static Path writeCsv(Path dir, String name, int rows) throws IOException {
    StringBuilder content = new StringBuilder("code,name,population,note\n");
    for (int i = 0; i < rows; i++) {
      content.append("C").append(i).append(",Name ").append(i).append(',').append(i).append(",\n");
    }
    Path csv = dir.resolve(name);
    Files.writeString(csv, content.toString());
    return csv;
  }
}
