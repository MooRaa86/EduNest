package com.example.gradproj.EduNest.contract;

import com.example.gradproj.EduNest.entity.mentorship.Week;
import com.example.gradproj.EduNest.entity.projects.Project;
import com.example.gradproj.EduNest.entity.quiz.Quiz;
import com.example.gradproj.EduNest.entity.tasks.Task;
import com.example.gradproj.EduNest.enums.mentorShip.Status;
import com.example.gradproj.EduNest.enums.project.ProjectStatus;
import com.example.gradproj.EduNest.enums.quiz.QuizStatus;
import com.example.gradproj.EduNest.enums.tasks.TaskStatus;
import com.example.gradproj.EduNest.repository.projects.ProjectRepository;
import com.example.gradproj.EduNest.repository.quiz.QuizRepository;
import com.example.gradproj.EduNest.repository.tasks.TaskRepository;
import com.example.gradproj.EduNest.repository.week.WeekRepository;
import com.example.gradproj.EduNest.security.probes.AuthFixture;
import com.example.gradproj.EduNest.testing.ProdChainIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P4-11 — dashboard optional-filter contract for the three mentor dashboard
 * endpoints.
 *
 * <p>Regression guard for the PostgreSQL production 500 on
 * {@code GET /quiz/mentorshipQuizzesOverview}, {@code GET /task/full-dashboard}
 * and {@code GET /project/full-dashboard}: the list queries used
 * {@code (:param IS NULL OR ...)} plus a nullable bind inside
 * {@code LOWER(CONCAT('%', :param, '%'))}. Hibernate 6.6 cannot statically type
 * that expression, binds a {@code null} as {@code bytea}, and PostgreSQL
 * rejects the statement with {@code 42883 function lower(bytea) does not
 * exist}. H2 (MySQL mode) tolerated it, and no test ever exercised the
 * non-null filter path — hence this suite.</p>
 *
 * <p>Each test seeds its own mentorship so cases stay isolated. The list pages
 * hold more rows than the endpoint page size so the paginated count query is
 * exercised as well.</p>
 */
@Tag("critical")
class DashboardFiltersContractTest extends ProdChainIntegrationTestBase {

    private static final String TASK_DASHBOARD = "/api/v1/task/full-dashboard/";
    private static final String PROJECT_DASHBOARD = "/api/v1/project/full-dashboard/";
    private static final String QUIZ_OVERVIEW = "/api/v1/quiz/mentorshipQuizzesOverview/";

    @Autowired private AuthFixture auth;
    @Autowired private WeekRepository weeks;
    @Autowired private TaskRepository tasks;
    @Autowired private ProjectRepository projects;
    @Autowired private QuizRepository quizzes;

    private record Seeded(String token, UUID mentorshipId) {
    }

    /** 6 tasks / 6 projects / 6 quizzes: five PUBLISHED plus one DRAFT. */
    private Seeded seed() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        String mentorEmail = "dash-filter-" + unique + "@example.org";
        var chain = auth.mentorship(mentorEmail, Status.ACTIVE);
        Week week = weeks.saveAndFlush(Week.builder().mentorship(chain.mentorship()).title("W").build());

        String[] names = {"Alpha", "Beta", "Gamma", "Delta", "Epsilon", "Zeta"};
        for (int i = 0; i < names.length; i++) {
            boolean draft = "Gamma".equals(names[i]);

            tasks.saveAndFlush(Task.builder()
                    .title(names[i] + " task").description("d").points(10).passPoints(5)
                    .estimatedMinutes(30).dueAt(LocalDateTime.now().plusDays(3))
                    .status(draft ? TaskStatus.DRAFT : TaskStatus.PUBLISHED).week(week).build());

            projects.saveAndFlush(Project.builder()
                    .title(names[i] + " project").brief("b").goal("g")
                    .startAt(LocalDateTime.now()).endAt(LocalDateTime.now().plusDays(3)).points(10)
                    .status(draft ? ProjectStatus.DRAFT : ProjectStatus.PUBLISHED).week(week).build());

            quizzes.saveAndFlush(Quiz.builder()
                    .title(names[i] + " quiz").description("qd").durationMinutes(20)
                    .status(draft ? QuizStatus.DRAFT : QuizStatus.PUBLISHED).week(week).build());
        }

