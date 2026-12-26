package be.vlaanderen.omgeving.spiegel.tools.labels;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/**
 * Test fixture: writes a temporary reviewed data-source configuration (YAML under {@code
 * spiegel.data-sources}, ADR 0028) for the config-coupled credential resolution tests (product
 * owner follow-up choice "Koppel aan bronconfiguratie", spec 094, AC-2.1).
 *
 * <p>Review turn 2, finding 2: the request endpoint must match the bound data source's URL, so the
 * fixture carries the <b>actual stub endpoint URL</b> — tests never send source A's credentials to
 * endpoint B.
 */
final class ReviewedConfigFixtures {

  private ReviewedConfigFixtures() {}

  /** A reviewed YAML holding one data source with the given URL, credential-key and level keys. */
  static String dataSourceYaml(
      String name, URI url, String credentialKey, Map<String, String> levelCredentialKeys) {
    StringBuilder yaml = new StringBuilder();
    yaml.append("spiegel:\n  data-sources:\n    ").append(name).append(":\n");
    yaml.append("      kind: sparql\n");
    if (url != null) {
      yaml.append("      url: ").append(url).append("\n");
    }
    if (credentialKey != null) {
      yaml.append("      credential-key: ").append(credentialKey).append("\n");
    }
    if (!levelCredentialKeys.isEmpty()) {
      yaml.append("      level-credential-keys:\n");
      levelCredentialKeys.forEach(
          (level, key) ->
              yaml.append("        ").append(level).append(": ").append(key).append("\n"));
    }
    return yaml.toString();
  }

  /** Writes the given reviewed YAML to a file in the directory and returns the file. */
  static Path write(Path dir, String fileName, String yaml) throws IOException {
    Path file = dir.resolve(fileName);
    Files.writeString(file, yaml);
    return file;
  }

  /**
   * Writes a reviewed config for one source whose URL is the given endpoint and whose public
   * credential key is the given key.
   */
  static Path writePublicKeyConfig(Path dir, String source, URI url, String publicKey)
      throws IOException {
    return write(
        dir, "reviewed-" + source + ".yaml", dataSourceYaml(source, url, publicKey, Map.of()));
  }

  /** Appends {@code --config <file> --source <name>} to the given command-line arguments. */
  static String[] withConfig(String[] args, Path configFile, String source) {
    String[] result = Arrays.copyOf(args, args.length + 4);
    result[args.length] = "--config";
    result[args.length + 1] = configFile.toString();
    result[args.length + 2] = "--source";
    result[args.length + 3] = source;
    return result;
  }
}
