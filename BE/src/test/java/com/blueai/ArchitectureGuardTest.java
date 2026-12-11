package com.blueai;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Automated architecture guard enforcing the Modular Monolith package layout,
 * class size ceilings, ResourceBundle paths, and layer import boundaries
 * documented in {@code BE/ARCHITECTURE.md}.
 */
class ArchitectureGuardTest {

    private static final int DEFAULT_MAX_LINES = 600;

    private static final Map<String, Integer> BASELINE_MAX_LINES = Map.of(
            "studio/service/DialogRuntimeService.java", 880,
            "product/pipeline/tier1/ProductQueryParser.java", 830,
            "product/pipeline/tier1/ProductCountryMatcher.java", 830,
            "rag/chat/locale/ReplyLanguagePolicy.java", 770,
            "rag/chat/service/RagChatReplyBuilder.java", 770,
            "product/locale/ArabicSalesInput.java", 730,
            "product/pipeline/tier1/ProductSelection.java", 730,
            "studio/service/BotRuntimeService.java", 720,
            "product/catalog/ProductCatalogService.java", 650,
            "rag/chat/service/RagChatService.java", 620
    );

    private static final Set<String> APPROVED_PRODUCT_SUBPACKAGES = Set.of(
            "catalog", "config", "controller", "locale", "model", "pipeline", "repository", "sync"
    );

    private static final Set<String> APPROVED_PIPELINE_SUBPACKAGES = Set.of("tier1", "tier2", "tier3");

    private static final Set<String> APPROVED_RAG_CHAT_SUBPACKAGES = Set.of(
            "controller", "dto", "guard", "locale", "service"
    );

    private static final Set<String> APPROVED_FEATURE_SUBPACKAGES = Set.of(
            "config", "controller", "dto", "model", "repository", "service"
    );

    private static final Set<String> FORBIDDEN_FLAT_MVC_ROOT_PACKAGES = Set.of(
            "controller", "service", "model", "repository", "view"
    );

    private static final Set<String> PRODUCT_LOW_LEVEL_PREFIXES = Set.of(
            "product/config/", "product/repository/", "product/sync/", "product/catalog/"
    );

    private static final Set<String> PRODUCT_FORBIDDEN_RAG_ORCHESTRATORS = Set.of(
            "import com.blueai.rag.chat.service.RagChatService;",
            "import com.blueai.rag.chat.service.RagChatTurnPipeline;",
            "import com.blueai.rag.chat.service.RagChatReplyBuilder;",
            "import com.blueai.rag.chat.service.RagChatDialogCoordinator;"
    );

    private static final Pattern CONTROLLER_IMPORT_PATTERN =
            Pattern.compile("^import\\s+com\\.blueai\\.[a-z0-9_.]+\\.controller\\..*");

    @Test
    void productPackageHasNoRootFilesAndUsesApprovedSubpackages() throws IOException {
        Path javaRoot = mainJavaRoot();
        Path productDir = javaRoot.resolve("product");

        assertThat(listDirectJavaFiles(productDir))
                .as("com.blueai.product must not place .java files at root (see BE/ARCHITECTURE.md)")
                .isEmpty();

        assertThat(listDirectSubdirs(productDir))
                .as("com.blueai.product subpackages must stay within approved structure (see BE/ARCHITECTURE.md)")
                .allMatch(APPROVED_PRODUCT_SUBPACKAGES::contains);

        Path pipelineDir = productDir.resolve("pipeline");
        assertThat(listDirectJavaFiles(pipelineDir))
                .as("com.blueai.product.pipeline root may only contain ProductConsultationPipeline.java")
                .containsExactly("ProductConsultationPipeline.java");

        assertThat(listDirectSubdirs(pipelineDir))
                .as("com.blueai.product.pipeline subpackages must only be tier1, tier2, tier3")
                .allMatch(APPROVED_PIPELINE_SUBPACKAGES::contains);
    }

    @Test
    void ragChatPackageKeepsOnlyPropertiesAtRootAndUsesApprovedSubpackages() throws IOException {
        Path javaRoot = mainJavaRoot();
        Path ragChatDir = javaRoot.resolve("rag").resolve("chat");

        assertThat(listDirectJavaFiles(ragChatDir))
                .as("com.blueai.rag.chat root may only contain RagChatProperties.java (see BE/ARCHITECTURE.md)")
                .containsExactly("RagChatProperties.java");

        assertThat(listDirectSubdirs(ragChatDir))
                .as("com.blueai.rag.chat subpackages must stay within approved structure (see BE/ARCHITECTURE.md)")
                .allMatch(APPROVED_RAG_CHAT_SUBPACKAGES::contains);

        assertThat(listDirectSubdirs(ragChatDir.resolve("locale")))
                .as("com.blueai.rag.chat.locale may only contain the languages subpackage")
                .allMatch(name -> "languages".equals(name));
    }

