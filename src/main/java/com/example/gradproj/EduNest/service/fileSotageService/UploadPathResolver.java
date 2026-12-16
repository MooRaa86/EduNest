package com.example.gradproj.EduNest.service.fileSotageService;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * Resolves a stored upload path against the configured upload root.
 *
 * Stored paths may be absolute (e.g. {@code /app/uploads/submissions/file.pdf}),
 * base-dir prefixed relative (e.g. {@code uploads/submissions/file.pdf} or
 * {@code target/test-uploads/submissions/file.pdf}), or already root-relative
 * (e.g. {@code submissions/file.pdf}). The resolved target is always contained
 * by the configured root, and the key is the canonical root-relative path used
 * as the Supabase Storage object key.
 */
public final class UploadPathResolver {

    public record ResolvedPath(Path target, String key) {
    }

    private UploadPathResolver() {
    }

    public static ResolvedPath resolve(String storedPath, String baseDir, Path resolvedRoot) {
        if (storedPath == null || storedPath.isBlank() || storedPath.indexOf('\0') >= 0
                || resolvedRoot == null) {
            return null;
        }

        Path stored;
        Path configured;
        try {
            stored = Path.of(storedPath.replace('\\', '/')).normalize();
            String configuredValue = (baseDir == null || baseDir.isBlank()) ? "uploads" : baseDir;
            configured = Path.of(configuredValue.replace('\\', '/')).normalize();
        } catch (InvalidPathException e) {
            return null;
        }

        Path root = resolvedRoot.toAbsolutePath().normalize();
        Path relative;
        if (stored.isAbsolute()) {
            if (!stored.startsWith(root)) {
                return null;
            }
            relative = root.relativize(stored);
        } else {
            relative = stored;
            if (!configured.isAbsolute() && relative.startsWith(configured)) {
                relative = configured.relativize(relative);
            } else if (relative.getNameCount() > 1 && "uploads".equals(relative.getName(0).toString())) {
                // Legacy rows store "uploads/..." even when the active root is absolute.
                relative = relative.subpath(1, relative.getNameCount());
            }
        }

        if (relative.isAbsolute()) {
            return null;
        }

        Path target = root.resolve(relative).normalize();
        if (!target.startsWith(root)) {
            return null;
        }

        String key = relative.toString().replace('\\', '/');
        return new ResolvedPath(target, key);
    }
}
