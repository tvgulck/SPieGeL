package be.vlaanderen.omgeving.spiegel.filereader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests of the shared temporary-file hygiene (feature 086, ADR 0114). */
class TempFilesTest {

  @Test
  void deleteQuietlyDeletesAnExistingFile(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("temp.txt");
    Files.writeString(file, "x");

    TempFiles.deleteQuietly(file);

    assertThat(file).doesNotExist();
  }

  @Test
  void deleteQuietlyIgnoresAMissingFile(@TempDir Path dir) {
    Path missing = dir.resolve("missing.txt");

    assertThatCode(() -> TempFiles.deleteQuietly(missing)).doesNotThrowAnyException();
  }

  @Test
  void deleteOnExitKeepsTheFileUntilTheJvmExits(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("temp.txt");
    Files.writeString(file, "x");

    TempFiles.deleteOnExit(file);

    assertThat(file).exists();
  }
}