    @Test
    void hubcoreAndCustomerPackagesHaveNoRootFilesAndUseApprovedSubpackages() throws IOException {
        Path javaRoot = mainJavaRoot();

        assertThat(listDirectSubdirs(javaRoot))
                .as("Root com.blueai must never contain flat horizontal MVC packages")
                .noneMatch(FORBIDDEN_FLAT_MVC_ROOT_PACKAGES::contains);

        for (String featurePackage : List.of("hubcore", "customer")) {
            Path featureDir = javaRoot.resolve(featurePackage);
            assertThat(featureDir)
                    .as("Expected feature module package com.blueai.%s to exist", featurePackage)
                    .isDirectory();

            assertThat(listDirectJavaFiles(featureDir))
                    .as("com.blueai.%s must not place .java files at root (see BE/ARCHITECTURE.md)", featurePackage)
                    .isEmpty();

            assertThat(listDirectSubdirs(featureDir))
                    .as("com.blueai.%s subpackages must stay within approved structure (see BE/ARCHITECTURE.md)", featurePackage)
                    .allMatch(APPROVED_FEATURE_SUBPACKAGES::contains);
        }
    }

    @Test
    void localeAndGuardClassesStayInDedicatedSubpackages() throws IOException {
        Path javaRoot = mainJavaRoot();
        List<String> violations = new ArrayList<>();

        for (Path file : listAllJavaFiles(javaRoot)) {
            String rel = toRelativeUnixPath(javaRoot, file);
            String fileName = file.getFileName().toString();
            if (fileName.endsWith("SalesInput.java") && !rel.startsWith("product/locale/")) {
                violations.add(rel + " -> must reside in product/locale/");
            }
            if (fileName.endsWith("Language.java") && !rel.startsWith("rag/chat/locale/languages/")) {
                violations.add(rel + " -> must reside in rag/chat/locale/languages/");
            }
            if ((rel.startsWith("product/") || rel.startsWith("rag/chat/"))
                    && fileName.endsWith("Guard.java")
                    && !rel.startsWith("rag/chat/guard/")) {
                violations.add(rel + " -> must reside in rag/chat/guard/");
            }
        }

        assertThat(violations)
                .as("Locale and Guard classes must live in their dedicated subpackages (see BE/ARCHITECTURE.md)")
                .isEmpty();
    }

    @Test
    void resourceBundlesAndArchitectureGuideStayInPlace() throws IOException {
        Path beRoot = resolveBeRoot();
        assertThat(beRoot.resolve("ARCHITECTURE.md"))
                .exists()
                .isNotEmptyFile();

        Path resourcesRoot = beRoot.resolve("src/main/resources");
        assertThat(resourcesRoot.resolve("com/blueai/product/labels.properties")).isRegularFile();

        Path ragChatResDir = resourcesRoot.resolve("com/blueai/rag/chat");
        assertThat(listMatchingFiles(ragChatResDir, "messages_", ".properties"))
                .as("messages_*.properties ResourceBundles must remain under com/blueai/rag/chat")
                .isNotEmpty();
        assertThat(listMatchingFiles(ragChatResDir, "ui_terms_", ".properties"))
                .as("ui_terms_*.properties ResourceBundles must remain under com/blueai/rag/chat")
                .isNotEmpty();
    }

    @Test
    void javaClassesStayWithinLineCountCeilings() throws IOException {
        Path javaRoot = mainJavaRoot();
        List<String> violations = new ArrayList<>();

        for (Path file : listAllJavaFiles(javaRoot)) {
            String rel = toRelativeUnixPath(javaRoot, file);
            int lineCount = Files.readAllLines(file, StandardCharsets.UTF_8).size();
            int ceiling = BASELINE_MAX_LINES.getOrDefault(rel, DEFAULT_MAX_LINES);
            if (lineCount > ceiling) {
                violations.add(rel + " (" + lineCount + " lines > max " + ceiling + ")");
            }
        }

        assertThat(violations)
                .as("Split new responsibilities into a focused class in the proper subpackage (see BE/ARCHITECTURE.md)")
                .isEmpty();
    }

