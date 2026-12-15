package com.travel.insurance.minet;

import com.travel.insurance.claim.ClaimService;
import com.travel.insurance.claim.MinetClaimImport;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.MinetImportResult;
import com.travel.insurance.common.domain.VisitType;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.minet.MinetInboundRecordRequests.Diagnosis;
import com.travel.insurance.minet.MinetInboundRecordRequests.ImportResponse;
import com.travel.insurance.minet.MinetInboundRecordRequests.LineItem;
import com.travel.insurance.minet.MinetInboundRecordRequests.Member;
import com.travel.insurance.minet.MinetInboundRecordRequests.PreauthStatusUpdate;
import com.travel.insurance.minet.MinetInboundRecordRequests.PreauthStatusUpdateResponse;
import com.travel.insurance.minet.MinetInboundRecordRequests.Provider;
import com.travel.insurance.preauthorization.MinetPreauthImport;
import com.travel.insurance.preauthorization.PreauthorizationService;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.serviceprovider.dto.ServiceProviderResponse;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitorbenefit.VisitorBenefitService;
import com.travel.insurance.visitorbenefit.dto.VisitorBenefitResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class MinetInboundRecordServiceImpl implements MinetInboundRecordService {

    private final ClaimService claimService;
    private final PreauthorizationService preauthorizationService;
    private final VisitorService visitorService;
    private final VisitorBenefitService visitorBenefitService;
    private final ServiceProviderService serviceProviderService;
    private final Icd11CodeService icd11CodeService;

    @Override
    public ImportResponse importClaim(MinetInboundRecordRequests.Claim request) {
        MinetCaptureType type = captureType(request.type());
        UUID visitorId = resolveVisitor(request.member());
        UUID providerId = resolveProvider(request.provider());
        UUID benefitId = resolveBenefit(visitorId, request.benefitName());
        Diagnoses diagnoses = resolveDiagnoses(request.diagnoses());

        List<MinetClaimImport.Invoice> invoices = Optional.ofNullable(request.invoices()).orElse(List.of())
                .stream()
                .filter(Objects::nonNull)
                .map(invoice -> new MinetClaimImport.Invoice(invoice.invoiceNumber(), invoice.issueDate(),
                        invoice.totalAmount(), claimItems(invoice.items())))
                .toList();
        MinetClaimImport source = new MinetClaimImport(
                request.minetClaimId().trim(),
                request.claimNumber(),
                type,
                request.status(),
                visitorId,
                benefitId,
                providerId,
                resolvePreauthorization(request.inboundPreauthReference()),
                diagnoses.ids(),
                withUnmatchedDiagnoses(request.description(), diagnoses.unmatched()),
                visitType(request.visitType()),
                request.currency(),
                request.claimedAmount(),
                request.approvedAmount(),
                invoices);
        MinetImportResult result = claimService.importFromMinet(source);
        log.info("Minet {} claim {} ({}) -> claim {} ({})", type, request.claimNumber(), request.minetClaimId(),
                result.id(), result.created() ? "created" : "already imported");
        return new ImportResponse(result.id(), result.created());
    }

    @Override
    public ImportResponse importPreauth(MinetInboundRecordRequests.Preauth request) {
        MinetCaptureType type = captureType(request.type());
        UUID visitorId = resolveVisitor(request.member());
        UUID providerId = resolveProvider(request.provider());
        UUID benefitId = resolveBenefit(visitorId, request.benefitName());
        Diagnoses diagnoses = resolveDiagnoses(request.diagnoses());

        List<MinetPreauthImport.Item> items = Optional.ofNullable(request.items()).orElse(List.of()).stream()
                .filter(Objects::nonNull)
                .map(item -> new MinetPreauthImport.Item(item.description(), item.quantity(), item.unitPrice(),
                        item.amount(), item.serviceDate()))
                .toList();
        MinetPreauthImport source = new MinetPreauthImport(
                request.minetPreauthId().trim(),
                request.preauthNumber(),
                type,
                request.status(),
                visitorId,
                benefitId,
                providerId,
                diagnoses.ids().stream().findFirst().orElse(null),
                withUnmatchedDiagnoses(request.description(), diagnoses.unmatched()),
                visitType(request.visitType()),
                request.treatmentDate(),
                request.dischargeDate(),
                request.requestedAmount(),
                request.approvedAmount(),
                items);
        MinetImportResult result = preauthorizationService.importFromMinet(source);
        log.info("Minet {} pre-authorization {} ({}) -> pre-authorization {} ({})", type, request.preauthNumber(),
                request.minetPreauthId(), result.id(), result.created() ? "created" : "already imported");
        return new ImportResponse(result.id(), result.created());
    }

    @Override
    public PreauthStatusUpdateResponse applyPreauthStatus(PreauthStatusUpdate request) {
        UUID id = parseReference(request.inboundPreauthReference(), "inboundPreauthReference");
        boolean applied = preauthorizationService.applyMinetStatusUpdate(id, request.eventId(), request.status(),
                request.approvedAmount(), request.changedAt(), request.comments());
        return new PreauthStatusUpdateResponse(id, applied);
    }

    private static MinetCaptureType captureType(String value) {
        return MinetCaptureType.parse(value).orElseThrow(() ->
                new IllegalArgumentException("type must be DC or PROXY, was: " + value));
    }

    /**
     * By passport; else by the Minet membership number, which is the passport for visitors we sent to Minet
     * (the visitor sync uses the passport as Minet's member number).
     */
    private UUID resolveVisitor(Member member) {
        return visitorService.findIdByPassportNumber(member.passportNumber())
                .or(() -> visitorService.findIdByPassportNumber(member.membershipNumber()))
                .orElseThrow(() ->
                new MinetMatchException("No visitor has passport " + mask(member.passportNumber())
                        + (member.membershipNumber() != null ? " (Minet member " + member.membershipNumber() + ")" : "")));
    }

    /**
     * The provider mapped to the Minet provider id. When several branches share the id, the one whose name
     * matches the Minet branch (else provider) name; when that does not single one out, the first by name.
     */
    private UUID resolveProvider(Provider provider) {
        List<ServiceProviderResponse> candidates =
                serviceProviderService.findByMinetServiceProviderId(provider.minetServiceProviderId());
        if (candidates.isEmpty()) {
            throw new MinetMatchException("No service provider is mapped to Minet provider "
                    + provider.minetServiceProviderId() + nameSuffix(provider.name()));
        }
        if (candidates.size() == 1) {
            return candidates.get(0).id();
        }
        for (String name : new String[]{provider.branchName(), provider.name()}) {
            String key = normalise(name);
            if (key.isEmpty()) {
                continue;
            }
            List<ServiceProviderResponse> named = candidates.stream()
                    .filter(candidate -> normalise(candidate.name()).equals(key))
                    .toList();
            if (named.size() == 1) {
                return named.get(0).id();
            }
        }
        // Still ambiguous: take the first in a stable order (name, then id) so the claim/pre-auth is imported
        // with its Minet reference rather than rejected.
        ServiceProviderResponse chosen = candidates.stream()
                .min(Comparator.comparing((ServiceProviderResponse c) -> normalise(c.name()))
                        .thenComparing(c -> String.valueOf(c.id())))
                .orElseThrow();
        log.warn("{} service providers share Minet provider {} and none is named {}; using {} ({})",
                candidates.size(), provider.minetServiceProviderId(),
                Optional.ofNullable(provider.branchName()).orElse(provider.name()), chosen.name(), chosen.id());
        return chosen.id();
    }

    /** The visitor's benefit with the same name; the visitor's only benefit when the name matches none. */
    private UUID resolveBenefit(UUID visitorId, String benefitName) {
        List<VisitorBenefitResponse> benefits = visitorBenefitService.listAllByVisitor(visitorId);
        if (benefits.isEmpty()) {
            throw new MinetMatchException("The visitor has no benefits");
        }
        String key = normalise(benefitName);
        if (!key.isEmpty()) {
            List<VisitorBenefitResponse> named = benefits.stream()
                    .filter(benefit -> normalise(benefit.benefitName()).equals(key))
                    .toList();
            if (!named.isEmpty()) {
                return named.get(0).benefitId();
            }
        }
        Set<UUID> distinct = benefits.stream().map(VisitorBenefitResponse::benefitId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (distinct.size() == 1) {
            return distinct.iterator().next();
        }
        throw new MinetMatchException("The visitor has no benefit named " + benefitName + "; their benefits are "
                + benefits.stream().map(VisitorBenefitResponse::benefitName).distinct()
                .collect(Collectors.joining(", ")));
    }

    /** Diagnoses whose code is one of our ICD-11 codes; the others are kept as text on the record. */
    private Diagnoses resolveDiagnoses(List<Diagnosis> diagnoses) {
        Set<UUID> ids = new LinkedHashSet<>();
        List<String> unmatched = new ArrayList<>();
        for (Diagnosis diagnosis : Optional.ofNullable(diagnoses).orElse(List.of())) {
            if (diagnosis == null) {
                continue;
            }
            Optional<UUID> id = icd11CodeService.findIdByCode(diagnosis.code());
            if (id.isPresent()) {
                ids.add(id.get());
            } else if (diagnosis.code() != null || diagnosis.name() != null) {
                unmatched.add(String.join(" ", Optional.ofNullable(diagnosis.code()).orElse(""),
                        Optional.ofNullable(diagnosis.name()).orElse("")).trim());
            }
        }
        return new Diagnoses(ids, unmatched);
    }

    private UUID resolvePreauthorization(String reference) {
        if (reference == null || reference.isBlank()) {
            return null;
        }
        UUID id = parseReference(reference, "inboundPreauthReference");
        if (!preauthorizationService.exists(id)) {
            log.warn("Minet claim refers to unknown pre-authorization {}; importing it without the link", id);
            return null;
        }
        return id;
    }

    private static List<MinetClaimImport.Item> claimItems(List<LineItem> items) {
        return Optional.ofNullable(items).orElse(List.of()).stream()
                .filter(Objects::nonNull)
                .map(item -> new MinetClaimImport.Item(item.description(), item.quantity(), item.unitPrice(),
                        item.amount(), item.serviceDate()))
                .toList();
    }

    private static String withUnmatchedDiagnoses(String description, List<String> unmatched) {
        if (unmatched.isEmpty()) {
            return description;
        }
        String diagnoses = "Diagnoses from Minet: " + String.join("; ", unmatched);
        return description == null || description.isBlank() ? diagnoses : description.trim() + "\n" + diagnoses;
    }

    /** Minet sends e.g. {@code INPATIENT}, {@code Outpatient} or {@code IN_PATIENT}; null when unknown. */
    static VisitType visitType(String value) {
        String key = value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        if (key.startsWith("IN")) {
            return VisitType.INPATIENT;
        }
        if (key.startsWith("OUT")) {
            return VisitType.OUTPATIENT;
        }
        return null;
    }

    private static UUID parseReference(String reference, String field) {
        if (reference == null || reference.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        try {
            return UUID.fromString(reference.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(field + " is not a valid id: " + reference);
        }
    }

    private static String normalise(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String nameSuffix(String name) {
        return name == null || name.isBlank() ? "" : " (" + name + ")";
    }

    /** Passport numbers are personal data: only the last 4 characters go into errors and logs. */
    static String mask(String passportNumber) {
        String value = passportNumber == null ? "" : passportNumber.trim();
        return value.length() <= 4 ? "****" : "****" + value.substring(value.length() - 4);
    }

    private record Diagnoses(Set<UUID> ids, List<String> unmatched) {
    }
}
