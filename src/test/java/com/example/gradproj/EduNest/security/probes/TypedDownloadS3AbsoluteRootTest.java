package com.example.gradproj.EduNest.security.probes;

import com.example.gradproj.EduNest.entity.mentorship.Week;
import com.example.gradproj.EduNest.entity.projects.Project;
import com.example.gradproj.EduNest.entity.projects.ProjectSubmission;
import com.example.gradproj.EduNest.entity.tasks.Task;
import com.example.gradproj.EduNest.entity.tasks.TaskSubmission;
import com.example.gradproj.EduNest.enums.mentorShip.Status;
import com.example.gradproj.EduNest.enums.project.ProjectStatus;
import com.example.gradproj.EduNest.enums.tasks.TaskStatus;
import com.example.gradproj.EduNest.repository.projects.ProjectRepository;
import com.example.gradproj.EduNest.repository.projects.ProjectSubmissionRepository;
import com.example.gradproj.EduNest.repository.tasks.TaskRepository;
import com.example.gradproj.EduNest.repository.tasks.TaskSubmissionRepository;
import com.example.gradproj.EduNest.repository.week.WeekRepository;
import com.example.gradproj.EduNest.service.fileSotageService.FileStorageService;
import com.example.gradproj.EduNest.testing.ProdChainIntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression for the production S3 path format: the Docker image pins the upload
 * root to an absolute path, so FileStorageService persists absolute stored paths.
 * Typed /files/** routes must still resolve the root-relative private S3 key.
 */
class TypedDownloadS3AbsoluteRootTest extends ProdChainIntegrationTestBase {

    private static final String OWNER = "s3-absolute-owner@example.org";
    private static final String MENTOR = "s3-absolute-mentor@example.org";
    private static final byte[] BYTES = "synthetic s3 absolute root content".getBytes(StandardCharsets.UTF_8);

    @MockBean
    private S3Client s3Client;

    @Autowired
    private AuthFixture auth;
    @Autowired
    private FileStorageService storage;
    @Autowired
    private WeekRepository weeks;
    @Autowired
    private TaskRepository tasks;
    @Autowired
    private TaskSubmissionRepository taskSubmissions;
    @Autowired
    private ProjectRepository projects;
    @Autowired
    private ProjectSubmissionRepository projectSubmissions;
    @Autowired
    private MockMvc mvc;
    @Value("${app.upload.base-dir}")
    private String uploadRoot;

    @DynamicPropertySource
    static void enableS3(DynamicPropertyRegistry properties) {
        properties.add("supabase.storage.enabled", () -> "true");
    }

    @BeforeEach
    void stubPut() {
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());
    }

    private void stubGet() {
        when(s3Client.getObject(any(GetObjectRequest.class))).thenAnswer(invocation -> {
            GetObjectResponse meta = GetObjectResponse.builder()
                    .contentType("text/plain")
                    .contentLength((long) BYTES.length)
                    .build();
            return new ResponseInputStream<>(meta,
                    AbortableInputStream.create(new ByteArrayInputStream(BYTES)));
        });
    }

    private String token(String email, String role) {
        return auth.authToken(email, role);
    }

    private String store(String folder) {
        String stored = storage.saveFile(folder, "fixture", 1L, 2L,
                new MockMultipartFile("file", "fixture.txt", "text/plain", BYTES));
        Path storedPath = Path.of(stored).toAbsolutePath().normalize();
        Path root = Path.of(uploadRoot).toAbsolutePath().normalize();
        assertThat(storedPath.isAbsolute()).isTrue();
        assertThat(storedPath.toString()).startsWith(root.toString());
        return stored;
    }

    @Test
    @DisplayName("All four typed /files routes stream S3 objects when stored paths are absolute")
    void allTypedRoutesStreamAbsoluteStoredPathsFromS3() throws Exception {
        stubGet();
        auth.student(OWNER);
        var chain = auth.mentorship(MENTOR, Status.ACTIVE);
        auth.enroll(chain.mentorship().getId(), OWNER);
        Week week = weeks.saveAndFlush(Week.builder().mentorship(chain.mentorship()).title("s3 fixture").build());

        String taskAttachmentPath = store("task-attachment");
        Task taskAttachment = tasks.saveAndFlush(Task.builder().week(week).title("task attachment")
                .description("fixture").points(10).passPoints(5).estimatedMinutes(30)
                .dueAt(LocalDateTime.now().plusDays(1)).status(TaskStatus.PUBLISHED)
                .uploadedAttachmentPath(taskAttachmentPath).build());

        TaskSubmission taskSubmission = taskSubmissions.saveAndFlush(TaskSubmission.builder()
                .task(taskAttachment).student(auth.student(OWNER))
                .uploadedFilePath(store("submissions")).submittedAt(LocalDateTime.now()).build());

        String projectAttachmentPath = store("project-attachment");
        Project projectAttachment = projects.saveAndFlush(Project.builder().week(week).title("project attachment")
                .brief("fixture").goal("fixture").points(10).startAt(LocalDateTime.now())
                .endAt(LocalDateTime.now().plusDays(1)).status(ProjectStatus.PUBLISHED)
                .uploadedAttachmentPath(projectAttachmentPath).build());

        ProjectSubmission projectSubmission = projectSubmissions.saveAndFlush(ProjectSubmission.builder()
                .project(projectAttachment).student(auth.student(OWNER))
                .uploadedFilePath(store("submissions")).submittedAt(LocalDateTime.now()).build());

        List<String> urls = List.of(
                "/files/tasks/" + taskAttachment.getPublicId() + "/attachment",
                "/files/task-submissions/" + taskSubmission.getPublicId(),
                "/files/projects/" + projectAttachment.getPublicId() + "/attachment",
                "/files/project-submissions/" + projectSubmission.getPublicId()
        );

        for (String url : urls) {
            mvc.perform(get(url).header("Authorization", token(OWNER, AuthFixture.STUDENT)))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(BYTES))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Content-Security-Policy", "default-src 'none'"));
        }

        ArgumentCaptor<GetObjectRequest> captor = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(s3Client, org.mockito.Mockito.times(4)).getObject(captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(request -> {
            assertThat(request.bucket()).isEqualTo("edunest-private");
            assertThat(request.key()).matches("(submissions|task-attachment|project-attachment)/fixture-1-2-[0-9a-f-]+\\.txt");
        });
    }

    @Test
    @DisplayName("Deleting an absolute stored path removes the root-relative S3 object")
    void deleteAbsoluteStoredPathUsesRelativeS3Key() {
        String stored = store("submissions");
        storage.deleteFile(stored);

        ArgumentCaptor<DeleteObjectRequest> captor = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3Client).deleteObject(captor.capture());
        assertThat(captor.getValue().bucket()).isEqualTo("edunest-private");
        assertThat(captor.getValue().key()).matches("submissions/fixture-1-2-[0-9a-f-]+\\.txt");
    }
}
