package com.travel.insurance.minet;

import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.visitor.Gender;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.VisitorStatus;
import com.travel.insurance.visitor.dto.VisitorResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MinetVisitorSyncServiceImplTest {

    @Mock
    private VisitorService visitorService;

    @Mock
    private MinetClient minetClient;

    @InjectMocks
    private MinetVisitorSyncServiceImpl service;

    private final UUID visitorId = UUID.randomUUID();

    private Visitor visitor(String serial, boolean alreadySent) {
        Visitor visitor = new Visitor();
        visitor.setId(visitorId);
        visitor.setFullName("GARIMA THAPLIYAL");
        visitor.setCertificateSerialNumber(serial);
        visitor.setPassportNumber("A1234567");
        visitor.setGender(Gender.FEMALE);
        visitor.setDateOfBirth(LocalDate.of(1994, 7, 1));
        visitor.setDateIn(LocalDate.of(2026, 11, 6));
        visitor.setNationality("IND");
        visitor.setSentToMinet(alreadySent);
        return visitor;
    }

    @Test
    void syncVisitorsUsesOneTokenAndSkipsFailuresWithoutStoppingTheBatch() {
        UUID noSerial = UUID.randomUUID();
        UUID rejected = UUID.randomUUID();
        when(minetClient.fetchToken()).thenReturn("tok");
        Visitor good = visitor("SP1", false);
        Visitor withoutSerial = visitor(null, false);
        withoutSerial.setId(noSerial);
        Visitor rejectedVisitor = visitor("SP2", false);
        rejectedVisitor.setId(rejected);
        rejectedVisitor.setPassportNumber("REJECTED");
        when(visitorService.getEntitiesByIds(java.util.List.of(noSerial, rejected, visitorId)))
                .thenReturn(java.util.List.of(withoutSerial, rejectedVisitor, good));
        // lenient: visitors are sent concurrently, and strict stubs would throw PotentialStubbingProblem
        // for the good visitor's call (different args) and make the service count it as failed.
        org.mockito.Mockito.lenient().doThrow(new MinetClientException("rejected")).when(minetClient)
                .sendVisitor(MinetVisitorSyncListener.toRequest(rejectedVisitor), "tok");

        int sent = service.syncVisitors(java.util.List.of(noSerial, rejected, visitorId));

        assertThat(sent).isEqualTo(1);
        verify(minetClient, org.mockito.Mockito.times(1)).fetchToken();
        verify(visitorService).markAllSentToMinet(java.util.List.of(visitorId));
        verify(visitorService, never()).markSentToMinet(any());
    }

    @Test
    void syncVisitorsSendsEveryVisitorAndMarksThemAllInOneCall() {
        int n = 25;
        java.util.List<UUID> ids = new java.util.ArrayList<>();
        java.util.List<Visitor> visitors = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) {
            Visitor v = visitor("SP" + i, false);
            v.setId(UUID.randomUUID());
            v.setPassportNumber("P" + i);
            ids.add(v.getId());
            visitors.add(v);
        }
        when(minetClient.fetchToken()).thenReturn("tok");
        when(visitorService.getEntitiesByIds(ids)).thenReturn(visitors);

        int sent = service.syncVisitors(ids);

        assertThat(sent).isEqualTo(n);
        verify(minetClient, org.mockito.Mockito.times(n)).sendVisitor(any(), org.mockito.ArgumentMatchers.eq("tok"));
        org.mockito.ArgumentCaptor<java.util.Collection<UUID>> marked = org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        verify(visitorService).markAllSentToMinet(marked.capture());
        assertThat(marked.getValue()).containsExactlyInAnyOrderElementsOf(ids);
    }

    @Test
    void syncVisitorsStillReportsTheSendsWhenMarkingThemFails() {
        when(minetClient.fetchToken()).thenReturn("tok");
        when(visitorService.getEntitiesByIds(java.util.List.of(visitorId)))
                .thenReturn(java.util.List.of(visitor("SP1", false)));
        doThrow(new IllegalStateException("db down")).when(visitorService).markAllSentToMinet(any());

        assertThat(service.syncVisitors(java.util.List.of(visitorId))).isEqualTo(1);
    }

    @Test
    void syncVisitorsDoesNothingForAnEmptyBatch() {
        assertThat(service.syncVisitors(java.util.List.of())).isZero();

        verify(minetClient, never()).fetchToken();
    }

    @Test
    void sendsVisitorThenMarksItSent() {
        when(visitorService.getEntityByPassportNumber("A1234567")).thenReturn(visitor("SP1", false));

        MinetSyncResponse response = service.syncByPassportNumber("A1234567");

        verify(minetClient).sendVisitor(MinetVisitorSyncListener.toRequest(visitor("SP1", false)));
        verify(visitorService).markSentToMinet(visitorId);
        assertThat(response).isEqualTo(new MinetSyncResponse(visitorId, true));
    }

    @Test
    void sendsAgainWhenAlreadySent() {
        when(visitorService.getEntityByPassportNumber("A1234567")).thenReturn(visitor("SP1", true));

        MinetSyncResponse response = service.syncByPassportNumber("A1234567");

        verify(minetClient).sendVisitor(any());
        verify(visitorService).markSentToMinet(visitorId);
        assertThat(response.sentToMinet()).isTrue();
    }

    @Test
    void unknownPassportPropagatesNotFound() {
        when(visitorService.getEntityByPassportNumber("X")).thenThrow(new ResourceNotFoundException("Visitor", "X"));

        assertThatThrownBy(() -> service.syncByPassportNumber("X")).isInstanceOf(ResourceNotFoundException.class);
        verify(minetClient, never()).sendVisitor(any());
    }

    @Test
    void visitorWithoutCertificateSerialIsRejected() {
        when(visitorService.getEntityByPassportNumber("A1234567")).thenReturn(visitor(null, false));

        assertThatThrownBy(() -> service.syncByPassportNumber("A1234567"))
                .isInstanceOf(IllegalStateException.class);
        verify(minetClient, never()).sendVisitor(any());
        verify(visitorService, never()).markSentToMinet(any());
    }

    @Test
    void minetFailureLeavesFlagUntouched() {
        when(visitorService.getEntityByPassportNumber("A1234567")).thenReturn(visitor("SP1", false));
        doThrow(new MinetClientException("boom")).when(minetClient).sendVisitor(any());

        assertThatThrownBy(() -> service.syncByPassportNumber("A1234567"))
                .isInstanceOf(MinetClientException.class);
        verify(visitorService, never()).markSentToMinet(any());
    }

    @Test
    void getMemberByCertificateNumberReturnsMinetShape() {
        VisitorResponse v = new VisitorResponse(visitorId, UUID.randomUUID(), UUID.randomUUID(),
                "Anna Maria Louise Smith", "A1234567", LocalDate.of(1994, 7, 1), 32, Gender.FEMALE, "IND",
                null, "a@example.com", "+254700000000", LocalDate.of(2026, 11, 6), null, null, null, null,
                null, null, VisitorStatus.ACTIVE, null, null, null, null, null, null, null, null, "SP1",
                Instant.now(), Instant.now());
        when(visitorService.getByCertificateSerialNumber("SP1")).thenReturn(v);

        MinetVisitorRequest member = service.getMemberByCertificateNumber("SP1");

        assertThat(member).isEqualTo(new MinetVisitorRequest("A1234567", "Anna", "Smith", "Maria Louise",
                "FEMALE", LocalDate.of(1994, 7, 1), LocalDate.of(2026, 11, 6), "a@example.com",
                "+254700000000", "IND"));
    }

    @Test
    void getMemberByCertificateNumberPropagatesNotFound() {
        when(visitorService.getByCertificateSerialNumber("NOPE"))
                .thenThrow(new ResourceNotFoundException("Visitor", "NOPE"));

        assertThatThrownBy(() -> service.getMemberByCertificateNumber("NOPE"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void listUnsentMembersMapsToMinetShape() {
        VisitorResponse v = new VisitorResponse(visitorId, null, null, "Anna Smith", "A1", null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, Instant.now(), Instant.now());
        when(visitorService.listNotSentToMinet(1000)).thenReturn(java.util.List.of(v));

        assertThat(service.listUnsentMembers(1000))
                .extracting(MinetVisitorRequest::memberNumber).containsExactly("A1");
        verify(visitorService, never()).markSentToMinet(any());
    }

    @Test
    void listUnsentMembersRejectsLimitBelowOne() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.listUnsentMembers(0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
