package com.travel.insurance.otp;

import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.otp.dto.OtpListItemResponse;
import com.travel.insurance.otp.dto.SendOtpRequest;
import com.travel.insurance.otp.dto.VerifyOtpRequest;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorIdentity;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
public class OtpServiceImpl implements OtpService {

    private static final int EXPIRY_MINUTES = 10;

    private final OtpRepository otpRepository;
    private final ServiceProviderService serviceProviderService;
    private final VisitorService visitorService;
    private final ApplicationEventPublisher eventPublisher;
    private final SecureRandom secureRandom = new SecureRandom();

    @Override
    public void send(SendOtpRequest request) {
        if (!serviceProviderService.exists(request.serviceProviderId())) {
            throw new ResourceNotFoundException("ServiceProvider", request.serviceProviderId());
        }
        if (request.visitorId() != null) {
            visitorService.getById(request.visitorId()); // 404 when unknown
        }
        findActive(request.email(), request.serviceProviderId()).ifPresent(otpRepository::delete);

        Otp otp = new Otp();
        otp.setEmail(request.email());
        otp.setServiceProviderId(request.serviceProviderId());
        otp.setVisitorId(request.visitorId());
        otp.setOtp(generateCode());
        otp.setExpiryTime(Instant.now().plus(EXPIRY_MINUTES, ChronoUnit.MINUTES));
        otp = otpRepository.save(otp);

        eventPublisher.publishEvent(new OtpGeneratedEvent(otp.getId()));
    }

    @Override
    public void verify(VerifyOtpRequest request) {
        Otp otp = findActive(request.email(), request.serviceProviderId())
                .orElseThrow(() -> new IllegalStateException("Invalid otp"));

        if (Instant.now().isAfter(otp.getExpiryTime())) {
            throw new IllegalStateException("Otp expired");
        }
        if (!otp.getOtp().equals(request.otp())) {
            throw new IllegalStateException("Invalid otp");
        }
        otpRepository.delete(otp);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<OtpListItemResponse> list(Pageable pageable) {
        Page<Otp> page = otpRepository.findAllIncludingDeleted(
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()));
        Set<UUID> visitorIds = page.stream().map(Otp::getVisitorId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Set<UUID> providerIds = page.stream().map(Otp::getServiceProviderId).collect(Collectors.toSet());
        Map<UUID, VisitorIdentity> visitors = visitorService.identitiesByIds(visitorIds);
        Map<UUID, String> providers = serviceProviderService.namesByIds(providerIds);
        return page.map(o -> {
            VisitorIdentity visitor = o.getVisitorId() == null ? null : visitors.get(o.getVisitorId());
            return new OtpListItemResponse(
                    visitor == null ? null : visitor.passportNumber(),
                    visitor == null ? null : visitor.fullName(),
                    o.getEmail(),
                    providers.get(o.getServiceProviderId()),
                    o.getOtp(),
                    o.getCreatedDate(),
                    o.getExpiryTime());
        });
    }

    private Optional<Otp> findActive(String email, UUID serviceProviderId) {
        return otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId);
    }

    private String generateCode() {
        return String.format("%06d", secureRandom.nextInt(1_000_000));
    }
}
