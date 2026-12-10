package com.travel.insurance.minet;

import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
@RequiredArgsConstructor
public class MinetVisitorSyncServiceImpl implements MinetVisitorSyncService {

    private final VisitorService visitorService;
    private final MinetClient minetClient;

    /** Minet takes one visitor per request, so the batch is sent over a few concurrent connections. */
    @Value("${app.minet.sync-concurrency:4}")
    private int concurrency = 4;

    @Override
    public int syncVisitors(java.util.Collection<java.util.UUID> visitorIds) {
        if (visitorIds.isEmpty()) {
            return 0;
        }
        String token = minetClient.fetchToken();
        java.util.Set<java.util.UUID> found = new java.util.HashSet<>();
        List<Visitor> visitors = visitorService.getEntitiesByIds(visitorIds);
        List<java.util.UUID> sent = new java.util.concurrent.CopyOnWriteArrayList<>();
        Semaphore permits = new Semaphore(Math.max(1, concurrency));
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Visitor visitor : visitors) {
                found.add(visitor.getId());
                if (visitor.getCertificateSerialNumber() == null) {
                    log.warn("Visitor {} has no certificate serial number yet; not sending to Minet", visitor.getId());
                    continue;
                }
                permits.acquireUninterruptibly();
                pool.submit(() -> {
                    try {
                        minetClient.sendVisitor(MinetVisitorSyncListener.toRequest(visitor), token);
                        sent.add(visitor.getId());
                    } catch (Exception ex) {
                        log.error("Failed to send visitor {} to Minet: {}", visitor.getId(), ex.getMessage());
                    } finally {
                        permits.release();
                    }
                });
            }
        }
        visitorIds.stream().filter(id -> !found.contains(id))
                .forEach(id -> log.error("Failed to send visitor {} to Minet: visitor not found", id));
        try {
            visitorService.markAllSentToMinet(sent);
        } catch (RuntimeException ex) {
            log.error("Minet accepted {} visitors but marking them sent failed: {}", sent.size(), ex.getMessage());
        }
        return sent.size();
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

    private static MinetVisitorRequest toMember(VisitorResponse v) {
        return MinetVisitorRequest.of(v.passportNumber(), v.fullName(), v.gender(), v.dateOfBirth(),
                v.dateIn(), v.email(), v.phoneNumber(), v.nationality());
    }
}
