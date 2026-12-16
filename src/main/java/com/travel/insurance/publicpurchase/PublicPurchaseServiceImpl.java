package com.travel.insurance.publicpurchase;

import com.travel.insurance.cellulant.CellulantClientException;
import com.travel.insurance.cellulant.CellulantCheckoutService;
import com.travel.insurance.cellulant.CellulantCheckoutServiceImpl;
import com.travel.insurance.cellulant.dto.CellulantPaymentStatus;
import com.travel.insurance.cellulant.dto.CheckoutLinkRequest;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.config.CellulantProperties;
import com.travel.insurance.config.PublicPurchaseProperties;
import com.travel.insurance.document.DocumentService;
import com.travel.insurance.document.DocumentType;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackAck;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackPayload;
import com.travel.insurance.publicpurchase.dto.EtaCheckRequest;
import com.travel.insurance.publicpurchase.dto.EtaCheckResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStartResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStatusResponse;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationRequest;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationResponse;
import com.travel.insurance.visitor.Gender;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.insurer.dto.InsurerResponse;
import com.travel.insurance.policy.PolicyService;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.VisitorStatus;
import com.travel.insurance.visitor.dto.PublicPurchaseDetails;
import com.travel.insurance.visitor.dto.VisitorRequest;
import com.travel.insurance.visitor.dto.VisitorResponse;
import com.travel.insurance.visitor.dto.VisitorStatusUpdate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class PublicPurchaseServiceImpl implements PublicPurchaseService {

    private static final Set<String> REASONS_FOR_TRAVEL =
            Set.of("TOURISM", "BUSINESS", "FAMILY", "CONFERENCE", "STUDY", "OTHER");
    private static final Pattern PASSPORT_NUMBER = Pattern.compile("^[A-Z0-9]{6,12}$");
    private static final Pattern E164 = Pattern.compile("^\\+[1-9]\\d{6,14}$");
    private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
    private static final LocalDate EARLIEST_BIRTH_DATE = LocalDate.of(1900, 1, 1);
    private static final int MINOR_AGE_LIMIT = 18;
    private static final int EXPIRY_BATCH_SIZE = 100;
    /** Tingg request status codes that end a payment without success. */
    private static final Set<Integer> FAILED_STATUS_CODES = Set.of(99, 101, 102, 129, 179, 180);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PublicPurchaseProperties properties;
    private final CellulantProperties cellulantProperties;
    private final PurchaseApplicationRepository applicationRepository;
    private final PurchasePaymentAttemptRepository attemptRepository;
    private final VisitorService visitorService;
    private final PolicyService policyService;
    private final InsurerService insurerService;
    private final DocumentService documentService;
    private final CellulantCheckoutService cellulantCheckoutService;
    private final EtaVerificationClient etaVerificationClient;
    private final MrzVerifier mrzVerifier;
    private final UploadedFileValidator fileValidator;
    private final TransactionTemplate transactionTemplate;

    @Override
    public EtaCheckResponse checkEta(EtaCheckRequest request) {
        String nationality = normalizeNationality(request.nationality());
        if (InboundExemptions.COVER_EXEMPT_NATIONALITIES.contains(nationality)) {
            return new EtaCheckResponse(EtaStatus.PAID, null);
        }
        EtaVerificationClient.EtaResult result = verifyEta(normalizePassport(request.passportNumber()), nationality);
        return result.paid()
                ? new EtaCheckResponse(EtaStatus.PAID, result.etaReference())
                : new EtaCheckResponse(EtaStatus.NOT_FOUND, null);
    }

    @Override
    @Transactional
    public PurchaseApplicationResponse createApplication(PurchaseApplicationRequest request,
                                                         MultipartFile passportBioPage, MultipartFile facePhoto) {
        List<PolicyCandidate> candidates = policyCandidates();
        if (candidates.isEmpty()) {
            throw new IllegalStateException("Public purchase is not configured");
        }
        String passportNumber = normalizePassport(request.passportNumber());
        String nationality = normalizeNationality(request.nationality());
        validate(request, passportNumber, nationality);

        UploadedFileValidator.ValidatedFile bioPage = fileValidator.validate(passportBioPage, "Passport bio page",
                Set.of(UploadedFileValidator.JPEG, UploadedFileValidator.PNG, UploadedFileValidator.PDF));
        UploadedFileValidator.ValidatedFile face = fileValidator.validate(facePhoto, "Face photo",
                Set.of(UploadedFileValidator.JPEG, UploadedFileValidator.PNG));

        String etaReference = resolveEtaReference(request, passportNumber, nationality);

        boolean verified = Boolean.TRUE.equals(request.passportVerified());
        if (verified) {
            mrzVerifier.verify(request.passportMrz(), passportNumber, nationality, request.dateOfBirth(),
                    request.passportExpiryDate(), request.gender());
        }

        supersedeUnpaidApplicationFor(passportNumber);

        BigDecimal amount = premiumFor(request.dateOfBirth(), request.dateIn());
        VisitorRequest visitorRequest = new VisitorRequest(
                nextPolicyId(candidates), request.fullName().trim(), passportNumber, request.dateOfBirth(),
                request.gender(), nationality, request.address().trim(), request.email().trim(),
                request.phoneNumber(), request.dateIn(), request.dateOut(), request.maritalStatus(),
                request.reasonForTravel(), "pending-upload", blankToNull(request.underlyingConditions()),
                blankToNull(request.nextOfKinName()), blankToNull(request.nextOfKinPhone()), null, null,
                etaReference, null, null, null);
        VisitorResponse visitor = visitorService.createPendingForPublicPurchase(visitorRequest,
                new PublicPurchaseDetails(request.passportExpiryDate(), verified,
                        verified ? request.passportMrz().trim() : null, request.locale(),
                        request.travellerCategory()));

        String faceRef = storeFile(visitor.id(), DocumentType.FACE_PHOTO, "face-photo", face);
        String bioRef = storeFile(visitor.id(), DocumentType.PASSPORT_BIO_PAGE, "passport-bio-page", bioPage);
        visitorService.attachPublicPurchaseFiles(visitor.id(), faceRef, bioRef);

        PurchaseApplication application = new PurchaseApplication();
        application.setVisitorId(visitor.id());
        application.setReference(newReference());
        application.setAmount(amount);
        application.setCurrency(properties.getCurrency());
        application.setExpiresAt(Instant.now().plus(properties.getApplicationExpiry()));
        application = applicationRepository.save(application);
        log.info("Public purchase application created id={} reference={}", application.getId(), application.getReference());
        return new PurchaseApplicationResponse(application.getId(), application.getReference(),
                application.getStatus(), application.getAmount(), application.getCurrency());
    }

    @Override
    @Transactional
    public PaymentStartResponse startPayment(UUID applicationId) {
        PurchaseApplication application = getApplication(applicationId);
        requireOpen(application);
        VisitorResponse visitor = visitorService.getById(application.getVisitorId());

        PurchasePaymentAttempt attempt = new PurchasePaymentAttempt();
        attempt.setApplicationId(application.getId());
        attempt.setMerchantTransactionId(CellulantCheckoutServiceImpl.newMerchantTransactionId());
        String[] names = splitName(visitor.fullName());
        String resultBase = properties.getPublicBaseUrl().replaceAll("/+$", "") + "/api/v1/public/purchase/payment-result/";
        String successUrl = resultBase + "success";
        String failUrl = resultBase + "fail";
        String chargeCurrency = properties.getPaymentCurrency().toUpperCase(Locale.ROOT);
        BigDecimal rate = application.getCurrency().equalsIgnoreCase(chargeCurrency) ? BigDecimal.ONE
                : properties.getExchangeRate();
        if (rate == null || rate.signum() <= 0) {
            throw new IllegalStateException("Public purchase exchange rate is not configured");
        }
        BigDecimal chargeAmount = application.getAmount().multiply(rate).setScale(2, RoundingMode.HALF_UP);
        attempt.setAmount(chargeAmount);
        attempt.setCurrency(chargeCurrency);
        attempt.setExchangeRate(rate);
        var link = cellulantCheckoutService.createCheckoutLink(new CheckoutLinkRequest(
                chargeAmount, chargeCurrency, application.getReference(),
                paymentPhone(visitor), names[0], names[1], visitor.email(), successUrl, failUrl,
                "Inbound travel medical insurance " + application.getReference(),
                attempt.getMerchantTransactionId()));
        attempt.setCheckoutUrl(link.paymentUrl());
        attemptRepository.save(attempt);
        return new PaymentStartResponse(link.paymentUrl(), chargeAmount, chargeCurrency, rate);
    }

    @Override
    @Transactional(readOnly = true)
    public PaymentStatusResponse getPaymentStatus(UUID applicationId) {
        PurchaseApplication application = getApplication(applicationId);
        PaymentAttemptStatus status;
        if (application.getStatus() == PurchaseApplicationStatus.PAID) {
            status = PaymentAttemptStatus.PAID;
        } else if (application.getStatus() == PurchaseApplicationStatus.EXPIRED) {
            status = PaymentAttemptStatus.FAILED;
        } else {
            status = attemptRepository.findFirstByApplicationIdOrderByCreatedDateDesc(application.getId())
                    .map(PurchasePaymentAttempt::getStatus)
                    .filter(s -> s == PaymentAttemptStatus.FAILED)
                    .orElse(PaymentAttemptStatus.PENDING);
        }
        return new PaymentStatusResponse(status, application.getReference(), application.getAmount(),
                application.getCurrency(),
                status == PaymentAttemptStatus.PAID ? application.getPaymentReference() : null);
    }

    @Override
    @Transactional
    public CellulantCallbackAck handleCallback(String rawBody, CellulantCallbackPayload payload) {
        String merchantTransactionId = payload.merchantTransactionID();
        String checkoutRequestId = payload.checkoutRequestID();
        PurchasePaymentAttempt attempt = merchantTransactionId == null ? null
                : attemptRepository.findByMerchantTransactionId(merchantTransactionId).orElse(null);
        if (attempt == null) {
            log.warn("Cellulant callback for unknown transaction {}", merchantTransactionId);
            return CellulantCallbackAck.rejected(checkoutRequestId, merchantTransactionId, "Unknown transaction");
        }
        PurchaseApplication application = applicationRepository.findByIdForUpdate(attempt.getApplicationId())
                .orElseThrow(() -> new ResourceNotFoundException("Purchase application", attempt.getApplicationId()));
        if (attempt.getStatus() == PaymentAttemptStatus.PAID) {
            return CellulantCallbackAck.processed(checkoutRequestId, merchantTransactionId, application.getReference());
        }

        Integer statusCode = payload.requestStatusCode();
        BigDecimal requestAmount = payload.requestAmount();
        String requestCurrency = payload.requestCurrencyCode();
        String providerReference = checkoutRequestId;
        if (cellulantProperties.isVerifyCallbacks()) {
            try {
                CellulantPaymentStatus verified = cellulantCheckoutService.queryPaymentStatus(merchantTransactionId);
                statusCode = verified.requestStatusCode();
                requestAmount = verified.requestAmount();
                requestCurrency = verified.requestCurrencyCode();
                if (verified.paymentReference() != null) {
                    providerReference = verified.paymentReference();
                }
            } catch (CellulantClientException e) {
                log.error("Could not verify Cellulant payment {} with Tingg: {}", merchantTransactionId, e.getMessage());
                return CellulantCallbackAck.rejected(checkoutRequestId, merchantTransactionId,
                        "Payment could not be verified");
            }
        }
        attempt.setRawCallback(rawBody);

        boolean paid = statusCode != null && (statusCode == 178 || statusCode == 183);
        if (paid) {
            return completePayment(attempt, application, checkoutRequestId, requestAmount, requestCurrency,
                    providerReference);
        }
        if (statusCode != null && FAILED_STATUS_CODES.contains(statusCode)) {
            attempt.setStatus(PaymentAttemptStatus.FAILED);
            attemptRepository.save(attempt);
            log.info("Cellulant payment {} failed with status {}", merchantTransactionId, statusCode);
        }
        return CellulantCallbackAck.processed(checkoutRequestId, merchantTransactionId, "");
    }

    @Override
    public int expireOverdueApplications() {
        List<UUID> ids = applicationRepository.findIdsByStatusExpiredBefore(
                PurchaseApplicationStatus.PENDING_PAYMENT, Instant.now(), PageRequest.of(0, EXPIRY_BATCH_SIZE));
        int expired = 0;
        for (UUID id : ids) {
            try {
                Boolean done = transactionTemplate.execute(status -> expire(id));
                if (Boolean.TRUE.equals(done)) {
                    expired++;
                }
            } catch (RuntimeException e) {
                log.error("Could not expire purchase application {}: {}", id, e.getMessage(), e);
            }
        }
        return expired;
    }

    private boolean expire(UUID applicationId) {
        PurchaseApplication application = applicationRepository.findByIdForUpdate(applicationId).orElse(null);
        if (application == null || application.getStatus() != PurchaseApplicationStatus.PENDING_PAYMENT) {
            return false;
        }
        application.setStatus(PurchaseApplicationStatus.EXPIRED);
        applicationRepository.save(application);
        releaseVisitor(application.getVisitorId());
        log.info("Purchase application {} expired; visitor {} released", application.getReference(),
                application.getVisitorId());
        return true;
    }

    private CellulantCallbackAck completePayment(PurchasePaymentAttempt attempt, PurchaseApplication application,
                                                 String checkoutRequestId, BigDecimal requestAmount,
                                                 String requestCurrency, String providerReference) {
        String merchantTransactionId = attempt.getMerchantTransactionId();
        // What was asked of Tingg for this attempt; attempts from before currency conversion fall back to the price.
        BigDecimal dueAmount = attempt.getAmount() != null ? attempt.getAmount() : application.getAmount();
        String dueCurrency = attempt.getCurrency() != null ? attempt.getCurrency() : application.getCurrency();
        boolean amountOk = requestAmount != null && requestAmount.compareTo(dueAmount) == 0;
        boolean currencyOk = requestCurrency == null || requestCurrency.equalsIgnoreCase(dueCurrency);
        if (!amountOk || !currencyOk) {
            attempt.setStatus(PaymentAttemptStatus.FAILED);
            attemptRepository.save(attempt);
            log.error("Cellulant payment {} rejected: paid {} {} but {} {} was due", merchantTransactionId,
                    requestAmount, requestCurrency, dueAmount, dueCurrency);
            return CellulantCallbackAck.rejected(checkoutRequestId, merchantTransactionId, "Amount mismatch");
        }
        if (application.getStatus() == PurchaseApplicationStatus.EXPIRED) {
            attempt.setStatus(PaymentAttemptStatus.FAILED);
            attemptRepository.save(attempt);
            log.error("Cellulant payment {} received for expired application {}; needs a manual refund",
                    merchantTransactionId, application.getReference());
            return CellulantCallbackAck.rejected(checkoutRequestId, merchantTransactionId, "Application expired");
        }
        attempt.setStatus(PaymentAttemptStatus.PAID);
        attempt.setProviderReference(providerReference);
        attemptRepository.save(attempt);
        if (application.getStatus() == PurchaseApplicationStatus.PENDING_PAYMENT) {
            application.setStatus(PurchaseApplicationStatus.PAID);
            application.setPaidAt(Instant.now());
            application.setPaymentReference(providerReference);
            applicationRepository.save(application);
            visitorService.recordPayment(application.getVisitorId(), providerReference, application.getAmount());
            visitorService.updateVisitorStatus(application.getVisitorId(),
                    new VisitorStatusUpdate(VisitorStatus.ACTIVE));
            log.info("Purchase application {} paid; visitor {} activated", application.getReference(),
                    application.getVisitorId());
        } else {
            log.warn("Extra payment {} received for already paid application {}; needs a manual refund",
                    merchantTransactionId, application.getReference());
        }
        return CellulantCallbackAck.processed(checkoutRequestId, merchantTransactionId, application.getReference());
    }

    /** A visitor retrying with the same passport resumes: the old unpaid application is replaced. */
    private void supersedeUnpaidApplicationFor(String passportNumber) {
        UUID existingVisitorId = visitorService.findIdByPassportNumber(passportNumber).orElse(null);
        if (existingVisitorId == null) {
            return;
        }
        PurchaseApplication existing = applicationRepository
                .findFirstByVisitorIdOrderByCreatedDateDesc(existingVisitorId).orElse(null);
        if (existing == null || existing.getStatus() != PurchaseApplicationStatus.PENDING_PAYMENT) {
            throw new IllegalStateException("A visitor with this passport number is already registered");
        }
        existing.setStatus(PurchaseApplicationStatus.EXPIRED);
        applicationRepository.save(existing);
        releaseVisitor(existingVisitorId);
    }

    private void releaseVisitor(UUID visitorId) {
        try {
            visitorService.delete(visitorId);
        } catch (ResourceNotFoundException e) {
            log.warn("Visitor {} was already removed", visitorId);
        }
    }

    private void validate(PurchaseApplicationRequest request, String passportNumber, String nationality) {
        if ("KEN".equals(nationality)) {
            throw new IllegalArgumentException("Kenyan citizens do not need inbound cover");
        }
        if (InboundExemptions.COVER_EXEMPT_NATIONALITIES.contains(nationality)) {
            throw new IllegalArgumentException(
                    "Citizens of East African partner states are exempt and do not need inbound cover");
        }
        if (InboundExemptions.isPassportExempt(nationality, request.passportType())) {
            throw new IllegalArgumentException("Holders of this type of passport are exempt and do not need inbound cover");
        }
        if (nationality.length() != 3) {
            throw new IllegalArgumentException("Nationality must be an ISO 3166-1 alpha-3 code");
        }
        if (!PASSPORT_NUMBER.matcher(passportNumber).matches()) {
            throw new IllegalArgumentException("Passport number must be 6 to 12 letters or digits");
        }
        if (request.dateOfBirth().isBefore(EARLIEST_BIRTH_DATE)) {
            throw new IllegalArgumentException("Date of birth is not valid");
        }
        if (request.dateIn().isBefore(LocalDate.now(NAIROBI))) {
            throw new IllegalArgumentException("Arrival date must not be in the past");
        }
        if (!request.dateOut().isAfter(request.dateIn())) {
            throw new IllegalArgumentException("Departure date must be after the arrival date");
        }
        if (request.passportExpiryDate().isBefore(request.dateIn().plusMonths(6))) {
            throw new IllegalArgumentException("Passport must be valid for at least 6 months after arrival");
        }
        if (!E164.matcher(request.phoneNumber()).matches()) {
            throw new IllegalArgumentException("Phone number must be in international format, e.g. +254700000000");
        }
        if (StringUtils.hasText(request.nextOfKinPhone()) && !E164.matcher(request.nextOfKinPhone()).matches()) {
            throw new IllegalArgumentException("Next of kin phone number must be in international format");
        }
        if (request.gender() == Gender.OTHER) {
            throw new IllegalArgumentException("Gender must be MALE or FEMALE");
        }
        if (!REASONS_FOR_TRAVEL.contains(request.reasonForTravel())) {
            throw new IllegalArgumentException("Reason for travel must be one of " + REASONS_FOR_TRAVEL);
        }
        if (Boolean.TRUE.equals(request.passportVerified()) && !StringUtils.hasText(request.passportMrz())) {
            throw new IllegalArgumentException("Passport MRZ is required when the passport is marked verified");
        }
    }

    /** Flat premium for the whole stay, by age in whole years on the arrival date. */
    private BigDecimal premiumFor(LocalDate dateOfBirth, LocalDate dateIn) {
        return Period.between(dateOfBirth, dateIn).getYears() < MINOR_AGE_LIMIT
                ? properties.getMinorPremium() : properties.getAdultPremium();
    }

    /** The eTA reference to record; a missing or unverifiable eTA only blocks the purchase when enforcement is on. */
    private String resolveEtaReference(PurchaseApplicationRequest request, String passportNumber, String nationality) {
        if (InboundExemptions.isEtaExempt(nationality, request.travellerCategory(), request.dateIn(), request.dateOut())) {
            return null;
        }
        boolean enforce = properties.getEta().isEnforce();
        EtaVerificationClient.EtaResult eta;
        try {
            eta = verifyEta(passportNumber, nationality);
        } catch (EtaServiceUnavailableException e) {
            if (enforce) {
                throw e;
            }
            log.warn("eTA check unavailable; continuing because it is not enforced: {}", e.getMessage());
            return null;
        }
        if (!eta.paid() && enforce) {
            throw new IllegalArgumentException(
                    "A paid Kenya eTA is required before buying cover. Get your eTA, then try again");
        }
        return eta.paid() ? eta.etaReference() : null;
    }

    private EtaVerificationClient.EtaResult verifyEta(String passportNumber, String nationality) {
        try {
            return etaVerificationClient.verify(passportNumber, nationality);
        } catch (EtaServiceUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new EtaServiceUnavailableException("The eTA check is unavailable", e);
        }
    }

    private String storeFile(UUID visitorId, DocumentType type, String baseName,
                             UploadedFileValidator.ValidatedFile file) {
        var stored = documentService.storeVisitorFile(visitorId, type, baseName + "." + file.extension(),
                file.contentType(), file.content());
        return "/api/v1/documents/" + stored.id() + "/content";
    }

    private PurchaseApplication getApplication(UUID id) {
        return applicationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Purchase application", id));
    }

    private void requireOpen(PurchaseApplication application) {
        if (application.getStatus() == PurchaseApplicationStatus.PAID) {
            throw new IllegalStateException("This application has already been paid");
        }
        if (application.getStatus() == PurchaseApplicationStatus.EXPIRED
                || application.getExpiresAt().isBefore(Instant.now())) {
            throw new IllegalStateException("This application has expired; please start again");
        }
    }

    private String newReference() {
        for (int i = 0; i < 10; i++) {
            String reference = "VIS-" + (100000 + RANDOM.nextInt(900000));
            if (!applicationRepository.existsByReference(reference)) {
                return reference;
            }
        }
        throw new IllegalStateException("Could not allocate a purchase reference");
    }

    /** The number sent to Tingg: the configured stand-in while set, otherwise the visitor's own. */
    private String paymentPhone(VisitorResponse visitor) {
        String configured = properties.getPaymentPhone();
        return configured != null && !configured.isBlank() ? configured.trim() : visitor.phoneNumber();
    }

    private static String[] splitName(String fullName) {
        String[] parts = fullName.trim().split("\\s+");
        return new String[]{parts[0], parts.length > 1 ? parts[parts.length - 1] : parts[0]};
    }

    private static String normalizePassport(String value) {
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static String normalizeNationality(String value) {
        return value.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    /** A policy a public purchase may be assigned to, with the policy tokens its insurer has left. */
    private record PolicyCandidate(UUID policyId, java.util.function.Supplier<Long> tokensLeft) { }

    /**
     * The policies public purchases rotate over: those listed in {@code app.public-purchase.policy-ids} (or
     * {@code policy-id}) when set, otherwise the policy of every insurer in the system, in a stable order.
     */
    private List<PolicyCandidate> policyCandidates() {
        List<UUID> configured = properties.configuredPolicyIds();
        if (!configured.isEmpty()) {
            return configured.stream()
                    .map(id -> new PolicyCandidate(id,
                            () -> insurerService.getEntityById(policyService.getById(id).insurerId()).getPolicyToken()))
                    .toList();
        }
        return insurerService.listAll().stream()
                .filter(insurer -> insurer.policyId() != null)
                .sorted(java.util.Comparator.comparing(InsurerResponse::id))
                .map(insurer -> new PolicyCandidate(insurer.policyId(), insurer::policyToken))
                .toList();
    }

    /**
     * Round robin over the candidates: the starting point advances with the number of applications taken so far
     * (so it survives restarts and works across instances), and an insurer with no policy tokens left is skipped.
     * With a single candidate there is nothing to rotate and the visitor service reports an exhausted quota.
     */
    private UUID nextPolicyId(List<PolicyCandidate> candidates) {
        int size = candidates.size();
        if (size == 1) {
            return candidates.get(0).policyId();
        }
        int start = (int) (applicationRepository.count() % size);
        for (int i = 0; i < size; i++) {
            PolicyCandidate candidate = candidates.get((start + i) % size);
            Long tokens = candidate.tokensLeft().get();
            if (tokens != null && tokens > 0) {
                return candidate.policyId();
            }
        }
        throw new IllegalStateException("No insurer has available policies left");
    }
}
