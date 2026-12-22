package com.travel.insurance.visitor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.visitor.dto.AgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.InsurerAgeGroupVisitorCount;
import com.travel.insurance.visitor.dto.CountryVisitorCount;
import com.travel.insurance.visitor.dto.InsurerVisitorCount;
import com.travel.insurance.visitor.dto.FetchedByInsurerUpdateResponse;
import com.travel.insurance.visitor.dto.InsurerVisitorResponse;
import com.travel.insurance.visitor.dto.InsurerVisitorTrendBucket;
import com.travel.insurance.visitor.dto.TrendPeriod;
import com.travel.insurance.visitor.dto.VisitorEntryExitUpdate;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitor.dto.VisitorStatusUpdate;
import com.travel.insurance.visitorbenefit.VisitorBenefitService;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VisitorController.class)
class VisitorControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private VisitorService visitorService;

    @MockBean
    private VisitorBenefitService visitorBenefitService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    private final UUID visitorId = UUID.randomUUID();
    private final UUID policyId = UUID.randomUUID();
    private final UUID benefitId = UUID.randomUUID();

    private VisitorResponse sampleVisitor() {
        return new VisitorResponse(visitorId, policyId, UUID.randomUUID(), "Jane Traveler", "P1234567",
                LocalDate.of(1990, 5, 12), 36, Gender.FEMALE, "Germany", "12 Example Street, Berlin",
                "jane.traveler@example.com", "+254700000000",
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 11, 1), LocalDate.of(2027, 8, 1),
                MaritalStatus.SINGLE, "Tourism", "https://storage.example.com/photos/jane.jpg", null,
                VisitorStatus.PENDING, "John Traveler", "+254711111111",
                null, new BigDecimal("150.50"), null, null, null, null, null,
                Instant.now(), Instant.now());
    }

    private VisitorRequest sampleRequest() {
        return new VisitorRequest(policyId, "Jane Traveler", "P1234567",
                LocalDate.of(1990, 5, 12), Gender.FEMALE, "Germany", "12 Example Street, Berlin",
                "jane.traveler@example.com", "+254700000000",
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 11, 1),
                MaritalStatus.SINGLE, "Tourism", "https://storage.example.com/photos/jane.jpg", null,
                "John Traveler", "+254711111111",
                null, null, null, null, null, null);
    }

    private VisitorBenefitResponse sampleBenefit() {
        return new VisitorBenefitResponse(UUID.randomUUID(), visitorId, benefitId,
                "Medical Expenses", new BigDecimal("100000.00"), BigDecimal.ZERO,
                new BigDecimal("100000.00"), VisitorStatus.PENDING,
                Instant.now(), Instant.now(), java.time.LocalDate.now().plusDays(90));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void getByIdReturnsKycWithAssignedBenefits() throws Exception {
        when(visitorService.getById(visitorId)).thenReturn(sampleVisitor());
        when(visitorBenefitService.listAllByVisitor(visitorId))
                .thenReturn(List.of(sampleBenefit()));

        mockMvc.perform(get("/api/v1/visitors/{id}", visitorId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(visitorId.toString()))
                .andExpect(jsonPath("$.fullName").value("Jane Traveler"))
                .andExpect(jsonPath("$.passportNumber").value("P1234567"))
                .andExpect(jsonPath("$.age").value(36))
                .andExpect(jsonPath("$.premiumAmountPaid").value(150.50))
                .andExpect(jsonPath("$.policyId").value(policyId.toString()))
                .andExpect(jsonPath("$.visitorBenefits[0].benefitId").value(benefitId.toString()))
                .andExpect(jsonPath("$.visitorBenefits[0].benefitName").value("Medical Expenses"))
                .andExpect(jsonPath("$.visitorBenefits[0].limitAmount").value(100000.00))
                .andExpect(jsonPath("$.visitorBenefits[0].utilizedAmount").value(0))
                .andExpect(jsonPath("$.visitorBenefits[0].balance").value(100000.00));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void getByPassportNumberReturnsKycWithAssignedBenefits() throws Exception {
        when(visitorService.getByPassportNumber("P1234567")).thenReturn(sampleVisitor());
        when(visitorBenefitService.listAllByVisitor(visitorId))
                .thenReturn(List.of(sampleBenefit()));

        mockMvc.perform(get("/api/v1/visitors/by-passport").param("passportNumber", "P1234567"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passportNumber").value("P1234567"))
                .andExpect(jsonPath("$.visitorBenefits[0].benefitName").value("Medical Expenses"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void listByPolicyIdReturnsAllVisitorsWithAssignedBenefits() throws Exception {
        when(visitorService.listByPolicyId(policyId)).thenReturn(List.of(sampleVisitor()));
        when(visitorBenefitService.listAllByVisitor(visitorId))
                .thenReturn(List.of(sampleBenefit()));

        mockMvc.perform(get("/api/v1/visitors/by-policy").param("policyId", policyId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].policyId").value(policyId.toString()))
                .andExpect(jsonPath("$[0].visitorBenefits[0].benefitName").value("Medical Expenses"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void updateStatusByPassportNumberReturnsUpdatedVisitor() throws Exception {
        when(visitorService.updateVisitorStatusByPassportNumber(
                eq("P1234567"), any(VisitorStatusUpdate.class)))
                .thenReturn(sampleVisitor());

        mockMvc.perform(patch("/api/v1/visitors/by-passport/status")
                        .with(csrf())
                        .param("passportNumber", "P1234567")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"visitorStatus\":\"ACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passportNumber").value("P1234567"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void updateEntryExitByPassportNumberReturnsUpdatedVisitor() throws Exception {
        when(visitorService.updateEntryExitByPassportNumber(
                eq("P1234567"), any(VisitorEntryExitUpdate.class)))
                .thenReturn(sampleVisitor());

        mockMvc.perform(patch("/api/v1/visitors/by-passport/entry-exit")
                        .with(csrf())
                        .param("passportNumber", "P1234567")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryTimestamp\":\"2026-08-01T10:00:00Z\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passportNumber").value("P1234567"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void updateEntryExitByPassportNumberRejectsBothTimestampsProvided() throws Exception {
        when(visitorService.updateEntryExitByPassportNumber(
                eq("P1234567"), any(VisitorEntryExitUpdate.class)))
                .thenThrow(new IllegalArgumentException(
                        "Exactly one of entryTimestamp or exitTimestamp must be provided"));

        mockMvc.perform(patch("/api/v1/visitors/by-passport/entry-exit")
                        .with(csrf())
                        .param("passportNumber", "P1234567")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entryTimestamp\":\"2026-08-01T10:00:00Z\","
                                + "\"exitTimestamp\":\"2026-08-10T10:00:00Z\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void listFiltersByInsurerId() throws Exception {
        UUID insurerId = UUID.randomUUID();
        when(visitorService.list(eq(insurerId), any()))
                .thenReturn(new PageImpl<>(List.of(sampleVisitor())));

        mockMvc.perform(get("/api/v1/visitors").param("insurerId", insurerId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(visitorId.toString()));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void listByInsurerReturnsSummaryFields() throws Exception {
        UUID insurerId = UUID.randomUUID();
        when(visitorService.listByInsurer(eq(insurerId), any()))
                .thenReturn(new PageImpl<>(List.of(new InsurerVisitorResponse(
                        "Jane Doe", "P123", LocalDate.of(1990, 1, 1), Gender.FEMALE, "US", 35,
                        LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 10), "CERT-1", false))));

        mockMvc.perform(get("/api/v1/visitors/by-insurer").param("insurerId", insurerId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].fullName").value("Jane Doe"))
                .andExpect(jsonPath("$.content[0].passportNumber").value("P123"))
                .andExpect(jsonPath("$.content[0].certificateSerialNumber").value("CERT-1"))
                .andExpect(jsonPath("$.content[0].fetchedByInsurer").value(false));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void listByInsurerWithoutInsurerIdIsBadRequest() throws Exception {
        mockMvc.perform(get("/api/v1/visitors/by-insurer"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void updateFetchedByInsurerReturnsUpdatedAndNotFound() throws Exception {
        when(visitorService.updateFetchedByInsurerByPassportNumbers(List.of("P1234567", "UNKNOWN"), true))
                .thenReturn(new FetchedByInsurerUpdateResponse(
                        List.of(new InsurerVisitorResponse(
                                "Jane Doe", "P1234567", LocalDate.of(1990, 1, 1), Gender.FEMALE, "US", 35,
                                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 10), "CERT-1", true)),
                        List.of("UNKNOWN")));

        mockMvc.perform(patch("/api/v1/visitors/by-passport/fetched-by-insurer")
                        .with(csrf())
                        .param("fetchedByInsurer", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passportNumbers\":[\"P1234567\",\"UNKNOWN\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated[0].passportNumber").value("P1234567"))
                .andExpect(jsonPath("$.updated[0].fetchedByInsurer").value(true))
                .andExpect(jsonPath("$.notFound[0]").value("UNKNOWN"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void updateFetchedByInsurerRejectsMissingParamOrEmptyList() throws Exception {
        mockMvc.perform(patch("/api/v1/visitors/by-passport/fetched-by-insurer")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passportNumbers\":[\"P1\"]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/api/v1/visitors/by-passport/fetched-by-insurer")
                        .with(csrf())
                        .param("fetchedByInsurer", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passportNumbers\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void getWithoutAuthenticationIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/visitors/{id}", visitorId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void createReturnsCreatedWithKycFields() throws Exception {
        when(visitorService.create(any(VisitorRequest.class))).thenReturn(sampleVisitor());

        mockMvc.perform(post("/api/v1/visitors")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(sampleRequest())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.address").value("12 Example Street, Berlin"))
                .andExpect(jsonPath("$.reasonForTravel").value("Tourism"))
                .andExpect(jsonPath("$.facePhotoUrl").value("https://storage.example.com/photos/jane.jpg"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void createRejectsMissingRequiredKycFields() throws Exception {
        VisitorRequest missingFields = new VisitorRequest(policyId, "Jane Traveler", "P1234567",
                LocalDate.of(1990, 5, 12), Gender.FEMALE, "Germany", "",
                "jane.traveler@example.com", "+254700000000",
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 11, 1),
                MaritalStatus.SINGLE, "", "", null,
                "John Traveler", "+254711111111",
                null, null, null, null, null, null);

        mockMvc.perform(post("/api/v1/visitors")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(missingFields)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Validation failed"));
    }

    @Test
    @WithMockUser
    void distributionByInsurerReturnsCounts() throws Exception {
        UUID insurerId = UUID.randomUUID();
        when(visitorService.countByInsurer(null, null))
                .thenReturn(List.of(new InsurerVisitorCount(insurerId, "Minet Insurance", 12)));

        mockMvc.perform(get("/api/v1/visitors/distribution-by-insurer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].insurerId").value(insurerId.toString()))
                .andExpect(jsonPath("$[0].insurerName").value("Minet Insurance"))
                .andExpect(jsonPath("$[0].totalVisitors").value(12));
    }

    @Test
    @WithMockUser
    void distributionByInsurerPassesMonthAndYear() throws Exception {
        UUID insurerId = UUID.randomUUID();
        when(visitorService.countByInsurer(3, 2026))
                .thenReturn(List.of(new InsurerVisitorCount(insurerId, "Minet Insurance", 4)));

        mockMvc.perform(get("/api/v1/visitors/distribution-by-insurer")
                        .param("month", "3").param("year", "2026"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].totalVisitors").value(4));
    }

    @Test
    @WithMockUser
    void trendByInsurerDefaultsToMonthlyForAllInsurers() throws Exception {
        UUID insurerId = UUID.randomUUID();
        when(visitorService.trendByInsurer(TrendPeriod.MONTHLY, null)).thenReturn(List.of(
                new InsurerVisitorTrendBucket(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
                        List.of(new InsurerVisitorCount(insurerId, "Minet Insurance", 7)))));

        mockMvc.perform(get("/api/v1/visitors/trend-by-insurer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].periodStart").value("2026-11-01"))
                .andExpect(jsonPath("$[0].insurers[0].insurerName").value("Minet Insurance"))
                .andExpect(jsonPath("$[0].insurers[0].totalVisitors").value(7));
    }

    @Test
    @WithMockUser
    void trendByInsurerPassesPeriodAndInsurerId() throws Exception {
        UUID insurerId = UUID.randomUUID();
        when(visitorService.trendByInsurer(TrendPeriod.WEEKLY, insurerId)).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/visitors/trend-by-insurer")
                        .param("period", "WEEKLY").param("insurerId", insurerId.toString()))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser
    void distributionByCountryPassesFiltersAndReturnsCounts() throws Exception {
        when(visitorService.countByCountry("USA", 3, 2026))
                .thenReturn(List.of(new CountryVisitorCount("USA", 5)));

        mockMvc.perform(get("/api/v1/visitors/distribution-by-country")
                        .param("country", "USA").param("month", "3").param("year", "2026"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].country").value("USA"))
                .andExpect(jsonPath("$[0].totalVisitors").value(5));
    }

    @Test
    @WithMockUser
    void distributionByCountryWithoutParamsReturnsAllCountries() throws Exception {
        when(visitorService.countByCountry(null, null, null)).thenReturn(List.of(
                new CountryVisitorCount("GBR", 2), new CountryVisitorCount("USA", 5)));

        mockMvc.perform(get("/api/v1/visitors/distribution-by-country"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].country").value("USA"));
    }

    @Test
    @WithMockUser
    void exemptNationalitiesReturnsCodes() throws Exception {
        when(visitorService.getExemptNationalities()).thenReturn(List.of("BDI", "KEN"));

        mockMvc.perform(get("/api/v1/visitors/exempt-nationalities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0]").value("BDI"))
                .andExpect(jsonPath("$[1]").value("KEN"));
    }

    @Test
    @WithMockUser
    void distributionByAgeGroupReturnsCounts() throws Exception {
        when(visitorService.countByAgeGroup()).thenReturn(List.of(
                new AgeGroupVisitorCount("0-2", 1),
                new AgeGroupVisitorCount("3-17", 2),
                new AgeGroupVisitorCount("18+", 3),
                new AgeGroupVisitorCount("Unknown", 4)));

        mockMvc.perform(get("/api/v1/visitors/distribution-by-age-group"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ageGroup").value("0-2"))
                .andExpect(jsonPath("$[0].totalVisitors").value(1))
                .andExpect(jsonPath("$[1].ageGroup").value("3-17"))
                .andExpect(jsonPath("$[2].ageGroup").value("18+"))
                .andExpect(jsonPath("$[2].totalVisitors").value(3))
                .andExpect(jsonPath("$[3].ageGroup").value("Unknown"))
                .andExpect(jsonPath("$[3].totalVisitors").value(4));
    }

    @Test
    @WithMockUser
    void distributionByInsurerAndAgeGroupReturnsNestedCounts() throws Exception {
        UUID insurerId = UUID.randomUUID();
        when(visitorService.countByInsurerAndAgeGroup(null, null, null, null)).thenReturn(List.of(
                new InsurerAgeGroupVisitorCount(insurerId, "Minet Insurance", List.of(
                        new AgeGroupVisitorCount("0-2", 1),
                        new AgeGroupVisitorCount("3-17", 2),
                        new AgeGroupVisitorCount("18+", 3),
                        new AgeGroupVisitorCount("Unknown", 4)), 10)));

        mockMvc.perform(get("/api/v1/visitors/distribution-by-insurer-and-age-group"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].insurerId").value(insurerId.toString()))
                .andExpect(jsonPath("$[0].insurerName").value("Minet Insurance"))
                .andExpect(jsonPath("$[0].totalVisitors").value(10))
                .andExpect(jsonPath("$[0].ageGroups[0].ageGroup").value("0-2"))
                .andExpect(jsonPath("$[0].ageGroups[2].ageGroup").value("18+"))
                .andExpect(jsonPath("$[0].ageGroups[2].totalVisitors").value(3));
    }

    @Test
    @WithMockUser
    void distributionByInsurerAndAgeGroupPassesPeriodParams() throws Exception {
        when(visitorService.countByInsurerAndAgeGroup(null, null,
                java.time.LocalDate.of(2026, 11, 2), java.time.LocalDate.of(2026, 11, 8))).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/visitors/distribution-by-insurer-and-age-group")
                        .param("from", "2026-11-02").param("to", "2026-11-08"))
                .andExpect(status().isOk());

        verify(visitorService).countByInsurerAndAgeGroup(null, null,
                java.time.LocalDate.of(2026, 11, 2), java.time.LocalDate.of(2026, 11, 8));
    }
}
