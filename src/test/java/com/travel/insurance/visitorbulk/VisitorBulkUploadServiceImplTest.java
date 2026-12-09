package com.travel.insurance.visitorbulk;

import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitorbulk.dto.BulkJobResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VisitorBulkUploadServiceImplTest {

    @Mock
    private VisitorBulkJobRepository jobRepository;
    @Mock
    private VisitorBulkJobErrorRepository errorRepository;
    @Mock
    private VisitorBulkJobRunner runner;

    private VisitorBulkUploadServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new VisitorBulkUploadServiceImpl(jobRepository, errorRepository, runner);
        ReflectionTestUtils.setField(service, "maxRows", 3);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private VisitorRequest anyRow() {
        return new VisitorRequest(null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void queuesAJobAndHandsTheRowsToTheRunner() {
        when(jobRepository.save(any(VisitorBulkJob.class))).thenAnswer(inv -> {
            VisitorBulkJob j = inv.getArgument(0);
            j.setId(UUID.randomUUID());
            return j;
        });

        BulkJobResponse response = service.submit(List.of(anyRow(), anyRow()));

        assertThat(response.status()).isEqualTo(BulkJobStatus.QUEUED);
        assertThat(response.totalRows()).isEqualTo(2);
        verify(runner).run(any(UUID.class), any(), any());
    }

    @Test
    void rejectsEmptyAndOversizedBatches() {
        assertThatThrownBy(() -> service.submit(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.submit(List.of(anyRow(), anyRow(), anyRow(), anyRow())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at most 3");
    }

    @Test
    void failsTheJobAndConflictsWhenTheQueueIsFull() {
        when(jobRepository.save(any(VisitorBulkJob.class))).thenAnswer(inv -> {
            VisitorBulkJob j = inv.getArgument(0);
            j.setId(UUID.randomUUID());
            return j;
        });
        doThrow(new TaskRejectedException("full")).when(runner).run(any(), any(), any());

        assertThatThrownBy(() -> service.submit(List.of(anyRow())))
                .isInstanceOf(IllegalStateException.class);

        verify(jobRepository, org.mockito.Mockito.times(2)).save(any(VisitorBulkJob.class));
    }

    @Test
    void hidesAJobFromUsersWhoDidNotSubmitIt() {
        UUID jobId = UUID.randomUUID();
        VisitorBulkJob job = new VisitorBulkJob();
        job.setCreatedBy(UUID.randomUUID());
        when(jobRepository.findById(jobId)).thenReturn(Optional.of(job));
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("someone-else", "x", "ROLE_CONTACT_CENTER"));

        assertThatThrownBy(() -> service.getJob(jobId)).isInstanceOf(ResourceNotFoundException.class);
    }

    private static final org.springframework.data.domain.Pageable PAGE =
            org.springframework.data.domain.PageRequest.of(0, 20);

    @Test
    void adminListsEveryJobInTheStatus() {
        VisitorBulkJob job = new VisitorBulkJob();
        job.setStatus(BulkJobStatus.RUNNING);
        when(jobRepository.findByStatus(BulkJobStatus.RUNNING, PAGE))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(job)));
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("admin", "x", "ROLE_ADMIN"));

        assertThat(service.listJobs(BulkJobStatus.RUNNING, PAGE).getContent())
                .extracting(BulkJobResponse::status).containsExactly(BulkJobStatus.RUNNING);
    }

    @Test
    void adminWithoutAStatusListsAllJobs() {
        when(jobRepository.findAll(PAGE)).thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("admin", "x", "ROLE_ADMIN"));

        assertThat(service.listJobs(null, PAGE).getContent()).isEmpty();
        verify(jobRepository).findAll(PAGE);
    }

    @Test
    void nonAdminListsOnlyTheJobsTheySubmitted() {
        UUID userId = UUID.randomUUID();
        com.travel.insurance.common.util.AuthenticatedUser principal =
                new com.travel.insurance.common.util.AuthenticatedUser(userId, null, "CONTACT_CENTER");
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(principal, "x", "ROLE_CONTACT_CENTER"));
        when(jobRepository.findByStatusAndCreatedBy(BulkJobStatus.QUEUED, userId, PAGE))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));
        when(jobRepository.findByCreatedBy(userId, PAGE))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));

        service.listJobs(BulkJobStatus.QUEUED, PAGE);
        service.listJobs(null, PAGE);

        verify(jobRepository).findByStatusAndCreatedBy(BulkJobStatus.QUEUED, userId, PAGE);
        verify(jobRepository).findByCreatedBy(userId, PAGE);
        verify(jobRepository, org.mockito.Mockito.never()).findAll(any(org.springframework.data.domain.Pageable.class));
    }

    @Test
    void nonAdminWithoutAResolvableUserSeesNothing() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("someone", "x", "ROLE_CONTACT_CENTER"));

        assertThat(service.listJobs(BulkJobStatus.FAILED, PAGE).getContent()).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(jobRepository);
    }

    @Test
    void letsAdminReadAnyJob() {
        UUID jobId = UUID.randomUUID();
        VisitorBulkJob job = new VisitorBulkJob();
        job.setStatus(BulkJobStatus.RUNNING);
        job.setCreatedBy(UUID.randomUUID());
        when(jobRepository.findById(jobId)).thenReturn(Optional.of(job));
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("admin", "x", "ROLE_ADMIN"));

        assertThat(service.getJob(jobId).status()).isEqualTo(BulkJobStatus.RUNNING);
    }
}
