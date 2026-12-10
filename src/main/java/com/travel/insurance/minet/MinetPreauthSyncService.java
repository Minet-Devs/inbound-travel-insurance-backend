package com.travel.insurance.minet;

import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.config.MinetProperties;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.icd11.dto.Icd11CodeResponse;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.preauthorization.Preauthorization;
import com.travel.insurance.preauthorization.PreauthorizationService;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.serviceprovider.dto.ServiceProviderResponse;
import com.travel.insurance.user.UserService;
import com.travel.insurance.user.dto.UserResponse;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Sends pre-authorizations raised here to Minet, one full state per recorded change. A failed send is tried
 * again with a growing wait (1 minute doubling up to 1 hour); a newer change is sent as soon as it is recorded.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MinetPreauthSyncService {

    static final long MAX_BACKOFF_MINUTES = 60;
    private static final int MAX_ERROR_LENGTH = 2000;

    private final MinetPreauthSyncRepository repository;
    private final PreauthorizationService preauthorizationService;
    private final VisitorService visitorService;
    private final ServiceProviderService serviceProviderService;
    private final BenefitService benefitService;
    private final InsurerService insurerService;
    private final Icd11CodeService icd11CodeService;
    private final UserService userService;
    private final MinetClient minetClient;
    private final MinetProperties properties;

    public boolean enabled() {
        return properties.getPreauthsUrl() != null && !properties.getPreauthsUrl().isBlank();
    }

    public List<MinetPreauthSync> due(int limit) {
        return repository.findDue(Instant.now(), PageRequest.of(0, limit));
    }

    /** Sends the current state for the change this row has recorded. Never throws. */
    public void send(MinetPreauthSync sync) {
        UUID id = sync.getPreauthId();
        long version = sync.getChangeVersion();
        Preauthorization preauthorization;
        try {
            preauthorization = preauthorizationService.getEntityById(id);
        } catch (ResourceNotFoundException e) {
            repository.settle(id, "Pre-authorization no longer exists", Instant.now());
            return;
        }
        if (preauthorization.getSource() == RecordSource.MINET) {
            repository.settle(id, "Created in Minet; not sent back", Instant.now());
            return;
        }
        try {
            minetClient.sendPreauth(toExport(preauthorization, version));
            repository.markSent(id, version, Instant.now());
        } catch (RuntimeException e) {
            Instant now = Instant.now();
            Instant next = now.plus(Duration.ofMinutes(backoffMinutes(sync.getAttempts() + 1)));
            log.warn("Pre-authorization {} (change {}) could not be sent to Minet; next try at {}: {}",
                    id, version, next, e.getMessage());
            repository.markFailed(id, version, next, truncate(e.getMessage()), now);
        }
    }

    MinetPreauthExport toExport(Preauthorization p, long version) {
        Visitor visitor = p.getVisitorId() != null ? optional(() -> visitorService.getEntityById(p.getVisitorId())) : null;
        ServiceProviderResponse provider = p.getServiceProviderId() != null
                ? optional(() -> serviceProviderService.getById(p.getServiceProviderId())) : null;
        Icd11CodeResponse diagnosis = p.getIcd11CodeId() != null
                ? optional(() -> icd11CodeService.getById(p.getIcd11CodeId())) : null;
        Instant changedAt = p.getUpdatedDate() != null ? p.getUpdatedDate() : p.getCreatedDate();
        return new MinetPreauthExport(
                p.getId() + ":" + version,
                p.getId().toString(),
                p.getStatus() != null ? p.getStatus().name() : null,
                p.getVisitType() != null ? p.getVisitType().name() : null,
                p.getRequestedAmount(),
                p.getApprovedAmount(),
                p.getExchangeRate(),
                p.getApprovedAmountInDollars(),
                text(p.getTreatmentDate()),
                text(p.getDischargeDate()),
                p.getServiceDescription(),
                p.getDecisionReason(),
                userName(p.getDecidedBy()),
                text(p.getDecidedAt()),
                userName(p.getCreatedBy()),
                text(p.getCreatedDate()),
                text(changedAt),
                visitor != null ? new MinetPreauthExport.Member(visitor.getPassportNumber(), visitor.getFullName()) : null,
                provider != null ? new MinetPreauthExport.Provider(provider.minetServiceProviderId(), provider.name()) : null,
                p.getBenefitId() != null ? optional(() -> benefitService.getById(p.getBenefitId()).benefitName()) : null,
                p.getInsurerId() != null ? optional(() -> insurerService.getById(p.getInsurerId()).name()) : null,
                diagnosis != null ? diagnosis.code() : null,
                diagnosis != null ? diagnosis.title() : null,
                properties.getInboundSchemeId());
    }

    static long backoffMinutes(int attempts) {
        int shift = Math.max(0, Math.min(attempts - 1, 6));
        return Math.min(1L << shift, MAX_BACKOFF_MINUTES);
    }

    private String userName(UUID userId) {
        if (userId == null) {
            return null;
        }
        UserResponse user = optional(() -> userService.getById(userId));
        if (user == null) {
            return null;
        }
        String name = Stream.of(user.firstName(), user.lastName())
                .filter(part -> part != null && !part.isBlank())
                .collect(Collectors.joining(" "));
        return name.isBlank() ? user.email() : name;
    }

    /** A detail that cannot be looked up is left out rather than holding back the whole pre-authorization. */
    private static <T> T optional(Supplier<T> lookup) {
        try {
            return lookup.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String text(Object value) {
        return value != null ? value.toString() : null;
    }

    private static String truncate(String message) {
        if (message == null) {
            return "Unknown error";
        }
        return message.length() > MAX_ERROR_LENGTH ? message.substring(0, MAX_ERROR_LENGTH) : message;
    }
}
