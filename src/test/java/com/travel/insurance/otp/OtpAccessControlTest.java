package com.travel.insurance.otp;

import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(OtpController.class)
@Import(SecurityConfig.class)
class OtpAccessControlTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OtpService otpService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanListOtps() throws Exception {
        when(otpService.list(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/v1/otps")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "CONTACT_CENTER")
    void contactCenterCanListOtps() throws Exception {
        when(otpService.list(any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/v1/otps")).andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = {"PROVIDER_USER"})
    void providerUserCannotListOtps() throws Exception {
        mockMvc.perform(get("/api/v1/otps")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = {"INSURER_USER"})
    void insurerUserCannotListOtps() throws Exception {
        mockMvc.perform(get("/api/v1/otps")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "VISITOR")
    void visitorCannotListOtps() throws Exception {
        mockMvc.perform(get("/api/v1/otps")).andExpect(status().isForbidden());
    }
}
