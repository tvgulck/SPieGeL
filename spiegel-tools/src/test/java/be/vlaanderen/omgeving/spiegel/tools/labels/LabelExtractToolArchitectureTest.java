package be.vlaanderen.omgeving.spiegel.tools.labels;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/**
 * Off-request execution (NFR-SEC-06), checked as an architecture/dependency rule rather than by
 * counting requests: no runtime module's production sources or POM may reference the extraction
 * tool or depend on the {@code spiegel-tools} artifact, so nothing in request handling can invoke
 * it — the tool runs only when the refresh CI job invokes its command line.
 *
 * <p>The check walks each runtime module recursively (the adapter modules are nested), scanning
 * every {@code src/main} Java source for references to the tool's package and classes, and every
 * POM for a dependency on the {@code spiegel-tools} artifact. A vacuity guard asserts that the scan
 * actually covered the runtime sources, so the rule cannot pass by finding nothing to scan. The
 * repository root is located by walking up from the working directory (the module directory under
 * Maven, the repository root under a direct runner).
 *
 * <p>A second rule parses and attributes every tools production source with the JDK compiler,
 * resolving executable symbols rather than comparing invocation spellings. It permits exactly one
 * delegation — {@code run(resolved, clock, secrets)} inside the {@code public static} five-argument
 * config-aware method — to the exact {@code static} package-private engine returning {@code Result}
 * and taking {@code (Options, Clock, SecretResolver)}. Every other three-argument {@code run}
 * invocation, including unresolved ones and any change to that engine signature, is rejected, plus
 * every {@code run} method reference. The CLI main's own {@code run(args, System.out, System.err)}
 * call is recognized only when symbol resolution proves it belongs to {@code LabelExtractTool} and
 * its exact signature and arguments match; this is not an exemption for unresolved or
 * static-imported calls. This closes the tools-internal regression gate without restoring a public
 * raw-key route. What these checks do not prove: the behaviour of the owner-external CI job.
 */
class LabelExtractToolArchitectureTest {

  private static final List<String> RUNTIME_MODULES =
      List.of(
          "spiegel-model",
          "spiegel-application",
          "spiegel-filereader",
          "spiegel-adapter",
          "spiegel-bootstrap");

  private static final List<String> FORBIDDEN_REFERENCES =
      List.of("spiegel.tools.labels", "LabelExtractTool", "LabelExtractor");

  private static final String EXTRACTOR_CLASS_NAME =
      "be.vlaanderen.omgeving.spiegel.tools.labels.LabelExtractor";
  private static final String CLI_CLASS_NAME =
      "be.vlaanderen.omgeving.spiegel.tools.labels.LabelExtractTool";
  private static final String OPTIONS_CLASS_NAME = EXTRACTOR_CLASS_NAME + ".Options";
  private static final String RESULT_CLASS_NAME = EXTRACTOR_CLASS_NAME + ".Result";
  private static final String SECRET_RESOLVER_CLASS_NAME =
      "be.vlaanderen.omgeving.spiegel.tools.labels.SecretResolver";
  private static final String CLOCK_CLASS_NAME = "java.time.Clock";

  /** Vacuity guard: the runtime modules hold well over a hundred production sources today. */
  private static final int MINIMUM_SOURCES_SCANNED = 100;

  @Test
  void noRuntimeModuleReferencesTheExtractionTool() throws IOException {
    Path root = repositoryRoot();
    List<String> violations = new ArrayList<>();
    Map<String, Integer> scannedPerModule = new LinkedHashMap<>();
    for (String module : RUNTIME_MODULES) {
      Path moduleDir = root.resolve(module);
      if (!Files.isDirectory(moduleDir)) {
        continue;
      }
      int scanned = 0;
      try (Stream<Path> files = Files.walk(moduleDir)) {
        for (Path file : files.filter(Files::isRegularFile).toList()) {
          String name = file.getFileName().toString();
          if (name.equals("pom.xml")) {
            if (Files.readString(file).contains("spiegel-tools")) {
              violations.add(root.relativize(file) + " depends on the spiegel-tools artifact");
            }
          } else if (name.endsWith(".java") && file.toString().contains("/src/main/")) {
            scanned++;
            String content = Files.readString(file);
            for (String reference : FORBIDDEN_REFERENCES) {
              if (content.contains(reference)) {
                violations.add(root.relativize(file) + " references " + reference);
              }
            }
          }
        }
      }
      scannedPerModule.put(module, scanned);
    }
    // Vacuity guard: every runtime module must have contributed production sources to the scan.
    assertThat(scannedPerModule.values()).allMatch(count -> count > 0);
    assertThat(scannedPerModule.values().stream().mapToInt(Integer::intValue).sum())
        .isGreaterThanOrEqualTo(MINIMUM_SOURCES_SCANNED);
    assertThat(violations)
        .as("no runtime module may reference the off-line extraction tool (NFR-SEC-06)")
        .isEmpty();
  }

