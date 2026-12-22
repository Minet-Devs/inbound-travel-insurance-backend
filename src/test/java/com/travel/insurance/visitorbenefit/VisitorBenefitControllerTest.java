package com.travel.insurance.visitorbenefit;

import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.visitor.VisitorStatus;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VisitorBenefitController.class)
class VisitorBenefitControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private VisitorBenefitService visitorBenefitService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    @WithMockUser
    void provisionByPassportReturnsAllVisitorBenefits() throws Exception {
        UUID visitorId = UUID.randomUUID();
        UUID benefitId = UUID.randomUUID();
        when(visitorBenefitService.provisionMissingCatalogBenefitsByPassportNumber("P1234567"))
                .thenReturn(List.of(new VisitorBenefitResponse(UUID.randomUUID(), visitorId, benefitId,
                        "Medical", new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("500.00"),
                        VisitorStatus.ACTIVE, Instant.now(), Instant.now(), java.time.LocalDate.now().plusDays(90))));

        mockMvc.perform(post("/api/v1/visitor-benefits/by-passport")
                        .param("passportNumber", "P1234567")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].visitorId").value(visitorId.toString()))
                .andExpect(jsonPath("$[0].benefitId").value(benefitId.toString()))
                .andExpect(jsonPath("$[0].benefitName").value("Medical"));

        verify(visitorBenefitService).provisionMissingCatalogBenefitsByPassportNumber("P1234567");
    }

    @Test
    @WithMockUser
    void provisionByPassportReturns404ForUnknownPassport() throws Exception {
        when(visitorBenefitService.provisionMissingCatalogBenefitsByPassportNumber("UNKNOWN"))
                .thenThrow(new ResourceNotFoundException("Visitor", "UNKNOWN"));

        mockMvc.perform(post("/api/v1/visitor-benefits/by-passport")
                        .param("passportNumber", "UNKNOWN")
                        .with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser
    void cancelByPassportReturnsUpdatedBenefits() throws Exception {
        UUID visitorId = UUID.randomUUID();
        when(visitorBenefitService.cancelByPassportNumber("P1234567"))
                .thenReturn(List.of(new VisitorBenefitResponse(UUID.randomUUID(), visitorId, UUID.randomUUID(),
                        "Medical", new BigDecimal("500.00"), BigDecimal.ZERO, new BigDecimal("500.00"),
                        VisitorStatus.CANCELLED, Instant.now(), Instant.now(), java.time.LocalDate.now().plusDays(90))));

        mockMvc.perform(put("/api/v1/visitor-benefits/cancel-by-passport")
                        .param("passportNumber", "P1234567")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("CANCELLED"));

        verify(visitorBenefitService).cancelByPassportNumber("P1234567");
    }

    @Test
    @WithMockUser
    void cancelByPassportReturns404ForUnknownPassport() throws Exception {
        when(visitorBenefitService.cancelByPassportNumber("UNKNOWN"))
                .thenThrow(new ResourceNotFoundException("Visitor", "UNKNOWN"));

        mockMvc.perform(put("/api/v1/visitor-benefits/cancel-by-passport")
                        .param("passportNumber", "UNKNOWN")
                        .with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser
    void cancelByPassportReturns409WhenNothingCancellable() throws Exception {
        when(visitorBenefitService.cancelByPassportNumber("P1234567"))
                .thenThrow(new IllegalStateException("No cancellable benefits"));

        mockMvc.perform(put("/api/v1/visitor-benefits/cancel-by-passport")
                        .param("passportNumber", "P1234567")
                        .with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    @WithMockUser
    void provisionByPassportReturns400WhenPassportNumberMissing() throws Exception {
        mockMvc.perform(post("/api/v1/visitor-benefits/by-passport").with(csrf()))
                .andExpect(status().isBadRequest());
    }
}
