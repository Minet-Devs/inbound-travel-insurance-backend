package com.travel.insurance.minet;

import com.travel.insurance.auth.JwtTokenProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(MinetInboundRecordController.class)
class MinetInboundRecordControllerTest {

    private static final String BASE = "/api/v1/webhooks/minet";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private MinetInboundRecordService minetInboundRecordService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    private final UUID inboundId = UUID.randomUUID();

    private static final String CLAIM = """
            {"eventId":"e-1","minetClaimId":"6af2ef28","claimNumber":"CLM-1","type":"DC","status":"Pending",
             "member":{"passportNumber":"A1234567","membershipNumber":"M-1","name":"Jane Doe"},
             "provider":{"minetServiceProviderId":"prov-9","name":"Nairobi Hospital","branchName":"Main"},
             "benefitName":"Outpatient","visitType":"OUTPATIENT",
             "diagnoses":[{"code":"CA40","name":"Pneumonia"}],
             "currency":"KES","claimedAmount":1500.00,
             "invoices":[{"invoiceNumber":"INV-1","issueDate":"2026-12-08","totalAmount":1500.00,
               "items":[{"description":"Consultation","quantity":1,"unitPrice":1500.00,"amount":1500.00}]}],
             "somethingNew":true}
            """;

    private static final String PREAUTH = """
            {"minetPreauthId":"pa-77","preauthNumber":"PA-77","type":"PROXY","status":"Pending",
             "member":{"passportNumber":"A1234567"},
             "provider":{"minetServiceProviderId":"prov-9"},
             "benefitName":"Inpatient","visitType":"INPATIENT","treatmentDate":"2026-12-08",
             "requestedAmount":50000,"items":[{"description":"Admission","amount":50000}]}
            """;

    @Test
    @WithMockUser(roles = "ADMIN")
    void importsAClaimAndReturnsOurId() throws Exception {
        when(minetInboundRecordService.importClaim(any()))
                .thenReturn(new MinetInboundRecordRequests.ImportResponse(inboundId, true));

        mockMvc.perform(post(BASE + "/claims").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(CLAIM))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inboundReference").value(inboundId.toString()))
                .andExpect(jsonPath("$.created").value(true));

        verify(minetInboundRecordService).importClaim(org.mockito.ArgumentMatchers.argThat(claim -> {
            assertThat(claim.minetClaimId()).isEqualTo("6af2ef28");
            assertThat(claim.type()).isEqualTo("DC");
            assertThat(claim.member().passportNumber()).isEqualTo("A1234567");
            assertThat(claim.provider().branchName()).isEqualTo("Main");
            assertThat(claim.invoices()).hasSize(1);
            assertThat(claim.invoices().get(0).items().get(0).amount()).isEqualByComparingTo("1500.00");
            return true;
        }));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void unmatchedClaimReturns422WithTheReason() throws Exception {
        when(minetInboundRecordService.importClaim(any()))
                .thenThrow(new MinetMatchException("No visitor has passport ****4567"));

        mockMvc.perform(post(BASE + "/claims").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(CLAIM))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("No visitor has passport ****4567"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void claimWithoutPassportReturns400() throws Exception {
        String body = CLAIM.replace("\"passportNumber\":\"A1234567\",", "");

        mockMvc.perform(post(BASE + "/claims").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());

        verify(minetInboundRecordService, never()).importClaim(any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void importsAPreauth() throws Exception {
        when(minetInboundRecordService.importPreauth(any()))
                .thenReturn(new MinetInboundRecordRequests.ImportResponse(inboundId, false));

        mockMvc.perform(post(BASE + "/preauths").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(PREAUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inboundReference").value(inboundId.toString()))
                .andExpect(jsonPath("$.created").value(false));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void appliesAPreauthStatusChange() throws Exception {
        when(minetInboundRecordService.applyPreauthStatus(any()))
                .thenReturn(new MinetInboundRecordRequests.PreauthStatusUpdateResponse(inboundId, true));
        String body = "{\"eventId\":\"e-2\",\"inboundPreauthReference\":\"" + inboundId + "\","
                + "\"status\":\"Approved\",\"approvedAmount\":42000,\"changedAt\":\"2026-12-08T10:00:00Z\","
                + "\"comments\":[\"ok\"]}";

        mockMvc.perform(post(BASE + "/preauth-status").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preauthorizationId").value(inboundId.toString()))
                .andExpect(jsonPath("$.applied").value(true));

        verify(minetInboundRecordService).applyPreauthStatus(new MinetInboundRecordRequests.PreauthStatusUpdate(
                "e-2", inboundId.toString(), null, null, null, "Approved", new BigDecimal("42000"),
                Instant.parse("2026-12-08T10:00:00Z"), List.of("ok")));
    }

}