    @Test
    void moduleAndTierImportBoundariesHold() throws IOException {
        Path javaRoot = mainJavaRoot();
        List<String> violations = new ArrayList<>();

        for (Path file : listAllJavaFiles(javaRoot)) {
            String rel = toRelativeUnixPath(javaRoot, file);
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String rawLine : lines) {
                String line = rawLine.trim();
                if (!line.startsWith("import com.blueai.")) {
                    continue;
                }
                checkImportRule(rel, line, violations);
            }
        }

        assertThat(violations)
                .as("Module and tier import boundaries violated (see BE/ARCHITECTURE.md)")
                .isEmpty();
    }

    private static void checkImportRule(String rel, String importLine, List<String> violations) {
        if (PRODUCT_LOW_LEVEL_PREFIXES.stream().anyMatch(rel::startsWith)) {
            if (importLine.startsWith("import com.blueai.rag.")
                    || importLine.startsWith("import com.blueai.studio.")
                    || importLine.startsWith("import com.blueai.ai.task.")) {
                violations.add(rel + ": low-level product package must not import " + importLine);
            }
        }
        if (rel.startsWith("product/")) {
            if (importLine.startsWith("import com.blueai.studio.")
                    || importLine.startsWith("import com.blueai.ai.task.")
                    || importLine.startsWith("import com.blueai.rag.chat.controller.")
                    || PRODUCT_FORBIDDEN_RAG_ORCHESTRATORS.contains(importLine)) {
                violations.add(rel + ": product module must not import " + importLine);
            }
        }
        if ((rel.startsWith("product/pipeline/tier1/") || rel.startsWith("product/pipeline/tier2/"))
                && importLine.startsWith("import com.blueai.product.pipeline.tier3.")) {
            violations.add(rel + ": tier1/tier2 must not depend on tier3 -> " + importLine);
        }
        if (rel.startsWith("hubcore/") || rel.startsWith("customer/")) {
            if (importLine.startsWith("import com.blueai.product.")
                    || importLine.startsWith("import com.blueai.rag.chat.controller.")
                    || PRODUCT_FORBIDDEN_RAG_ORCHESTRATORS.contains(importLine)) {
                violations.add(rel + ": " + moduleName(rel) + " must not import " + importLine);
            }
            if (CONTROLLER_IMPORT_PATTERN.matcher(importLine).matches()
                    && !importLine.startsWith("import com.blueai." + moduleName(rel) + ".controller.")) {
                violations.add(rel + ": " + moduleName(rel) + " must not import cross-module controller -> " + importLine);
            }
        }
        if (!rel.contains("/controller/") && !rel.contains("/exception/")
                && CONTROLLER_IMPORT_PATTERN.matcher(importLine).matches()) {
            violations.add(rel + ": non-controller package must not import controller -> " + importLine);
        }
    }

    private static String moduleName(String rel) {
        int slash = rel.indexOf('/');
        return slash > 0 ? rel.substring(0, slash) : rel;
    }

    private static Path resolveBeRoot() {
        for (Path candidate : List.of(
                Path.of("."),
                Path.of("BE"),
                Path.of("BlueAI_Platform_repo", "BE"))) {
            if (Files.isDirectory(candidate.resolve("src/main/java/com/blueai"))) {
                return candidate.normalize();
            }
        }
        throw new IllegalStateException("Cannot locate BE/src/main/java/com/blueai from working dir: " + Path.of("").toAbsolutePath());
    }

    private static Path mainJavaRoot() {
        return resolveBeRoot().resolve("src/main/java/com/blueai");
    }

    private static List<String> listDirectJavaFiles(Path dir) throws IOException {
        return listMatchingFiles(dir, "", ".java");
    }

    private static List<String> listMatchingFiles(Path dir, String prefix, String suffix) throws IOException {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> name.startsWith(prefix) && name.endsWith(suffix))
                    .sorted()
                    .toList();
        }
    }

    private static List<String> listDirectSubdirs(Path dir) throws IOException {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .sorted()
                    .toList();
        }
    }

    private static List<Path> listAllJavaFiles(Path root) throws IOException {
        try (Stream<Path> stream = Files.walk(root)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .toList();
        }
    }

    private static String toRelativeUnixPath(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }
}
