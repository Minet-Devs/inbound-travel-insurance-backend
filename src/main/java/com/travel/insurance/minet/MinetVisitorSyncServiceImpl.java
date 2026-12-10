package com.travel.insurance.minet;

import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.VisitorStatus;
import com.travel.insurance.visitor.dto.VisitorResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class MinetVisitorSyncServiceImpl implements MinetVisitorSyncService {

    private final VisitorService visitorService;
    private final MinetClient minetClient;

    @Override
    public int syncVisitors(java.util.Collection<java.util.UUID> visitorIds) {
        if (visitorIds.isEmpty()) {
            return 0;
        }
        String token = minetClient.fetchToken();
        int sent = 0;
        for (java.util.UUID id : visitorIds) {
            try {
                Visitor visitor = visitorService.getEntityById(id);
                if (visitor.getCertificateSerialNumber() == null) {
                    log.warn("Visitor {} has no certificate serial number yet; not sending to Minet", id);
                    continue;
                }
                minetClient.sendVisitor(MinetVisitorSyncListener.toRequest(visitor), token);
                visitorService.markSentToMinet(id);
                sent++;
            } catch (Exception ex) {
                log.error("Failed to send visitor {} to Minet: {}", id, ex.getMessage());
            }
        }
        return sent;
    }

    @Override
    public MinetSyncResponse syncByPassportNumber(String passportNumber) {
        Visitor visitor = visitorService.getEntityByPassportNumber(passportNumber);
        if (visitor.getCertificateSerialNumber() == null) {
            throw new IllegalStateException("Visitor has no certificate serial number yet; cannot send to Minet");
        }
        minetClient.sendVisitor(MinetVisitorSyncListener.toRequest(visitor));
        visitorService.markSentToMinet(visitor.getId());
        return new MinetSyncResponse(visitor.getId(), true);
    }

    @Override
    public List<MinetVisitorRequest> listUnsentMembers(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        return visitorService.listNotSentToMinet(limit).stream()
                .map(MinetVisitorSyncServiceImpl::toMember)
                .toList();
    }

    @Override
    public MinetVisitorRequest getMemberByCertificateNumber(String certificateNumber) {
        return toMember(visitorService.getByCertificateSerialNumber(certificateNumber));
    }

    @Override
    public List<MinetVisitorRequest> listForExport(UUID insurerId, VisitorStatus status,
                                                   LocalDate dateFrom, LocalDate dateTo) {
        return visitorService.listForExport(insurerId, status, dateFrom, dateTo).stream()
                .map(MinetVisitorSyncServiceImpl::toMember)
                .toList();
    }

    private static MinetVisitorRequest toMember(VisitorResponse v) {
        return MinetVisitorRequest.of(v.passportNumber(), v.fullName(), v.gender(), v.dateOfBirth(),
                v.dateIn(), v.email(), v.phoneNumber(), v.nationality());
    }
}
