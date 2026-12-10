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
import java.util.List;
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
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor("SP1", false));
        Visitor withoutSerial = visitor(null, false);
        when(visitorService.getEntityById(noSerial)).thenReturn(withoutSerial);
        Visitor rejectedVisitor = visitor("SP2", false);
        rejectedVisitor.setPassportNumber("REJECTED");
        when(visitorService.getEntityById(rejected)).thenReturn(rejectedVisitor);
        doThrow(new MinetClientException("rejected")).when(minetClient)
                .sendVisitor(MinetVisitorSyncListener.toRequest(rejectedVisitor), "tok");

        int sent = service.syncVisitors(java.util.List.of(noSerial, rejected, visitorId));

        assertThat(sent).isEqualTo(1);
        verify(minetClient, org.mockito.Mockito.times(1)).fetchToken();
        verify(visitorService).markSentToMinet(visitorId);
        verify(visitorService, never()).markSentToMinet(noSerial);
        verify(visitorService, never()).markSentToMinet(rejected);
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
    void listForExportMapsVisitorsToMinetShapePassingFiltersThrough() {
        UUID insurerId = UUID.randomUUID();
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate to = LocalDate.of(2026, 11, 30);
        VisitorResponse v = new VisitorResponse(visitorId, UUID.randomUUID(), insurerId,
                "Anna Maria Louise Smith", "A1234567", LocalDate.of(1994, 7, 1), 32, Gender.FEMALE, "IND",
                null, "a@example.com", "+254700000000", LocalDate.of(2026, 11, 6), null, null, null, null,
                null, null, VisitorStatus.ACTIVE, null, null, null, null, null, null, null, null, "SP1",
                Instant.now(), Instant.now());
        when(visitorService.listForExport(insurerId, VisitorStatus.ACTIVE, from, to)).thenReturn(List.of(v));

        List<MinetVisitorRequest> rows = service.listForExport(insurerId, VisitorStatus.ACTIVE, from, to);

        assertThat(rows).containsExactly(new MinetVisitorRequest("A1234567", "Anna", "Smith", "Maria Louise",
                "FEMALE", LocalDate.of(1994, 7, 1), LocalDate.of(2026, 11, 6), "a@example.com",
                "+254700000000", "IND"));
    }

    @Test
    void listForExportToleratesMissingNameAndGender() {
        VisitorResponse v = new VisitorResponse(visitorId, null, null, null, "A1", null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, Instant.now(), Instant.now());
        when(visitorService.listForExport(null, null, null, null)).thenReturn(List.of(v));

        List<MinetVisitorRequest> rows = service.listForExport(null, null, null, null);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).memberNumber()).isEqualTo("A1");
        assertThat(rows.get(0).gender()).isNull();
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
                .thenThrow(new com.travel.insurance.common.exception.ResourceNotFoundException("Visitor", "NOPE"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.getMemberByCertificateNumber("NOPE"))
                .isInstanceOf(com.travel.insurance.common.exception.ResourceNotFoundException.class);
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
