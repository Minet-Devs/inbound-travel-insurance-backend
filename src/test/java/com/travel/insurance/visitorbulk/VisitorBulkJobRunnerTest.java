package com.travel.insurance.visitorbulk;

import com.travel.insurance.visitor.BulkCreateResult;
import com.travel.insurance.visitor.Gender;
import com.travel.insurance.visitor.MaritalStatus;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.minet.MinetVisitorSyncService;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitorbenefit.VisitorBenefitService;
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
    private VisitorBenefitService visitorBenefitService;
    @Mock
    private InsurerService insurerService;
    @Mock
    private MinetVisitorSyncService minetVisitorSyncService;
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
        runner = new VisitorBulkJobRunner(visitorService, visitorBenefitService, insurerService,
                minetVisitorSyncService, jobRepository, errorRepository, validator);
        job = new VisitorBulkJob();
        job.setStatus(BulkJobStatus.QUEUED);
        org.mockito.Mockito.lenient().when(jobRepository.findById(jobId)).thenReturn(Optional.of(job));
        org.mockito.Mockito.lenient().when(visitorService.createForBulk(any()))
                .thenAnswer(inv -> created(UUID.randomUUID()));
        batchAnswers(r -> BulkCreateResult.created(created(UUID.randomUUID())));
    }

    /** Stubs the batch call to answer every row of the chunk with {@code perRow}. */
    private void batchAnswers(java.util.function.Function<VisitorRequest, BulkCreateResult> perRow) {
        org.mockito.Mockito.lenient().doAnswer(inv ->
                ((List<VisitorRequest>) inv.getArgument(0)).stream().map(perRow).toList())
                .when(visitorService).createBatchForBulk(any());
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

        ArgumentCaptor<List<VisitorRequest>> batch = ArgumentCaptor.forClass(List.class);
        verify(visitorService).createBatchForBulk(batch.capture());
        assertThat(batch.getValue()).hasSize(2);
        verify(visitorService, never()).createForBulk(any());
        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
        assertThat(job.getStartedAt()).isNotNull();
        assertThat(job.getFinishedAt()).isNotNull();
        verify(jobRepository).updateProgress(eq(jobId), eq(2), eq(2), eq(0), any());
    }

    @Test
    void recordsFailedRowsWithTheirRowNumberAndKeepsGoing() {
        VisitorRequest duplicate = row("P2");
        batchAnswers(r -> "P2".equals(r.passportNumber())
                ? BulkCreateResult.failed(new IllegalStateException("Visitor already exists with passport number: P2"))
                : BulkCreateResult.created(created(UUID.randomUUID())));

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

        verify(visitorService, never()).createForBulk(any());
        verify(visitorService, never()).createBatchForBulk(any());
        ArgumentCaptor<List<VisitorBulkJobError>> errors = ArgumentCaptor.forClass(List.class);
        verify(errorRepository).saveAll(errors.capture());
        assertThat(errors.getValue()).extracting(VisitorBulkJobError::getRowNumber).containsExactly(1, 2);
        assertThat(errors.getValue().get(0).getMessage()).contains("fullName");
        assertThat(errors.getValue().get(1).getPassportNumber()).isNull();
    }

    @Test
    void flushesProgressOnlyEveryFiveHundredRowsAndAtTheEnd() {
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 1200; i++) {
            rows.add(row("P" + i));
        }

        runner.process(jobId, rows);

        verify(jobRepository).updateProgress(eq(jobId), eq(500), eq(500), eq(0), any());
        verify(jobRepository).updateProgress(eq(jobId), eq(1000), eq(1000), eq(0), any());
        verify(jobRepository).updateProgress(eq(jobId), eq(1200), eq(1200), eq(0), any());
        verify(jobRepository, org.mockito.Mockito.times(3)).updateProgress(eq(jobId), anyInt(), anyInt(), anyInt(), any());
    }

    @Test
    void createsRowsInOneBatchPerHundredRows() {
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            rows.add(row("P" + i));
        }

        runner.process(jobId, rows);

        ArgumentCaptor<List<VisitorRequest>> batches = ArgumentCaptor.forClass(List.class);
        verify(visitorService, org.mockito.Mockito.times(3)).createBatchForBulk(batches.capture());
        assertThat(batches.getAllValues()).extracting(List::size).containsExactly(100, 100, 50);
        verify(visitorService, never()).createForBulk(any());
    }

    @Test
    void retriesAChunkRowByRowWhenTheWholeBatchFails() {
        org.mockito.Mockito.doThrow(new IllegalStateException("unique constraint")).when(visitorService).createBatchForBulk(any());
        org.mockito.Mockito.when(visitorService.createForBulk(any()))
                .thenAnswer(inv -> created(UUID.randomUUID()))
                .thenThrow(new IllegalStateException("Visitor already exists with passport number: P2"))
                .thenAnswer(inv -> created(UUID.randomUUID()));

        runner.process(jobId, List.of(row("P1"), row("P2"), row("P3")));

        verify(visitorService, org.mockito.Mockito.times(3)).createForBulk(any());
        verify(jobRepository).updateProgress(eq(jobId), eq(3), eq(2), eq(1), any());
        ArgumentCaptor<List<VisitorBulkJobError>> errors = ArgumentCaptor.forClass(List.class);
        verify(errorRepository).saveAll(errors.capture());
        assertThat(errors.getValue()).extracting(VisitorBulkJobError::getRowNumber).containsExactly(2);
        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
    }

    @Test
    void benefitsAndTokensAreStillDeferredPerHundredRowsNotPerProgressFlush() {
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 250; i++) {
            rows.add(row("P" + i));
        }

        runner.process(jobId, rows);

        verify(visitorBenefitService, org.mockito.Mockito.times(3)).provisionCatalogBenefits(any());
    }

    @Test
    void abortsAfterConsecutiveDatabaseConnectionFailuresInsteadOfGrindingThroughEveryRow() {
        org.mockito.Mockito.doThrow(new org.springframework.transaction.CannotCreateTransactionException("pool")).when(visitorService).createBatchForBulk(any());
        org.mockito.Mockito.when(visitorService.createForBulk(any()))
                .thenAnswer(inv -> created(UUID.randomUUID()))
                .thenAnswer(inv -> created(UUID.randomUUID()))
                .thenAnswer(inv -> created(UUID.randomUUID()))
                .thenThrow(new org.springframework.transaction.CannotCreateTransactionException(
                        "Could not open JPA EntityManager for transaction",
                        new java.sql.SQLTransientConnectionException("Connection is not available")));
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            rows.add(row("P" + i));
        }

        runner.process(jobId, rows);

        verify(visitorService, org.mockito.Mockito.times(3 + VisitorBulkJobRunner.MAX_CONSECUTIVE_INFRA_FAILURES))
                .createForBulk(any());
        verify(jobRepository).updateProgress(eq(jobId), eq(8), eq(3), eq(5), any());
        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.FAILED);
        assertThat(job.getFinishedAt()).isNotNull();
        assertThat(job.getFailureReason()).contains("5 consecutive").contains("row 8 of 50")
                .contains("42 rows were not attempted");
        // the three visitors that were created before the abort are still finished off
        verify(visitorBenefitService).provisionCatalogBenefits(org.mockito.ArgumentMatchers.argThat(ids -> ids.size() == 3));
        verify(minetVisitorSyncService).syncVisitors(org.mockito.ArgumentMatchers.argThat(ids -> ids.size() == 3));
        ArgumentCaptor<List<VisitorBulkJobError>> errors = ArgumentCaptor.forClass(List.class);
        verify(errorRepository).saveAll(errors.capture());
        assertThat(errors.getValue()).hasSize(5);
    }

    @Test
    void doesNotAbortWhenConnectionFailuresAreInterleavedWithSuccesses() {
        RuntimeException poolTimeout = new org.springframework.transaction.CannotCreateTransactionException("pool");
        org.mockito.Mockito.doThrow(new IllegalStateException("batch rejected")).when(visitorService).createBatchForBulk(any());
        org.mockito.Mockito.when(visitorService.createForBulk(any())).thenAnswer(new org.mockito.stubbing.Answer<VisitorResponse>() {
            private int calls;

            @Override
            public VisitorResponse answer(org.mockito.invocation.InvocationOnMock inv) {
                if (calls++ % 2 == 0) {
                    throw poolTimeout;
                }
                return created(UUID.randomUUID());
            }
        });
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            rows.add(row("P" + i));
        }

        runner.process(jobId, rows);

        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
        verify(visitorService, org.mockito.Mockito.times(20)).createForBulk(any());
    }

    @Test
    void doesNotAbortOnOrdinaryRowFailures() {
        batchAnswers(r -> BulkCreateResult.failed(
                new IllegalStateException("Visitor already exists with passport number: X")));
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            rows.add(row("P" + i));
        }

        runner.process(jobId, rows);

        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
        verify(jobRepository).updateProgress(eq(jobId), eq(20), eq(0), eq(20), any());
    }

    @Test
    void recognisesDatabaseConnectionFailuresAnywhereInTheCauseChain() {
        assertThat(VisitorBulkJobRunner.isInfrastructureFailure(new RuntimeException("wrapper",
                new org.hibernate.exception.JDBCConnectionException("x", new java.sql.SQLException("y"))))).isTrue();
        assertThat(VisitorBulkJobRunner.isInfrastructureFailure(
                new org.springframework.dao.DataAccessResourceFailureException("down"))).isTrue();
        assertThat(VisitorBulkJobRunner.isInfrastructureFailure(new IllegalStateException("duplicate"))).isFalse();
        assertThat(VisitorBulkJobRunner.isInfrastructureFailure(null)).isFalse();
    }

    @Test
    void marksTheJobFailedWhenItCrashes() {
        doThrow(new IllegalArgumentException("boom")).when(jobRepository).updateProgress(any(), anyInt(), anyInt(), anyInt(), any());

        runner.run(jobId, List.of(row("P1")), null);

        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.FAILED);
        assertThat(job.getFailureReason()).contains("boom");
    }

    private VisitorResponse created(UUID insurerId) {
        VisitorResponse response = org.mockito.Mockito.mock(VisitorResponse.class);
        org.mockito.Mockito.lenient().when(response.id()).thenReturn(UUID.randomUUID());
        org.mockito.Mockito.lenient().when(response.insurerId()).thenReturn(insurerId);
        return response;
    }

    @Test
    void defersBenefitsAndTokensPerChunkAndSyncsToMinetAfterTheJobCompletes() {
        UUID insurerA = UUID.randomUUID();
        UUID insurerB = UUID.randomUUID();
        batchAnswers(r -> BulkCreateResult.created(created("B".equals(r.passportNumber()) ? insurerB : insurerA)));
        List<VisitorRequest> rows = new ArrayList<>();
        for (int i = 0; i < 99; i++) {
            rows.add(row("A" + i));
        }
        rows.add(row("B"));
        rows.add(row("A-last"));

        runner.process(jobId, rows);

        verify(visitorBenefitService).provisionCatalogBenefits(org.mockito.ArgumentMatchers.argThat(ids -> ids.size() == 100));
        verify(visitorBenefitService).provisionCatalogBenefits(org.mockito.ArgumentMatchers.argThat(ids -> ids.size() == 1));
        verify(insurerService).consumePolicyTokens(insurerA, 99);
        verify(insurerService).consumePolicyTokens(insurerB, 1);
        verify(insurerService).consumePolicyTokens(insurerA, 1);
        ArgumentCaptor<java.util.Collection<UUID>> minet = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(minetVisitorSyncService, org.mockito.Mockito.times(2)).syncVisitors(minet.capture());
        assertThat(minet.getAllValues()).extracting(java.util.Collection::size).containsExactly(100, 1);
        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
    }

    @Test
    void doesNotProvisionAnythingForRowsThatFail() {
        batchAnswers(r -> BulkCreateResult.failed(new IllegalStateException("nope")));

        runner.process(jobId, List.of(row("P1")));

        verify(visitorBenefitService, never()).provisionCatalogBenefits(any());
        verify(insurerService, never()).consumePolicyTokens(any(), anyInt());
        verify(minetVisitorSyncService, never()).syncVisitors(any());
    }

    @Test
    void aFailedDeferredStepDoesNotStopTheJobButIsReported() {
        doThrow(new IllegalStateException("db down")).when(visitorBenefitService).provisionCatalogBenefits(any());

        runner.process(jobId, List.of(row("P1")));

        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
        assertThat(job.getFailureReason()).contains("provisioning benefits");
        verify(insurerService).consumePolicyTokens(any(), eq(1));
    }

    @Test
    void aMinetFailureDoesNotFailTheJob() {
        doThrow(new IllegalStateException("minet down")).when(minetVisitorSyncService).syncVisitors(any());

        runner.process(jobId, List.of(row("P1")));

        assertThat(job.getStatus()).isEqualTo(BulkJobStatus.COMPLETED);
        assertThat(job.getFailureReason()).isNull();
    }

    @Test
    void failsJobsInterruptedByARestart() {
        runner.failInterruptedJobs();

        verify(jobRepository).failAllInStatus(any(), eq(BulkJobStatus.FAILED), any(), any());
    }
}