        return new Seeded(auth.authToken(mentorEmail, AuthFixture.MENTOR), chain.mentorship().getPublicId());
    }

    /* ---------- no filter: today's production call ---------- */

    @Test
    @DisplayName("P4-11: task full-dashboard without filters → 200, paged, count query exercised")
    void taskDashboard_noFilters() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(TASK_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("page", "0").param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.totalElements").value(6))
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.content.length()").value(4));
    }

    @Test
    @DisplayName("P4-11: project full-dashboard without filters → 200, paged, count query exercised")
    void projectDashboard_noFilters() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(PROJECT_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("page", "0").param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.projectResponsePageResponse.totalElements").value(6))
                .andExpect(jsonPath("$.apiResponse.fullDashboard.projectResponsePageResponse.content.length()").value(4));
    }

    @Test
    @DisplayName("P4-11: quiz overview without filters → 200, paged, count query exercised")
    void quizOverview_noFilters() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(QUIZ_OVERVIEW + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("page", "0").param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['apiResponse']['Mentorship Details'].quizOverviewDtoPageResponse.totalElements").value(6))
                .andExpect(jsonPath("$['apiResponse']['Mentorship Details'].quizOverviewDtoPageResponse.content.length()").value(4));
    }

    /* ---------- name filter (was: 500 on PostgreSQL) ---------- */

    @Test
    @DisplayName("P4-11: taskName filter matches one task, case-insensitively")
    void taskDashboard_nameFilter() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(TASK_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("taskName", "ALPHA").param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.totalElements").value(1))
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.content[0].title").value("Alpha task"));
    }

    @Test
    @DisplayName("P4-11: projectName filter matches one project, case-insensitively")
    void projectDashboard_nameFilter() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(PROJECT_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("projectName", "alpha").param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.projectResponsePageResponse.totalElements").value(1))
                .andExpect(jsonPath("$.apiResponse.fullDashboard.projectResponsePageResponse.content[0].project.title").value("Alpha project"));
    }

    @Test
    @DisplayName("P4-11: quizName filter matches one quiz, case-insensitively")
    void quizFilter_nameFilter() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get("/api/v1/quiz/filter/" + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("quizName", "aLpHa").param("page", "0").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.Quizzes.totalElements").value(1))
                .andExpect(jsonPath("$.apiResponse.Quizzes.content[0].title").value("Alpha quiz"));
    }

    @Test
    @DisplayName("P4-11: quiz filter without filters → 200, paged, count query exercised")
    void quizFilter_noFilters() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get("/api/v1/quiz/filter/" + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("page", "0").param("size", "4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.Quizzes.totalElements").value(6))
                .andExpect(jsonPath("$.apiResponse.Quizzes.content.length()").value(4));
    }

    @Test
    @DisplayName("P4-11: non-matching name filter → 200 empty page, not 500")
    void nameFilter_noMatch() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(TASK_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("taskName", "no-such-task"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.totalElements").value(0));

        mockMvc.perform(get(PROJECT_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("projectName", "no-such-project"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.projectResponsePageResponse.totalElements").value(0));

        mockMvc.perform(get("/api/v1/quiz/filter/" + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("quizName", "no-such-quiz"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.Quizzes.totalElements").value(0));
    }

    @Test
    @DisplayName("P4-11: empty name filter behaves as no filter (previous semantics)")
    void nameFilter_emptyStringActsAsNoFilter() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(TASK_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("taskName", "").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.totalElements").value(6));
    }

    /* ---------- status filter ---------- */

    @Test
    @DisplayName("P4-11: status filter returns only PUBLISHED rows")
    void statusFilter_published() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(TASK_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("status", "PUBLISHED").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.totalElements").value(5));

        mockMvc.perform(get(PROJECT_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("status", "PUBLISHED").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.projectResponsePageResponse.totalElements").value(5));

        mockMvc.perform(get("/api/v1/quiz/filter/" + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("status", "PUBLISHED").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.Quizzes.totalElements").value(5));
    }

    @Test
    @DisplayName("P4-11: name + status filters combine")
    void nameAndStatusFilter_combined() throws Exception {
        Seeded seeded = seed();

        mockMvc.perform(get(TASK_DASHBOARD + seeded.mentorshipId())
                        .header("Authorization", seeded.token())
                        .param("taskName", "gamma").param("status", "DRAFT").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.totalElements").value(1))
                .andExpect(jsonPath("$.apiResponse.fullDashboard.taskResponsePageResponse.content[0].status").value("DRAFT"));
    }
}
