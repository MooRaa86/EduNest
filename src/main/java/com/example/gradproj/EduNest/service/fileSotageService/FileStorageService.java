package com.example.gradproj.EduNest.service.fileSotageService;

import lombok.extern.slf4j.Slf4j;
import com.example.gradproj.EduNest.exception.globalLogicException.globalLogicEx;
import com.example.gradproj.EduNest.service.storage.SupabaseStorageService;
import org.apache.tika.Tika;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import com.example.gradproj.EduNest.config.transaction.AfterCommitExecutor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * File storage service handling submissions, task attachments, and project attachments - [ADD-03]/EB-83.
 * Supports Supabase S3 private storage (edunest-private) with fail-closed production protection
 * and automated transaction rollback cleanup.
 */
@Service
@Slf4j
public class FileStorageService {

    @Value("${app.upload.base-dir:uploads}")
    private String baseDir;

    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024; // 10MB

    private static final Map<String, Set<String>> ALLOWED_FILE_TYPES = Map.of(
            "pdf",  Set.of("application/pdf"),
            "docx", Set.of(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/x-tika-ooxml"
            ),
            "xlsx", Set.of(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/x-tika-ooxml"
            ),

            "pptx", Set.of(
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "application/x-tika-ooxml"
            ),
            "txt", Set.of("text/plain"),

            "jpg", Set.of(
                    "image/jpeg"
            ),

            "jpeg", Set.of(
                    "image/jpeg"
            ),

            "png", Set.of(
                    "image/png"
            ),

            "gif", Set.of(
                    "image/gif"
            ),

            "zip", Set.of(
                    "application/zip",
                    "application/x-zip-compressed"
            )
    );

    private static final Set<String> BLOCKED_EXTENSIONS = Set.of(
            "exe", "dll", "bat", "cmd", "sh", "php", "jsp", "asp", "aspx",
            "html", "htm", "js", "jar", "war", "py", "rb", "pl", "cgi"
    );

    private static final Set<String> BLOCKED_MIME_TYPES = Set.of(
            "application/x-msdownload",
            "application/x-executable",
            "application/x-sh",
            "application/x-httpd-php",
            "text/html",
            "application/javascript",
            "application/x-javascript"
    );

