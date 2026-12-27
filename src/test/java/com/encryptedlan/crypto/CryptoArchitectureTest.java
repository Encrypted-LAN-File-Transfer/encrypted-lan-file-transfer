package com.encryptedlan.crypto;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.util.JavacTask;
import org.junit.jupiter.api.Test;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Guards M3 production imports; this is not a whole-project bytecode dependency audit. */
class CryptoArchitectureTest {
    private static final List<String> FORBIDDEN_IMPORTS = List.of(
            "com.encryptedlan.network.", "com.encryptedlan.transfer.",
            "com.encryptedlan.contact.", "com.encryptedlan.persistence.",
            "com.encryptedlan.ui.", "javafx.");

    @Test
    void cryptoDoesNotImportApplicationLayersOrJavaFx() throws Exception {
        Path directory = Path.of("src/main/java/com/encryptedlan/crypto");
        assertTrue(Files.isDirectory(directory), "Run this check from the Maven project root.");
        List<Path> sources;
        try (var paths = Files.walk(directory)) {
            sources = paths.filter(path -> path.toString().endsWith(".java")).sorted().toList();
        }
        assertFalse(sources.isEmpty(), "The architecture check must inspect production sources.");

        var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "The architecture check requires the project JDK, not a JRE.");
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        List<String> violations = new ArrayList<>();
        try (var manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            // Parse real import declarations: comments and strings are not dependencies.
            // Do not analyze or generate classes, and do not run annotation processors.
            JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics,
                    List.of("-proc:none"), null, manager.getJavaFileObjectsFromPaths(sources));
            for (CompilationUnitTree unit : task.parse()) {
                for (ImportTree declaration : unit.getImports()) {
                    String imported = declaration.getQualifiedIdentifier().toString();
                    if (FORBIDDEN_IMPORTS.stream().anyMatch(imported::startsWith)) {
                        violations.add(Path.of(unit.getSourceFile().toUri()).getFileName() + " -> " + imported);
                    }
                }
            }
        }
        assertTrue(diagnostics.getDiagnostics().stream().noneMatch(d -> d.getKind() == Diagnostic.Kind.ERROR),
                "Could not parse all Crypto sources; the architecture check must not silently skip them.");
        assertTrue(violations.isEmpty(), () -> "Forbidden Crypto imports: " + String.join(", ", violations));
    }
}
