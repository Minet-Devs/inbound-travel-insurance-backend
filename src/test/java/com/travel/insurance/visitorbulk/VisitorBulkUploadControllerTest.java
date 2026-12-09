package com.travel.insurance.visitorbulk;

import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.visitorbulk.dto.BulkJobErrorResponse;
import com.travel.insurance.visitorbulk.dto.BulkJobResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VisitorBulkUploadController.class)
class VisitorBulkUploadControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private VisitorBulkUploadService bulkUploadService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    private final UUID jobId = UUID.randomUUID();

    private BulkJobResponse job(BulkJobStatus status) {
        return new BulkJobResponse(jobId, status, 2, 0, 0, 0, null, null, null, null);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void submitReturns202WithTheJob() throws Exception {
        when(bulkUploadService.submit(any())).thenReturn(job(BulkJobStatus.QUEUED));

        mockMvc.perform(post("/api/v1/visitors/bulk").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("[{},{}]"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(jobId.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void listJobsFiltersByStatus() throws Exception {
        when(bulkUploadService.listJobs(any(), any()))
                .thenReturn(new PageImpl<>(List.of(job(BulkJobStatus.RUNNING))));

        mockMvc.perform(get("/api/v1/visitors/bulk/jobs").param("status", "RUNNING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].status").value("RUNNING"));

        org.mockito.Mockito.verify(bulkUploadService).listJobs(org.mockito.ArgumentMatchers.eq(BulkJobStatus.RUNNING), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void listJobsWithoutStatusPassesNull() throws Exception {
        when(bulkUploadService.listJobs(any(), any())).thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/v1/visitors/bulk/jobs")).andExpect(status().isOk());

        org.mockito.Mockito.verify(bulkUploadService).listJobs(org.mockito.ArgumentMatchers.isNull(), any());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void listJobsRejectsAnUnknownStatus() throws Exception {
        mockMvc.perform(get("/api/v1/visitors/bulk/jobs").param("status", "NOPE"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "CONTACT_CENTER")
    void getJobReturnsProgress() throws Exception {
        when(bulkUploadService.getJob(jobId)).thenReturn(job(BulkJobStatus.RUNNING));

        mockMvc.perform(get("/api/v1/visitors/bulk/jobs/{id}", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.totalRows").value(2));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void getJobErrorsReturnsAPageOfRowErrors() throws Exception {
        when(bulkUploadService.getJobErrors(any(), any())).thenReturn(
                new PageImpl<>(List.of(new BulkJobErrorResponse(7, "P7", "Visitor already exists"))));

        mockMvc.perform(get("/api/v1/visitors/bulk/jobs/{id}/errors", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].rowNumber").value(7))
                .andExpect(jsonPath("$.content[0].passportNumber").value("P7"));
    }
}
