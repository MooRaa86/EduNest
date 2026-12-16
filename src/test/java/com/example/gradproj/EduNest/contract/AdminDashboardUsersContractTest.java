package com.example.gradproj.EduNest.contract;

import com.example.gradproj.EduNest.entity.livesession.Session;
import com.example.gradproj.EduNest.entity.mentorship.Week;
import com.example.gradproj.EduNest.enums.livesession.SessionStatus;
import com.example.gradproj.EduNest.enums.mentorShip.Status;
import com.example.gradproj.EduNest.repository.livesession.LiveSessionRepository;
import com.example.gradproj.EduNest.repository.week.WeekRepository;
import com.example.gradproj.EduNest.security.probes.AuthFixture;
import com.example.gradproj.EduNest.testing.ProdChainIntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.MvcResult;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Admin dashboard / users monthly-aggregation contract.
 *
 * <p>Regression guard for the PostgreSQL {@code 42P18} production 500 on
 * {@code GET /api/v1/admin/dashboard/sessions-chart},
 * {@code GET /api/v1/admin/dashboard/full} and
 * {@code GET /api/v1/admin/users/dashboard-summary}. Hibernate 6.6 could not
 * type a nullable {@code LocalDateTime} bound into
 * {@code (:param IS NULL OR ...)}, so every call failed regardless of whether
 * {@code months} was supplied. The queries now use a typed boolean flag plus an
 * always-non-null start-date value.</p>
 *
 * <p>Each test seeds its own rows in a fixed historical month (July 1998) that
 * no other fixture uses, so filtered/unfiltered assertions stay isolated even
 * when the H2 test context is shared across test classes.</p>
 */
@Tag("critical")
class AdminDashboardUsersContractTest extends ProdChainIntegrationTestBase {

    private static final int HISTORICAL_YEAR = 1998;
    private static final int HISTORICAL_MONTH = Month.JULY.getValue();
    private static final String HISTORICAL_MONTH_NAME = "July";

    @Autowired private AuthFixture auth;
    @Autowired private LiveSessionRepository sessions;
    @Autowired private WeekRepository weeks;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    private String adminToken() {
        String email = "admin-chart-" + UUID.randomUUID().toString().substring(0, 8) + "@example.org";
        auth.admin(email);
        return auth.authToken(email, AuthFixture.ADMIN);
    }

    private JsonNode getApiResponse(String token, MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request.header("Authorization", token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("apiResponse");
    }

    private static String monthName(LocalDate date) {
        return Month.of(date.getMonthValue()).getDisplayName(TextStyle.FULL, Locale.ENGLISH);
    }

    private static JsonNode findMonth(JsonNode chart, int year, String monthName) {
        for (JsonNode entry : chart) {
            if (entry.path("year").asInt() == year
                    && monthName.equals(entry.path("month").asText())) {
                return entry;
            }
        }
        return null;
    }

    private void seedEndedSessions() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        var chain = auth.mentorship("admin-chart-mentor-" + unique + "@example.org", Status.ACTIVE);
        Week week = weeks.saveAndFlush(Week.builder().mentorship(chain.mentorship()).title("Chart week").build());

        LocalDateTime currentMonth = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        LocalDateTime historical = LocalDateTime.of(HISTORICAL_YEAR, HISTORICAL_MONTH, 15, 10, 0);

        sessions.saveAndFlush(Session.builder()
                .title("Current month ended session")
                .scheduledAt(currentMonth)
                .status(SessionStatus.ENDED)
                .week(week)
                .build());
        sessions.saveAndFlush(Session.builder()
                .title("Historical ended session")
                .scheduledAt(historical)
                .status(SessionStatus.ENDED)
                .week(week)
                .build());
        // Non-ENDED session must not affect the chart count.
        sessions.saveAndFlush(Session.builder()
                .title("Historical cancelled session")
                .scheduledAt(historical.plusDays(1))
                .status(SessionStatus.CANCELLED)
                .week(week)
                .build());
    }

    @Test
    @DisplayName("P4-12: admin sessions-chart works with omitted, 6-month and 0-month range on current month + history")
    void sessionsChartSupportsAllMonthRanges() throws Exception {
        String token = adminToken();
        seedEndedSessions();

        LocalDate today = LocalDate.now();
        String currentMonth = monthName(today);

        JsonNode unfiltered = getApiResponse(token, get("/api/v1/admin/dashboard/sessions-chart")).path("chart");
        JsonNode currentEntry = findMonth(unfiltered, today.getYear(), currentMonth);
        assertThat(currentEntry).as("current-month ENDED sessions must be charted").isNotNull();
        assertThat(currentEntry.path("totalSessions").asLong()).isGreaterThanOrEqualTo(1L);
        JsonNode historicalEntry = findMonth(unfiltered, HISTORICAL_YEAR, HISTORICAL_MONTH_NAME);
        assertThat(historicalEntry).as("omitted months means no start-date filter").isNotNull();
        assertThat(historicalEntry.path("totalSessions").asLong()).isGreaterThanOrEqualTo(1L);

        JsonNode filtered = getApiResponse(token,
                get("/api/v1/admin/dashboard/sessions-chart").param("months", "6")).path("chart");
        assertThat(findMonth(filtered, today.getYear(), currentMonth)).isNotNull();
        assertThat(findMonth(filtered, HISTORICAL_YEAR, HISTORICAL_MONTH_NAME))
                .as("historical month must be outside the 6-month window")
                .isNull();

        JsonNode zeroMonths = getApiResponse(token,
                get("/api/v1/admin/dashboard/sessions-chart").param("months", "0")).path("chart");
        assertThat(findMonth(zeroMonths, today.getYear(), currentMonth)).isNotNull();
        assertThat(findMonth(zeroMonths, HISTORICAL_YEAR, HISTORICAL_MONTH_NAME))
                .as("months=0 means no start-date filter")
                .isNotNull();
    }

