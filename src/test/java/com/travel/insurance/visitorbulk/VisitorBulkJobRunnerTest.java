package com.travel.insurance.visitorbulk;

import com.travel.insurance.visitor.Gender;
import com.travel.insurance.visitor.MaritalStatus;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VisitorBulkJobRunnerTest {

    @Mock
    private VisitorService visitorService;
    @Mock
    private VisitorBulkJobRepository jobRepository;
    @Mock
    private VisitorBulkJobErrorRepository errorRepository;

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private VisitorBulkJobRunner runner;
    private VisitorBulkJob job;
    private final UUID jobId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        runner = new VisitorBulkJobRunner(visitorService, jobRepository, errorRepository, validator);
        job = new VisitorBulkJob();
        job.setStatus(BulkJobStatus.QUEUED);
        org.mockito.Mockito.lenient().when(jobRepository.findById(jobId)).thenReturn(Optional.of(job));
    }

    private VisitorRequest row(String passport) {
        return new VisitorRequest(UUID.randomUUID(), "Jane Traveler", passport, LocalDate.of(1990, 1, 1),
                Gender.FEMALE, "GBR", "1 Street", "jane@example.com", "+254700000000",
                LocalDate.now().plusDays(1), LocalDate.now().plusDays(10), MaritalStatus.SINGLE,
                "Tourism", "http://photo", null, null, null, null, null, null, null, null, null);
    }

    @Test
    void createsEveryValidRowAndCompletesTheJob() {
        runner.process(jobId, List.of(row("P1"), row("P2")));

        verify(visitorService, org.mockito.Mockito.times(2)).create(any(VisitorRequest.class));
        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
        assertThat(job.getStartedAt()).isNotNull();
        assertThat(job.getFinishedAt()).isNotNull();
        verify(jobRepository).updateProgress(eq(jobId), eq(2), eq(2), eq(0), any());
    }

    @Test
    void recordsFailedRowsWithTheirRowNumberAndKeepsGoing() {
        VisitorRequest duplicate = row("P2");
        org.mockito.Mockito.lenient().doThrow(new IllegalStateException("Visitor already exists with passport number: P2"))
                .when(visitorService).create(org.mockito.ArgumentMatchers.argThat(r -> r != null && "P2".equals(r.passportNumber())));

        runner.process(jobId, List.of(row("P1"), duplicate, row("P3")));

        ArgumentCaptor<List<VisitorBulkJobError>> errors = ArgumentCaptor.forClass(List.class);
        verify(errorRepository).saveAll(errors.capture());
        assertThat(errors.getValue()).extracting(VisitorBulkJobError::getRowNumber, VisitorBulkJobError::getMessage).containsExactly(org.assertj.core.groups.Tuple.tuple(2, "Visitor already exists with passport number: P2"));
        assertThat(errors.getValue().get(0).getRowNumber()).isEqualTo(2);
        assertThat(errors.getValue().get(0).getPassportNumber()).isEqualTo("P2");
        assertThat(errors.getValue().get(0).getMessage()).contains("already exists");
        verify(jobRepository).updateProgress(eq(jobId), eq(3), eq(2), eq(1), any());
        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
    }

    @Test
    void rejectsInvalidRowsWithoutCallingTheVisitorService() {
        VisitorRequest blankName = new VisitorRequest(UUID.randomUUID(), " ", "P1", LocalDate.of(1990, 1, 1),
                Gender.FEMALE, "GBR", "1 Street", "jane@example.com", "+254700000000",
                LocalDate.now(), LocalDate.now(), MaritalStatus.SINGLE, "Tourism", "http://photo",
                null, null, null, null, null, null, null, null, null);
        List<VisitorRequest> rows = new ArrayList<>();
        rows.add(blankName);
        rows.add(null);

        runner.process(jobId, rows);

        verify(visitorService, never()).create(any());
        ArgumentCaptor<List<VisitorBulkJobError>> errors = ArgumentCaptor.forClass(List.class);
        verify(errorRepository).saveAll(errors.capture());
        assertThat(errors.getValue()).extracting(VisitorBulkJobError::getRowNumber).containsExactly(1, 2);
        assertThat(errors.getValue().get(0).getMessage()).contains("fullName");
        assertThat(errors.getValue().get(1).getPassportNumber()).isNull();
    }

    @Test
    void reportsProgressEveryHundredRows() {
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            rows.add(row("P" + i));
        }

        runner.process(jobId, rows);

        verify(jobRepository).updateProgress(eq(jobId), eq(100), eq(100), eq(0), any());
        verify(jobRepository).updateProgress(eq(jobId), eq(200), eq(200), eq(0), any());
        verify(jobRepository).updateProgress(eq(jobId), eq(250), eq(250), eq(0), any());
        verify(jobRepository, org.mockito.Mockito.times(3)).updateProgress(eq(jobId), anyInt(), anyInt(), anyInt(), any());
    }

    @Test
    void marksTheJobFailedWhenItCrashes() {
        doThrow(new IllegalArgumentException("boom")).when(jobRepository).updateProgress(any(), anyInt(), anyInt(), anyInt(), any());

        runner.run(jobId, List.of(row("P1")), null);

        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.FAILED);
        assertThat(job.getFailureReason()).contains("boom");
    }

    @Test
    void failsJobsInterruptedByARestart() {
        runner.failInterruptedJobs();

        verify(jobRepository).failAllInStatus(any(), eq(BulkJobStatus.FAILED), any(), any());
    }
}
