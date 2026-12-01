package com.travel.insurance.otp;

import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.otp.dto.OtpListItemResponse;
import com.travel.insurance.otp.dto.SendOtpRequest;
import com.travel.insurance.otp.dto.VerifyOtpRequest;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.visitor.dto.VisitorIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OtpServiceImplTest {

    @Mock
    private OtpRepository otpRepository;

    @Mock
    private ServiceProviderService serviceProviderService;

    @Mock
    private VisitorService visitorService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private OtpServiceImpl otpService;

    private final UUID serviceProviderId = UUID.randomUUID();
    private final String email = "visitor@example.com";

    @BeforeEach
    void setUp() {
        otpService = new OtpServiceImpl(otpRepository, serviceProviderService, visitorService, eventPublisher);
    }

    @Test
    void sendRejectsUnknownServiceProvider() {
        when(serviceProviderService.exists(serviceProviderId)).thenReturn(false);

        assertThatThrownBy(() -> otpService.send(new SendOtpRequest(email, serviceProviderId, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(otpRepository, never()).save(any());
    }

    @Test
    void sendGeneratesAndSavesOtp() {
        when(serviceProviderService.exists(serviceProviderId)).thenReturn(true);
        when(otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId))
                .thenReturn(Optional.empty());
        when(otpRepository.save(any(Otp.class))).thenAnswer(invocation -> invocation.getArgument(0));

        otpService.send(new SendOtpRequest(email, serviceProviderId, null));

        verify(otpRepository).save(any(Otp.class));
        verify(eventPublisher).publishEvent(any(OtpGeneratedEvent.class));
    }

    @Test
    void sendStoresVisitorIdWhenProvided() {
        UUID visitorId = UUID.randomUUID();
        when(serviceProviderService.exists(serviceProviderId)).thenReturn(true);
        when(otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId))
                .thenReturn(Optional.empty());
        when(otpRepository.save(any(Otp.class))).thenAnswer(invocation -> invocation.getArgument(0));

        otpService.send(new SendOtpRequest(email, serviceProviderId, visitorId));

        verify(visitorService).getById(visitorId);
        ArgumentCaptor<Otp> captor = ArgumentCaptor.forClass(Otp.class);
        verify(otpRepository).save(captor.capture());
        assertThat(captor.getValue().getVisitorId()).isEqualTo(visitorId);
    }

    @Test
    void sendRejectsUnknownVisitor() {
        UUID visitorId = UUID.randomUUID();
        when(serviceProviderService.exists(serviceProviderId)).thenReturn(true);
        when(visitorService.getById(visitorId)).thenThrow(new ResourceNotFoundException("Visitor", visitorId));

        assertThatThrownBy(() -> otpService.send(new SendOtpRequest(email, serviceProviderId, visitorId)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(otpRepository, never()).save(any());
    }

    @Test
    void listEnrichesOtpsWithVisitorAndProviderAndToleratesMissingVisitor() {
        UUID visitorId = UUID.randomUUID();
        Instant created = Instant.parse("2026-12-01T10:00:00Z");
        Instant expiry = created.plus(10, ChronoUnit.MINUTES);
        Otp linked = new Otp();
        linked.setVisitorId(visitorId);
        linked.setServiceProviderId(serviceProviderId);
        linked.setEmail(email);
        linked.setOtp("123456");
        linked.setExpiryTime(expiry);
        linked.setCreatedDate(created);
        Otp legacy = new Otp();
        legacy.setServiceProviderId(serviceProviderId);
        legacy.setEmail("other@example.com");
        legacy.setOtp("654321");
        legacy.setExpiryTime(expiry);
        legacy.setCreatedDate(created.minusSeconds(60));
        when(otpRepository.findAllIncludingDeleted(PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(linked, legacy), PageRequest.of(0, 20), 2));
        when(visitorService.identitiesByIds(Set.of(visitorId)))
                .thenReturn(Map.of(visitorId, new VisitorIdentity("Jane Doe", "P1234567")));
        when(serviceProviderService.namesByIds(Set.of(serviceProviderId)))
                .thenReturn(Map.of(serviceProviderId, "City Hospital"));

        Page<OtpListItemResponse> result = otpService.list(PageRequest.of(0, 20, Sort.by("otp")));

        assertThat(result.getContent()).containsExactly(
                new OtpListItemResponse("P1234567", "Jane Doe", email, "City Hospital", "123456", created, expiry),
                new OtpListItemResponse(null, null, "other@example.com", "City Hospital", "654321", created.minusSeconds(60), expiry));
    }

    @Test
    void sendInvalidatesExistingOtp() {
        Otp existing = new Otp();
        existing.setEmail(email);
        existing.setServiceProviderId(serviceProviderId);
        when(serviceProviderService.exists(serviceProviderId)).thenReturn(true);
        when(otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId))
                .thenReturn(Optional.of(existing));
        when(otpRepository.save(any(Otp.class))).thenAnswer(invocation -> invocation.getArgument(0));

        otpService.send(new SendOtpRequest(email, serviceProviderId, null));

        verify(otpRepository).delete(existing);
    }

    @Test
    void verifyThrowsWhenNoOtpFound() {
        when(otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> otpService.verify(new VerifyOtpRequest(email, serviceProviderId, "123456")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid otp");
    }

    @Test
    void verifyThrowsWhenExpired() {
        Otp otp = new Otp();
        otp.setEmail(email);
        otp.setServiceProviderId(serviceProviderId);
        otp.setOtp("123456");
        otp.setExpiryTime(Instant.now().minus(1, ChronoUnit.MINUTES));
        when(otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId))
                .thenReturn(Optional.of(otp));

        assertThatThrownBy(() -> otpService.verify(new VerifyOtpRequest(email, serviceProviderId, "123456")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Otp expired");
        verify(otpRepository, never()).delete(any());
    }

    @Test
    void verifyThrowsWhenCodeDoesNotMatch() {
        Otp otp = new Otp();
        otp.setEmail(email);
        otp.setServiceProviderId(serviceProviderId);
        otp.setOtp("123456");
        otp.setExpiryTime(Instant.now().plus(5, ChronoUnit.MINUTES));
        when(otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId))
                .thenReturn(Optional.of(otp));

        assertThatThrownBy(() -> otpService.verify(new VerifyOtpRequest(email, serviceProviderId, "999999")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid otp");
        verify(otpRepository, never()).delete(any());
    }

    @Test
    void verifyInvalidatesOtpOnSuccess() {
        Otp otp = new Otp();
        otp.setEmail(email);
        otp.setServiceProviderId(serviceProviderId);
        otp.setOtp("123456");
        otp.setExpiryTime(Instant.now().plus(5, ChronoUnit.MINUTES));
        when(otpRepository.findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(email, serviceProviderId))
                .thenReturn(Optional.of(otp));

        otpService.verify(new VerifyOtpRequest(email, serviceProviderId, "123456"));

        verify(otpRepository).delete(otp);
    }
}
