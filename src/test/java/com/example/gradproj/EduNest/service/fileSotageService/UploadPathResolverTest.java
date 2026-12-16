package com.example.gradproj.EduNest.service.fileSotageService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class UploadPathResolverTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Resolves absolute stored path under absolute upload root to root-relative key")
    void resolvesAbsoluteStoredPath() {
        Path root = tempDir.toAbsolutePath().normalize();
        Path stored = root.resolve("submissions/task-1.pdf");

        UploadPathResolver.ResolvedPath resolved =
                UploadPathResolver.resolve(stored.toString(), root.toString(), root);

        assertThat(resolved).isNotNull();
        assertThat(resolved.target()).isEqualTo(stored);
        assertThat(resolved.key()).isEqualTo("submissions/task-1.pdf");
    }

    @Test
    @DisplayName("Resolves relative stored path prefixed with relative base dir")
    void resolvesRelativeBaseDirPrefixedPath() {
        Path root = tempDir.toAbsolutePath().normalize();

        UploadPathResolver.ResolvedPath resolved =
                UploadPathResolver.resolve("uploads/submissions/task-1.pdf", "uploads", root);

        assertThat(resolved).isNotNull();
        assertThat(resolved.target()).isEqualTo(root.resolve("submissions/task-1.pdf"));
        assertThat(resolved.key()).isEqualTo("submissions/task-1.pdf");
    }

    @Test
    @DisplayName("Resolves target/test-uploads prefixed relative path")
    void resolvesMultiSegmentRelativeBaseDir() {
        Path root = tempDir.toAbsolutePath().normalize();

        UploadPathResolver.ResolvedPath resolved =
                UploadPathResolver.resolve("target/test-uploads/submissions/task-1.pdf",
                        "target/test-uploads", root);

        assertThat(resolved).isNotNull();
        assertThat(resolved.target()).isEqualTo(root.resolve("submissions/task-1.pdf"));
        assertThat(resolved.key()).isEqualTo("submissions/task-1.pdf");
    }

    @Test
    @DisplayName("Resolves legacy uploads-prefixed stored path under an absolute configured root")
    void resolvesLegacyUploadsPrefixUnderAbsoluteRoot() {
        Path root = tempDir.toAbsolutePath().normalize();

        UploadPathResolver.ResolvedPath resolved =
                UploadPathResolver.resolve("uploads/submissions/task-1.pdf", root.toString(), root);

        assertThat(resolved).isNotNull();
        assertThat(resolved.target()).isEqualTo(root.resolve("submissions/task-1.pdf"));
        assertThat(resolved.key()).isEqualTo("submissions/task-1.pdf");
    }

    @Test
    @DisplayName("Resolves already root-relative stored path")
    void resolvesRootRelativeStoredPath() {
        Path root = tempDir.toAbsolutePath().normalize();

        UploadPathResolver.ResolvedPath resolved =
                UploadPathResolver.resolve("submissions/task-1.pdf", root.toString(), root);

        assertThat(resolved).isNotNull();
        assertThat(resolved.target()).isEqualTo(root.resolve("submissions/task-1.pdf"));
        assertThat(resolved.key()).isEqualTo("submissions/task-1.pdf");
    }

    @Test
    @DisplayName("Resolves Windows separators in stored paths")
    void resolvesBackslashSeparators() {
        Path root = tempDir.toAbsolutePath().normalize();

        UploadPathResolver.ResolvedPath resolved =
                UploadPathResolver.resolve("uploads\\submissions\\task-1.pdf", root.toString(), root);

        assertThat(resolved).isNotNull();
        assertThat(resolved.target()).isEqualTo(root.resolve("submissions/task-1.pdf"));
        assertThat(resolved.key()).isEqualTo("submissions/task-1.pdf");
    }

    @Test
    @DisplayName("Rejects traversal, outside-root, blank and NUL paths")
    void rejectsUnsafePaths() {
        Path root = tempDir.toAbsolutePath().normalize();
        Path outside = tempDir.getParent().resolve("outside-secret.txt");

        assertThat(UploadPathResolver.resolve("../outside-secret.txt", root.toString(), root)).isNull();
        assertThat(UploadPathResolver.resolve(outside.toString(), root.toString(), root)).isNull();
        assertThat(UploadPathResolver.resolve("submissions/../../outside.txt", root.toString(), root)).isNull();
        assertThat(UploadPathResolver.resolve(null, root.toString(), root)).isNull();
        assertThat(UploadPathResolver.resolve("  ", root.toString(), root)).isNull();
        assertThat(UploadPathResolver.resolve("submissions/bad\0file.pdf", root.toString(), root)).isNull();
        assertThat(UploadPathResolver.resolve("submissions/task-1.pdf", root.toString(), null)).isNull();
    }
}
