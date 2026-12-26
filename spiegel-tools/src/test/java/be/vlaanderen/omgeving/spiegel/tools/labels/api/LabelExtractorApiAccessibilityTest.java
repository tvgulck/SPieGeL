package be.vlaanderen.omgeving.spiegel.tools.labels.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.tools.labels.ExtractFailedException;
import be.vlaanderen.omgeving.spiegel.tools.labels.LabelExtractor;
import be.vlaanderen.omgeving.spiegel.tools.labels.SecretResolver;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Compilation and linkage evidence for the public programmatic API from another package. */
class LabelExtractorApiAccessibilityTest {

  @TempDir Path dir;

  @Test
  void publicConfigAwareApiCompilesAndInjectsResolverFromADifferentPackage() throws Exception {
    URI endpoint = URI.create("http://127.0.0.1:1/sparql");
    Path config = dir.resolve("reviewed.yaml");
    Files.writeString(
        config,
        "spiegel:\n  data-sources:\n    external:\n      kind: sparql\n      url: "
            + endpoint
            + "\n      credential-key: external-public\n");
    AtomicReference<String> resolvedKey = new AtomicReference<>();
    SecretResolver secrets =
        key -> {
          resolvedKey.set(key);
          return Optional.empty();
        };
    LabelExtractor.Options options =
        new LabelExtractor.Options(
            endpoint,
            "SELECT ?resource ?predicate ?label WHERE { ?resource ?predicate ?label } LIMIT 1",
            dir.resolve("out.ttl"),
            10,
            "external",
            endpoint,
            Set.of("en", "nl"),
            Duration.ofSeconds(1),
            null);

    assertThatThrownBy(
            () -> LabelExtractor.run(config, "external", options, Clock.systemUTC(), secrets))
        .isInstanceOf(ExtractFailedException.class)
        .hasMessageContaining("resolves to no secret");
    assertThat(resolvedKey.get()).isEqualTo("external-public");
    assertThat(dir.resolve("out.ttl")).doesNotExist();
  }

  @Test
  void engineIsPackagePrivateStaticAndPublicApiSignaturesRemainExact() throws Exception {
    Method engine =
        LabelExtractor.class.getDeclaredMethod(
            "run", LabelExtractor.Options.class, Clock.class, SecretResolver.class);

    assertThat(engine.getReturnType()).isEqualTo(LabelExtractor.Result.class);
    assertThat(Modifier.isStatic(engine.getModifiers())).isTrue();
    assertThat(Modifier.isPublic(engine.getModifiers())).isFalse();
    assertThat(Modifier.isProtected(engine.getModifiers())).isFalse();
    assertThat(Modifier.isPrivate(engine.getModifiers())).isFalse();
    // This test is in a different package: the engine must not be accessible to this caller.
    assertThat(engine.canAccess(null)).isFalse();

    assertPublicStaticRun(LabelExtractor.Options.class);
    assertPublicStaticRun(LabelExtractor.Options.class, Clock.class);
    assertPublicStaticRun(
        Path.class, String.class, LabelExtractor.Options.class, Clock.class, SecretResolver.class);
  }

  private static void assertPublicStaticRun(Class<?>... parameterTypes) throws Exception {
    Method method = LabelExtractor.class.getDeclaredMethod("run", parameterTypes);
    assertThat(method.getReturnType()).isEqualTo(LabelExtractor.Result.class);
    assertThat(Modifier.isPublic(method.getModifiers())).isTrue();
    assertThat(Modifier.isStatic(method.getModifiers())).isTrue();
    assertThat(method.canAccess(null)).isTrue();
  }
}
