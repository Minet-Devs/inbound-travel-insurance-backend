package com.travel.insurance.preauthorization;

import com.travel.insurance.preauthorization.dto.PreauthorizationEnhancementRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationItemRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import com.travel.insurance.preauthorization.dto.PreauthorizationDashboardSummary;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import java.util.List;
import com.travel.insurance.preauthorization.dto.PreauthorizationUploadRowStatus;
import com.travel.insurance.preauthorization.dto.PreauthorizationUploadRowResult;
import com.travel.insurance.preauthorization.dto.PreauthorizationUploadResponse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import org.springframework.mock.web.MockMultipartFile;
import com.travel.insurance.preauthorization.upload.PreauthorizationUploadService;
import com.travel.insurance.common.domain.VisitType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.config.SecurityConfig;
import com.travel.insurance.preauthorization.dto.PreauthorizationDecisionRequest;
import com.travel.insurance.preauthorization.dto.PreauthorizationRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Role checks for the pre-authorization endpoints. Imports {@link SecurityConfig} so that
 * {@code @EnableMethodSecurity} is active and the controller's {@code @PreAuthorize} rules apply.
 */
@WebMvcTest(PreauthorizationController.class)
@Import(SecurityConfig.class)
class PreauthorizationAccessControlTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PreauthorizationService preauthorizationService;

    @MockBean
    private PreauthorizationUploadService preauthorizationUploadService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    private final UUID preauthorizationId = UUID.randomUUID();

    private String createBody() throws Exception {
        return objectMapper.writeValueAsString(new PreauthorizationRequest(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, new BigDecimal("500.00"), "X-ray", null, null));
    }

    private String decisionBody() throws Exception {
        return objectMapper.writeValueAsString(new PreauthorizationDecisionRequest(
                PreauthorizationStatus.APPROVED, new BigDecimal("500.00"), "approved in full"));
    }

    @Test
    @WithMockUser(roles = "CONTACT_CENTER")
    void contactCenterCanRaisePreauthorization() throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody()))
                .andExpect(status().isCreated());
    }

    @Test
    @WithMockUser(roles = "CONTACT_CENTER")
    void contactCenterCanUpdatePreauthorization() throws Exception {
        mockMvc.perform(put("/api/v1/preauthorizations/{id}", preauthorizationId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody()))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "INSURER_USER")
    void insurerUserCannotUpdatePreauthorization() throws Exception {
        mockMvc.perform(put("/api/v1/preauthorizations/{id}", preauthorizationId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "CONTACT_CENTER")
    void contactCenterCanDecidePreauthorization() throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations/{id}/decision", preauthorizationId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionBody()))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "KENYA_RE")
    void kenyaReCanReadPreauthorizationDashboardOnly() throws Exception {
        when(preauthorizationService.dashboardSummary(any(), any()))
                .thenReturn(new PreauthorizationDashboardSummary(0, 0, 0, 0));
        when(preauthorizationService.distributionByInsurer(any(), any())).thenReturn(List.of());
        when(preauthorizationService.topServiceProviders(any(), any(), any())).thenReturn(List.of());
        when(preauthorizationService.totalsByCountry(any(), any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/preauthorizations/dashboard/summary")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/preauthorizations/dashboard/by-country")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/preauthorizations/dashboard/by-insurer")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/preauthorizations/dashboard/top-service-providers"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/preauthorizations")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "VISITOR")
    void visitorCannotReadPreauthorizationDashboard() throws Exception {
        mockMvc.perform(get("/api/v1/preauthorizations/dashboard/summary")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "CONTACT_CENTER")
    void contactCenterCanUploadOfflineApprovals() throws Exception {
        when(preauthorizationUploadService.upload(any()))
                .thenReturn(new PreauthorizationUploadResponse(0, 0, 0, List.of()));

        mockMvc.perform(multipart("/api/v1/preauthorizations/upload")
                        .file(new MockMultipartFile("file", "approvals.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1}))
                        .with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "PROVIDER_USER")
    void providerUserCannotUploadOfflineApprovals() throws Exception {
        mockMvc.perform(multipart("/api/v1/preauthorizations/upload")
                        .file(new MockMultipartFile("file", "approvals.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[]{1}))
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "CONTACT_CENTER")
    void contactCenterCannotDeletePreauthorization() throws Exception {
        mockMvc.perform(delete("/api/v1/preauthorizations/{id}", preauthorizationId)
                        .with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "PROVIDER_USER")
    void providerUserCannotDecidePreauthorization() throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations/{id}/decision", preauthorizationId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionBody()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "INSURER_USER")
    void insurerUserCannotRaisePreauthorization() throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody()))
                .andExpect(status().isForbidden());
    }

    private String enhancementBody() throws Exception {
        return objectMapper.writeValueAsString(new PreauthorizationEnhancementRequest(null, List.of(
                new PreauthorizationItemRequest("Physiotherapy", BigDecimal.ONE, BigDecimal.TEN, BigDecimal.TEN, null))));
    }

    @Test
    @WithMockUser(roles = "INSURER_USER")
    void insurerCannotSubmitEnhancement() throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations/{id}/enhancements", preauthorizationId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(enhancementBody()))
                .andExpect(status().isForbidden());
        verify(preauthorizationService, never()).submitEnhancement(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROVIDER_USER", "ADMIN", "CONTACT_CENTER"})
    void providerAdminAndContactCenterCanSubmitEnhancement(String role) throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations/{id}/enhancements", preauthorizationId)
                        .with(user("someone").roles(role))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(enhancementBody()))
                .andExpect(status().isCreated());
    }

    private static final String DISCHARGE_BODY = """
            {"dischargeDate": "2026-11-25", "note": "Stable",
             "preauthorizationItems": [{"description": "Discharge medication", "quantity": 1,
                                        "unitPrice": 80, "amount": 80}]}
            """;

    @Test
    @WithMockUser(roles = "INSURER_USER")
    void insurerCannotRequestDischarge() throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations/{id}/discharge", preauthorizationId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DISCHARGE_BODY))
                .andExpect(status().isForbidden());
        verify(preauthorizationService, never()).requestDischarge(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROVIDER_USER", "ADMIN", "CONTACT_CENTER"})
    void providerAdminAndContactCenterCanRequestDischarge(String role) throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations/{id}/discharge", preauthorizationId)
                        .with(user("someone").roles(role))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(DISCHARGE_BODY))
                .andExpect(status().isOk());
        verify(preauthorizationService).requestDischarge(any(), any());
    }

    @Test
    @WithMockUser(roles = "PROVIDER_USER")
    void dischargeRequestNeedsADischargeDate() throws Exception {
        mockMvc.perform(post("/api/v1/preauthorizations/{id}/discharge", preauthorizationId)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\": \"no date\"}"))
                .andExpect(status().isBadRequest());
        verify(preauthorizationService, never()).requestDischarge(any(), any());
    }
}
