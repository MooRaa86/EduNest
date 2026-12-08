package com.example.gradproj.EduNest.security.probes;

import com.example.gradproj.EduNest.entity.register.OTP;
import com.example.gradproj.EduNest.entity.users.Student;
import com.example.gradproj.EduNest.enums.register.EducationalLevel;
import com.example.gradproj.EduNest.enums.register.OtpType;
import com.example.gradproj.EduNest.repository.OTPRepository;
import com.example.gradproj.EduNest.repository.users.StudentRepository;
import com.example.gradproj.EduNest.testing.ProdChainIntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDateTime;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Login account-state messaging (2026-12-08).
 *
 * <p>Deactivated / deleted accounts get a clear 403 only AFTER the presented
 * password is verified. Wrong passwords and unknown emails keep the canonical
 * 401 {@code ERR_INVALID_CREDENTIALS} so the state can never be used to
 * enumerate accounts (SEL-03).</p>
 */
class AccountStateLoginProbesTest extends ProdChainIntegrationTestBase {

    private static final String PASSWORD = "probe-password";

    @Autowired private AuthFixture auth;
    @Autowired private StudentRepository students;
    @Autowired private OTPRepository otps;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("deactivated account + correct password -> 403 ERR_ACCOUNT_DEACTIVATED")
    void deactivatedAccountGetsClearState() throws Exception {
        String email = "state-deactivated@example.org";
        seed(email, false, false);

        mockMvc.perform(login(email, PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ERR_ACCOUNT_DEACTIVATED"))
                .andExpect(jsonPath("$.message").value(
                        "Your account is deactivated or not yet verified. Request a verification code and verify your email to reactivate it."));
    }

    @Test
    @DisplayName("deleted account + correct password -> 403 ERR_ACCOUNT_DELETED")
    void deletedAccountGetsClearState() throws Exception {
        String email = "state-deleted@example.org";
        seed(email, true, true);

        mockMvc.perform(login(email, PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ERR_ACCOUNT_DELETED"))
                .andExpect(jsonPath("$.message").value(
                        "This account has been deleted. Restore it before logging in."));
    }

    @Test
    @DisplayName("deactivated/deleted + wrong password -> canonical 401 (no enumeration)")
    void wrongPasswordStillFoldsCanonical() throws Exception {
        String deactivated = "state-wrong-deactivated@example.org";
        seed(deactivated, false, false);
        String deleted = "state-wrong-deleted@example.org";
        seed(deleted, true, true);

        for (String email : new String[]{deactivated, deleted, "state-unknown@example.org"}) {
            mockMvc.perform(login(email, "wrong-password"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("ERR_INVALID_CREDENTIALS"))
                    .andExpect(jsonPath("$.message").value("Invalid email or password."));
        }
    }

    @Test
    @DisplayName("active account still logs in")
    void activeAccountStillLogsIn() throws Exception {
        String email = "state-active@example.org";
        seed(email, true, false);

        mockMvc.perform(login(email, PASSWORD))
                .andExpect(status().isOk())
                .andExpect(header().exists("Authorization"));
    }

    @Test
    @DisplayName("deactivated account can reactivate via verify-user OTP then log in")
    void deactivatedAccountReactivatesViaOtp() throws Exception {
        String email = "state-reactivate@example.org";
        Student student = seed(email, false, false);
        otps.saveAndFlush(OTP.builder()
                .user(student)
                .otpType(OtpType.VERIFY)
                .otpCode("123456")
                .expiresAt(LocalDateTime.now().plusMinutes(2))
                .build());

        mockMvc.perform(post("/api/v1/register/verify-user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"otp\":\"123456\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(login(email, PASSWORD))
                .andExpect(status().isOk())
                .andExpect(header().exists("Authorization"));
    }

    private Student seed(String email, boolean enabled, boolean deleted) {
        Student s = Student.builder()
                .firstName("Probe").lastName("State" + System.nanoTime())
                .email(email).password(passwordEncoder.encode(PASSWORD))
                .educationalLevel(EducationalLevel.FRESH)
                .role(auth.role(AuthFixture.STUDENT))
                .enabled(enabled).deleted(deleted).build();
        return students.saveAndFlush(s);
    }

    private MockHttpServletRequestBuilder login(String email, String password) {
        return post("/login-api")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }
}