  @Test
  void onlyTheValidatedConfigAwareEntryDelegatesToTheThreeArgumentEngine() throws IOException {
    Path root = repositoryRoot();
    Path production = root.resolve("spiegel-tools/src/main/java");
    List<Path> sources;
    try (Stream<Path> files = Files.walk(production)) {
      sources =
          files
              .filter(file -> Files.isRegularFile(file) && file.toString().endsWith(".java"))
              .sorted()
              .toList();
    }
    assertThat(sources.size()).isGreaterThanOrEqualTo(6);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    assertThat(compiler).as("these tests run on a JDK, not a JRE").isNotNull();

    List<String> violations = new ArrayList<>();
    AtomicInteger parsedSources = new AtomicInteger();
    AtomicInteger validatedDelegations = new AtomicInteger();
    AtomicInteger cliMainCalls = new AtomicInteger();
    try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, null)) {
      JavacTask task =
          (JavacTask)
              compiler.getTask(
                  null,
                  fileManager,
                  null,
                  List.of("-proc:none", "-classpath", compilationClassPath(root)),
                  null,
                  fileManager.getJavaFileObjectsFromPaths(sources));
      List<CompilationUnitTree> units = new ArrayList<>();
      task.parse().forEach(units::add);
      task.analyze();
      Trees trees = Trees.instance(task);
      for (CompilationUnitTree unit : units) {
        parsedSources.incrementAndGet();
        String fileName = Path.of(unit.getSourceFile().toUri()).getFileName().toString();
        new TreePathScanner<Void, Void>() {
          private MethodTree enclosingMethod;

          @Override
          public Void visitMethod(MethodTree method, Void unused) {
            MethodTree previousMethod = enclosingMethod;
            enclosingMethod = method;
            Void scanned = super.visitMethod(method, unused);
            enclosingMethod = previousMethod;
            return scanned;
          }

          private boolean insideConfigAwareEntry() {
            if (enclosingMethod == null || !enclosingMethod.getName().contentEquals("run")) {
              return false;
            }
            if (!enclosingMethod.getModifiers().getFlags().contains(Modifier.PUBLIC)
                || !enclosingMethod.getModifiers().getFlags().contains(Modifier.STATIC)) {
              return false;
            }
            List<? extends VariableTree> parameters = enclosingMethod.getParameters();
            return parameters.size() == 5
                && parameters.get(0).getType().toString().equals("Path")
                && parameters.get(1).getType().toString().equals("String")
                && parameters.get(2).getType().toString().equals("Options")
                && parameters.get(3).getType().toString().equals("Clock")
                && parameters.get(4).getType().toString().equals("SecretResolver");
          }

          private String invocationName(MethodInvocationTree invocation) {
            ExpressionTree select = invocation.getMethodSelect();
            if (select instanceof IdentifierTree identifier) {
              return identifier.getName().toString();
            }
            if (select instanceof MemberSelectTree memberSelect) {
              return memberSelect.getIdentifier().toString();
            }
            return select.toString();
          }

          private boolean isRunOwnedBy(Element element, String className) {
            if (!(element instanceof ExecutableElement executable)
                || !executable.getSimpleName().contentEquals("run")) {
              return false;
            }
            return executable.getEnclosingElement() instanceof TypeElement type
                && type.getQualifiedName().contentEquals(className);
          }

          private boolean isEngine(Element element) {
            if (!(element instanceof ExecutableElement executable)
                || !executable.getModifiers().contains(Modifier.STATIC)
                || executable.getModifiers().contains(Modifier.PUBLIC)
                || executable.getModifiers().contains(Modifier.PROTECTED)
                || executable.getModifiers().contains(Modifier.PRIVATE)) {
              return false;
            }
            List<? extends VariableElement> parameters = executable.getParameters();
            return isRunOwnedBy(executable, EXTRACTOR_CLASS_NAME)
                && executable.getReturnType().toString().equals(RESULT_CLASS_NAME)
                && parameters.size() == 3
                && parameters.get(0).asType().toString().equals(OPTIONS_CLASS_NAME)
                && parameters.get(1).asType().toString().equals(CLOCK_CLASS_NAME)
                && parameters.get(2).asType().toString().equals(SECRET_RESOLVER_CLASS_NAME);
          }

          private boolean isCliMainCall(MethodInvocationTree invocation) {
            if (!fileName.equals("LabelExtractTool.java")
                || enclosingMethod == null
                || !enclosingMethod.getName().contentEquals("main")
                || !(invocation.getMethodSelect() instanceof IdentifierTree)
                || !enclosingMethod.getModifiers().getFlags().contains(Modifier.PUBLIC)
                || !enclosingMethod.getModifiers().getFlags().contains(Modifier.STATIC)) {
              return false;
            }
            List<? extends VariableTree> parameters = enclosingMethod.getParameters();
            if (parameters.size() != 1
                || !parameters.get(0).getType().toString().equals("String[]")) {
              return false;
            }
            List<? extends ExpressionTree> arguments = invocation.getArguments();
            return arguments.size() == 3
                && arguments.get(0).toString().equals("args")
                && arguments.get(1).toString().equals("System.out")
                && arguments.get(2).toString().equals("System.err");
          }

          @Override
          public Void visitMethodInvocation(MethodInvocationTree invocation, Void unused) {
            if (!invocationName(invocation).equals("run")
                || invocation.getArguments().size() != 3) {
              return super.visitMethodInvocation(invocation, unused);
            }
            Element element = trees.getElement(getCurrentPath());
            boolean validatedDelegation =
                fileName.equals("LabelExtractor.java")
                    && insideConfigAwareEntry()
                    && isEngine(element)
                    && invocation.getMethodSelect() instanceof IdentifierTree
                    && invocation.getArguments().get(0).toString().equals("resolved")
                    && invocation.getArguments().get(1).toString().equals("clock")
                    && invocation.getArguments().get(2).toString().equals("secrets");
            if (validatedDelegation) {
              validatedDelegations.incrementAndGet();
            } else if (isCliMainCall(invocation) && isRunOwnedBy(element, CLI_CLASS_NAME)) {
              cliMainCalls.incrementAndGet();
            } else {
              violations.add(
                  fileName
                      + ": unvalidated three-argument run call `"
                      + invocation
                      + "` (resolved to "
                      + element
                      + ")");
            }
            return super.visitMethodInvocation(invocation, unused);
          }

          @Override
          public Void visitMemberReference(MemberReferenceTree reference, Void unused) {
            if (reference.getName().contentEquals("run")) {
              violations.add(fileName + ": run method reference `" + reference + "`");
            }
            return super.visitMemberReference(reference, unused);
          }
        }.scan(unit, null);
      }
    }

    assertThat(parsedSources.get()).isEqualTo(sources.size());
    assertThat(validatedDelegations.get())
        .as("the scan must find the one validated delegation, so it cannot pass vacuously")
        .isEqualTo(1);
    assertThat(cliMainCalls.get())
        .as("the symbol-resolved, unrelated CLI main call must be pinned exactly once")
        .isEqualTo(1);
    assertThat(violations)
        .as("every other three-argument run form and every run method reference is forbidden")
        .isEmpty();
  }

  /** Class path for attribution in both the direct runner and Maven Surefire. */
  private static String compilationClassPath(Path root) {
    StringBuilder classPath = new StringBuilder();
    for (String property : List.of("surefire.test.class.path", "java.class.path")) {
      String value = System.getProperty(property);
      if (value != null && !value.isBlank()) {
        if (classPath.length() > 0) {
          classPath.append(File.pathSeparator);
        }
        classPath.append(value);
      }
    }
    for (String entry :
        List.of(
            "spiegel-tools/target/classes",
            "spiegel-tools/target/lib/*",
            "spiegel-bootstrap/target/classes",
            "spiegel-model/target/classes",
            "spiegel-application/target/classes")) {
      if (classPath.length() > 0) {
        classPath.append(File.pathSeparator);
      }
      classPath.append(root.resolve(entry));
    }
    return classPath.toString();
  }

  /** The repository root: the first parent holding the runtime modules and the parent POM. */
  private static Path repositoryRoot() {
    Path start = Path.of("").toAbsolutePath();
    for (Path candidate = start; candidate != null; candidate = candidate.getParent()) {
      if (Files.isDirectory(candidate.resolve("spiegel-adapter"))
          && Files.isDirectory(candidate.resolve("spiegel-bootstrap"))
          && Files.exists(candidate.resolve("pom.xml"))) {
        return candidate;
      }
    }
    throw new IllegalStateException("repository root not found from " + start);
  }
}