    private static final Pattern SAFE_FOLDER_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]+$");

    private Path resolvedBaseDir;
    private final Tika tika = new Tika();
    private final UploadContentValidator contentValidator;
    private final SupabaseStorageService supabaseStorageService;
    private final Environment environment;
    private final AfterCommitExecutor afterCommitExecutor;

    public FileStorageService(UploadContentValidator contentValidator,
                              SupabaseStorageService supabaseStorageService,
                              Environment environment) {
        this(contentValidator, supabaseStorageService, environment, new AfterCommitExecutor());
    }

    @Autowired
    public FileStorageService(UploadContentValidator contentValidator,
                              SupabaseStorageService supabaseStorageService,
                              Environment environment,
                              AfterCommitExecutor afterCommitExecutor) {
        this.contentValidator = contentValidator;
        this.supabaseStorageService = supabaseStorageService;
        this.environment = environment;
        this.afterCommitExecutor = afterCommitExecutor;
    }

    private boolean isProduction() {
        if (environment == null) return false;
        List<String> active = Arrays.asList(environment.getActiveProfiles());
        return active.contains("prod") && !active.contains("test");
    }

    @PostConstruct
    public void init() {
        this.resolvedBaseDir = Paths.get(baseDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(resolvedBaseDir);
            log.info("File storage initialized at: {}", resolvedBaseDir);
        } catch (IOException e) {
            throw new RuntimeException("Failed to create upload directory: " + baseDir, e);
        }
    }

    public String saveFile(String subFolder, String type, Long id, Long secondaryId, MultipartFile file) {
        validateFileStructure(file);
        validateFolderName(subFolder);
        validateTypePrefix(type);

        String originalFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = extractAndValidateExtension(originalFilename);
        String detectedMimeType = detectMimeType(file);

        validateMimeTypeCompatibility(extension, detectedMimeType);
        validateNotBlockedType(extension, detectedMimeType);

        String safeFileName = generateSafeFileName(type, id, secondaryId, extension);

        // Fail-closed guard: production must never silently fall back to local disk
        if (isProduction() && !supabaseStorageService.isConfigured()) {
            log.error("FAIL-CLOSED: Production file upload blocked - Supabase S3 storage is not configured!");
            throw new IllegalStateException("Production file storage is unconfigured. Local storage fallback is prohibited in production.");
        }

        if (supabaseStorageService.isConfigured()) {
            if ("zip".equals(extension)) {
                Path tempZip = null;
                try {
                    tempZip = Files.createTempFile("edunest-zip-", ".tmp");
                    file.transferTo(tempZip);
                    contentValidator.verifyZipIntegrity(tempZip);
                } catch (IOException e) {
                    log.error("Failed to verify ZIP integrity for S3 upload", e);
                    throw new globalLogicEx("Failed to validate ZIP file");
                } finally {
                    if (tempZip != null) {
                        try { Files.deleteIfExists(tempZip); } catch (IOException ignored) {}
                    }
                }
            }

            try {
                byte[] bytes = file.getBytes();
                String s3Key = supabaseStorageService.uploadPrivate(subFolder, safeFileName, bytes, detectedMimeType);

                // Register compensating transaction rollback hook to delete orphaned S3 object if DB tx rolls back
                if (TransactionSynchronizationManager.isActualTransactionActive()) {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            if (status == STATUS_ROLLED_BACK) {
                                log.warn("Transaction rolled back - executing compensating cleanup of uploaded S3 object: {}", s3Key);
                                try {
                                    supabaseStorageService.deletePrivate(s3Key);
                                } catch (Exception ex) {
                                    log.error("Failed to clean up orphaned S3 object after rollback: {}", s3Key, ex);
                                }
                            }
                        }
                    });
                }

                return Paths.get(baseDir)
                        .resolve(subFolder)
                        .resolve(safeFileName)
                        .toString()
                        .replace("\\", "/");
            } catch (IOException e) {
                log.error("Failed to read file bytes for S3 upload: {}", safeFileName, e);
                throw new RuntimeException("Failed to upload file to storage", e);
            }
        }

        Path uploadPath = constructSecurePath(subFolder);
        Path filePath = uploadPath.resolve(safeFileName).normalize();

        if (!filePath.startsWith(uploadPath)) {
            log.warn("Path traversal attempt blocked: {}", filePath);
            throw new SecurityException("Invalid file path detected");
        }

        saveFileAtomically(file, filePath, extension);

        return Paths.get(baseDir)
                .resolve(subFolder)
                .resolve(filePath.getFileName().toString())
                .toString()
                .replace("\\", "/");
    }

    private void validateFileStructure(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new globalLogicEx("File is empty or missing");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new globalLogicEx(
                    String.format("File size %d bytes exceeds limit of %d bytes (10MB)",
                            file.getSize(), MAX_FILE_SIZE));
        }
    }

    private void validateFolderName(String subFolder) {
        if (subFolder == null || subFolder.isBlank()) {
            throw new IllegalArgumentException("Subfolder cannot be empty");
        }
        if (!SAFE_FOLDER_PATTERN.matcher(subFolder).matches()) {
            throw new SecurityException("Invalid subfolder name: " + subFolder);
        }
    }

    private void validateTypePrefix(String type) {
        if (type == null || type.isBlank() || type.length() > 20) {
            throw new IllegalArgumentException("Invalid type prefix");
        }
        if (!SAFE_FOLDER_PATTERN.matcher(type).matches()) {
            throw new SecurityException("Invalid type prefix: " + type);
        }
    }

    private String sanitizeFilename(String filename) {
        if (filename == null) {
            throw new globalLogicEx("Filename is missing");
        }

        if (filename.contains("\0")) {
            log.warn("Null byte injection attempt detected in upload filename");
            throw new globalLogicEx("Filename contains invalid characters");
        }

        // Basename across both POSIX and Windows separators: legacy browser
        // clients still send e.g. C:\fakepath\photo.png.
        String basename = filename;
        int lastSlash = Math.max(basename.lastIndexOf('/'), basename.lastIndexOf('\\'));
        if (lastSlash >= 0) {
            basename = basename.substring(lastSlash + 1);
        }

        // The client filename is never used as a storage path: saveFile always
        // persists a server-generated name (generateSafeFileName). It is only
        // used to extract the extension, so normalize anything outside the safe
        // charset instead of rejecting ordinary names (commas, parentheses,
        // unicode, ampersands, etc.) with a client-error-worthy 400.
        basename = basename.replaceAll("[\\x00-\\x1f\\x7f]", "");
        basename = basename.trim();
        basename = basename.replaceAll("\\.{2,}", ".");
        basename = basename.replaceAll("[^a-zA-Z0-9_.-]", "_");
        if (basename.isBlank() || basename.equals(".") || basename.equals("..")) {
            throw new globalLogicEx("Invalid filename after sanitization");
        }

        return basename;
    }

    private String extractAndValidateExtension(String filename) {
        int lastDot = filename.lastIndexOf(".");
        if (lastDot == -1 || lastDot == 0 || lastDot == filename.length() - 1) {
            throw new globalLogicEx("Filename must have a valid extension");
        }

        String extension = filename.substring(lastDot + 1).toLowerCase().trim();

        if (BLOCKED_EXTENSIONS.contains(extension)) {
            log.warn("Blocked dangerous extension attempt: {}", extension);
            throw new globalLogicEx("File type not allowed: ." + extension);
        }

        if (!ALLOWED_FILE_TYPES.containsKey(extension)) {
            throw new globalLogicEx(
                    "Extension ." + extension + " not in whitelist. Allowed: " + ALLOWED_FILE_TYPES.keySet());
        }

        return extension;
    }

    private String detectMimeType(MultipartFile file) {
        try (InputStream is = file.getInputStream()) {
            String mimeType = tika.detect(is);
            if (mimeType == null || mimeType.isBlank()) {
                throw new globalLogicEx("Could not determine file type from content");
            }
            log.debug("Detected MIME type: {} for file: {}", mimeType, file.getOriginalFilename());
            return mimeType;
        } catch (IOException e) {
            log.error("Failed to read file for MIME detection", e);
            throw new RuntimeException("Failed to validate file content", e);
        }
    }

    private void validateMimeTypeCompatibility(String extension, String detectedMimeType) {
        Set<String> allowedMimes = ALLOWED_FILE_TYPES.get(extension);
        boolean valid = allowedMimes != null &&
                allowedMimes.stream()
                        .anyMatch(detectedMimeType::startsWith);

        if (!valid) {
            log.warn(
                    "MIME mismatch: extension .{} but detected {}. Possible spoofing attempt.",
                    extension,
                    detectedMimeType
            );
            throw new globalLogicEx("File content does not match its file extension.");
        }
    }

    private void validateNotBlockedType(String extension, String mimeType) {
        if (BLOCKED_MIME_TYPES.contains(mimeType)) {
            log.warn("Blocked dangerous MIME type detected: {} (extension: {})", mimeType, extension);
            throw new globalLogicEx("File type is not allowed for upload.");
        }
    }

    private Path constructSecurePath(String subFolder) {
        Path uploadPath = resolvedBaseDir.resolve(subFolder).normalize();

        if (!uploadPath.startsWith(resolvedBaseDir)) {
            throw new SecurityException("Subfolder path traversal detected");
        }

        try {
            Files.createDirectories(uploadPath);
        } catch (IOException e) {
            throw new RuntimeException("Failed to create upload subdirectory", e);
        }

        return uploadPath;
    }

    private String generateSafeFileName(String type, Long id, Long secondaryId, String extension) {
        return String.format("%s-%d-%d-%s.%s",
                type, id, secondaryId, UUID.randomUUID(), extension);
    }

    private void saveFileAtomically(MultipartFile file, Path targetPath, String extension) {
        if (Files.exists(targetPath)) {
            throw new IllegalStateException("File already exists (UUID collision)");
        }

        Path tempPath = targetPath.resolveSibling(targetPath.getFileName() + ".tmp");

        try {
            Files.copy(file.getInputStream(), tempPath);

            if (Files.size(tempPath) != file.getSize()) {
                Files.deleteIfExists(tempPath);
                throw new IOException("File size mismatch after write");
            }

            if ("zip".equals(extension)) {
                try {
                    contentValidator.verifyZipIntegrity(tempPath);
                } catch (RuntimeException rejection) {
                    Files.deleteIfExists(tempPath);
                    throw rejection;
                }
            }

            Files.move(tempPath, targetPath);

            try {
                Files.setPosixFilePermissions(targetPath,
                        java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException e) {
                log.debug("POSIX permissions not supported on this filesystem");
            }

        } catch (IOException e) {
            try { Files.deleteIfExists(tempPath); } catch (IOException ignored) {}
            log.error("Failed to save file to {}", targetPath, e);
            throw new RuntimeException("Failed to save file", e);
        }
    }

    public void validateOnly(MultipartFile file) {
        validateFileStructure(file);
        String originalFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = extractAndValidateExtension(originalFilename);
        String detectedMimeType = detectMimeType(file);
        validateMimeTypeCompatibility(extension, detectedMimeType);
        validateNotBlockedType(extension, detectedMimeType);
    }

    public void deleteFile(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            log.debug("Delete called with null or blank path, skipping");
            return;
        }

        UploadPathResolver.ResolvedPath resolved = UploadPathResolver.resolve(relativePath, baseDir, resolvedBaseDir);
        if (resolved == null) {
            log.warn("Path traversal attempt in deleteFile blocked: {}", relativePath);
            throw new SecurityException("Invalid file path for deletion");
        }
        Path targetPath = resolved.target();
        if (targetPath.equals(resolvedBaseDir)) {
            log.warn("Attempted to delete base directory blocked");
            throw new SecurityException("Cannot delete base directory");
        }

        if (supabaseStorageService.isConfigured()) {
            String key = resolved.key();
            if (key != null && !key.isBlank()) {
                supabaseStorageService.deletePrivate(key);
            }
        }

        try {
            boolean deleted = Files.deleteIfExists(targetPath);
            if (deleted) {
                log.info("Deleted file: {}", targetPath);
            } else {
                log.debug("Local file not found for deletion (may be in S3): {}", targetPath);
            }
        } catch (IOException e) {
            log.error("Failed to delete file: {}", targetPath, e);
            throw new RuntimeException("Failed to delete file: " + relativePath, e);
        }
    }

    public void deleteFileAfterCommit(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            log.debug("deleteFileAfterCommit called with null or blank path, skipping");
            return;
        }
        afterCommitExecutor.execute(() -> deleteFile(relativePath));
    }
}