    @Test
    @DisplayName("P4-12: admin full dashboard works with omitted and 6-month range")
    void fullDashboardSupportsAllMonthRanges() throws Exception {
        String token = adminToken();
        seedEndedSessions();

        LocalDate today = LocalDate.now();
        String currentMonth = monthName(today);

        JsonNode unfilteredDashboard = getApiResponse(token, get("/api/v1/admin/dashboard/full"))
                .path("dashboard");
        assertThat(unfilteredDashboard.has("cards")).isTrue();
        assertThat(unfilteredDashboard.has("notifications")).isTrue();
        assertThat(unfilteredDashboard.has("topMentors")).isTrue();
        JsonNode unfilteredChart = unfilteredDashboard.path("sessionsChart");
        assertThat(findMonth(unfilteredChart, today.getYear(), currentMonth)).isNotNull();
        assertThat(findMonth(unfilteredChart, HISTORICAL_YEAR, HISTORICAL_MONTH_NAME)).isNotNull();

        JsonNode filteredChart = getApiResponse(token,
                get("/api/v1/admin/dashboard/full").param("months", "6"))
                .path("dashboard").path("sessionsChart");
        assertThat(findMonth(filteredChart, today.getYear(), currentMonth)).isNotNull();
        assertThat(findMonth(filteredChart, HISTORICAL_YEAR, HISTORICAL_MONTH_NAME)).isNull();
    }

    @Test
    @DisplayName("P4-12: admin users dashboard-summary works with default (6) and 0-month range")
    void usersDashboardSummarySupportsAllMonthRanges() throws Exception {
        String token = adminToken();
        String unique = UUID.randomUUID().toString().substring(0, 8);

        var historicalUser = auth.student("admin-summary-old-" + unique + "@example.org");
        auth.student("admin-summary-new-" + unique + "@example.org");
        jdbc.update("UPDATE users SET created_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(HISTORICAL_YEAR, HISTORICAL_MONTH, 15, 10, 0)),
                historicalUser.getId());

        LocalDate today = LocalDate.now();
        String currentMonth = monthName(today);

        JsonNode defaultSummary = getApiResponse(token, get("/api/v1/admin/users/dashboard-summary"));
        JsonNode defaultMonthlyUsers = defaultSummary.path("dashboardSummary").path("monthlyUsers");
        JsonNode currentUsers = findMonth(defaultMonthlyUsers, today.getYear(), currentMonth);
        assertThat(currentUsers).as("current-month users must be reported").isNotNull();
        assertThat(currentUsers.path("totalUsers").asLong()).isGreaterThanOrEqualTo(1L);
        assertThat(findMonth(defaultMonthlyUsers, HISTORICAL_YEAR, HISTORICAL_MONTH_NAME))
                .as("default months=6 must exclude historical users")
                .isNull();
        JsonNode allUsersPage = defaultSummary.path("dashboardSummary").path("allUsersPaginated");
        assertThat(allUsersPage.path("content").isArray()).isTrue();
        assertThat(allUsersPage.path("totalElements").asLong()).isGreaterThanOrEqualTo(2L);

        JsonNode allMonthsSummary = getApiResponse(token,
                get("/api/v1/admin/users/dashboard-summary").param("months", "0"));
        JsonNode allMonthlyUsers = allMonthsSummary.path("dashboardSummary").path("monthlyUsers");
        assertThat(findMonth(allMonthlyUsers, today.getYear(), currentMonth)).isNotNull();
        JsonNode historicalUsers = findMonth(allMonthlyUsers, HISTORICAL_YEAR, HISTORICAL_MONTH_NAME);
        assertThat(historicalUsers).as("months=0 means no start-date filter").isNotNull();
        assertThat(historicalUsers.path("totalUsers").asLong()).isGreaterThanOrEqualTo(1L);
        assertThat(allMonthsSummary.path("dashboardSummary").path("allUsersPaginated")
                .path("totalElements").asLong()).isGreaterThanOrEqualTo(2L);

        JsonNode sixMonthsSummary = getApiResponse(token,
                get("/api/v1/admin/users/dashboard-summary").param("months", "6"));
        assertThat(findMonth(sixMonthsSummary.path("dashboardSummary").path("monthlyUsers"),
                HISTORICAL_YEAR, HISTORICAL_MONTH_NAME)).isNull();
    }
}


