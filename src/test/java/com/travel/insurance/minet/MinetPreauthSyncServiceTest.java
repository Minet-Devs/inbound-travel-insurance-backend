package com.travel.insurance.minet;

import com.travel.insurance.benefit.BenefitService;
import com.travel.insurance.benefit.dto.BenefitResponse;
import com.travel.insurance.common.domain.RecordSource;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.config.MinetProperties;
import com.travel.insurance.icd11.Icd11CodeService;
import com.travel.insurance.icd11.dto.Icd11CodeResponse;
import com.travel.insurance.insurer.InsurerService;
import com.travel.insurance.insurer.dto.InsurerResponse;
import com.travel.insurance.preauthorization.Preauthorization;
import com.travel.insurance.preauthorization.PreauthorizationService;
import com.travel.insurance.preauthorization.PreauthorizationStatus;
import com.travel.insurance.serviceprovider.ServiceProviderService;
import com.travel.insurance.serviceprovider.dto.ServiceProviderResponse;
import com.travel.insurance.user.UserService;
import com.travel.insurance.user.dto.UserResponse;
import com.travel.insurance.visitor.Visitor;
import com.travel.insurance.visitor.VisitorService;
import com.travel.insurance.common.domain.VisitType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MinetPreauthSyncServiceTest {

    private static final String SCHEME_ID = "3b83907b-0bf8-47cb-ab00-8055c050f7fe";

    private final MinetPreauthSyncRepository repository = mock(MinetPreauthSyncRepository.class);
    private final PreauthorizationService preauthorizationService = mock(PreauthorizationService.class);
    private final VisitorService visitorService = mock(VisitorService.class);
    private final ServiceProviderService serviceProviderService = mock(ServiceProviderService.class);
    private final BenefitService benefitService = mock(BenefitService.class);
    private final InsurerService insurerService = mock(InsurerService.class);
    private final Icd11CodeService icd11CodeService = mock(Icd11CodeService.class);
    private final UserService userService = mock(UserService.class);
    private final MinetClient minetClient = mock(MinetClient.class);
    private final MinetProperties properties = new MinetProperties();

    private final UUID preauthId = UUID.randomUUID();
    private final UUID visitorId = UUID.randomUUID();
    private final UUID providerId = UUID.randomUUID();
    private final UUID benefitId = UUID.randomUUID();
    private final UUID insurerId = UUID.randomUUID();
    private final UUID icdId = UUID.randomUUID();
    private final UUID clerkId = UUID.randomUUID();
    private final UUID insurerUserId = UUID.randomUUID();

    private MinetPreauthSyncService service;
    private Preauthorization preauthorization;

    @BeforeEach
    void setUp() {
        properties.setPreauthsUrl("http://minet/inbound-claims/inbound-preauths");
        properties.setInboundSchemeId(SCHEME_ID);
        service = new MinetPreauthSyncService(repository, preauthorizationService, visitorService,
                serviceProviderService, benefitService, insurerService, icd11CodeService, userService,
                minetClient, properties);

        preauthorization = new Preauthorization();
        preauthorization.setId(preauthId);
        preauthorization.setVisitorId(visitorId);
        preauthorization.setServiceProviderId(providerId);
        preauthorization.setBenefitId(benefitId);
        preauthorization.setInsurerId(insurerId);
        preauthorization.setIcd11CodeId(icdId);
        preauthorization.setStatus(PreauthorizationStatus.PARTIALLY_APPROVED);
        preauthorization.setVisitType(VisitType.INPATIENT);
        preauthorization.setRequestedAmount(new BigDecimal("80000"));
        preauthorization.setApprovedAmount(new BigDecimal("60000"));
        preauthorization.setTreatmentDate(LocalDate.of(2026, 12, 1));
        preauthorization.setDecisionReason("Room capped");
        preauthorization.setDecidedBy(insurerUserId);
        preauthorization.setDecidedAt(Instant.parse("2026-12-01T09:00:00Z"));
        preauthorization.setCreatedBy(clerkId);
        preauthorization.setCreatedDate(Instant.parse("2026-12-01T07:00:00Z"));
        preauthorization.setUpdatedDate(Instant.parse("2026-12-01T09:00:01Z"));
        when(preauthorizationService.getEntityById(preauthId)).thenReturn(preauthorization);

        Visitor visitor = new Visitor();
        visitor.setPassportNumber("P1234567");
        visitor.setFullName("John Visitor");
        when(visitorService.getEntityById(visitorId)).thenReturn(visitor);
        ServiceProviderResponse provider = mock(ServiceProviderResponse.class);
        when(provider.minetServiceProviderId()).thenReturn("1001");
        when(provider.name()).thenReturn("AGA KHAN HOSPITAL NAIROBI");
        when(serviceProviderService.getById(providerId)).thenReturn(provider);
        BenefitResponse benefit = mock(BenefitResponse.class);
        when(benefit.benefitName()).thenReturn("Inpatient");
        when(benefitService.getById(benefitId)).thenReturn(benefit);
        InsurerResponse insurer = mock(InsurerResponse.class);
        when(insurer.name()).thenReturn("Inbound Insurer");
        when(insurerService.getById(insurerId)).thenReturn(insurer);
        Icd11CodeResponse icd = mock(Icd11CodeResponse.class);
        when(icd.code()).thenReturn("NA00");
        when(icd.title()).thenReturn("Fracture");
        when(icd11CodeService.getById(icdId)).thenReturn(icd);
        UserResponse clerk = user("Front", "Desk", "desk@hospital");
        UserResponse insurerUser = user("Jane", "Doe", "jane@insurer");
        when(userService.getById(clerkId)).thenReturn(clerk);
        when(userService.getById(insurerUserId)).thenReturn(insurerUser);
    }

    @Test
    void sendsFullStateThenMarksTheChangeSent() {
        service.send(sync(3, 0));

        ArgumentCaptor<MinetPreauthExport> captor = ArgumentCaptor.forClass(MinetPreauthExport.class);
        verify(minetClient).sendPreauth(captor.capture());
        MinetPreauthExport sent = captor.getValue();
        assertThat(sent.eventId()).isEqualTo(preauthId + ":3");
        assertThat(sent.inboundPreauthId()).isEqualTo(preauthId.toString());
        assertThat(sent.status()).isEqualTo("PARTIALLY_APPROVED");
        assertThat(sent.visitType()).isEqualTo("INPATIENT");
        assertThat(sent.requestedAmount()).isEqualByComparingTo("80000");
        assertThat(sent.approvedAmount()).isEqualByComparingTo("60000");
        assertThat(sent.treatmentDate()).isEqualTo("2026-12-01");
        assertThat(sent.dischargeDate()).isNull();
        assertThat(sent.decidedBy()).isEqualTo("Jane Doe");
        assertThat(sent.decidedAt()).isEqualTo("2026-12-01T09:00:00Z");
        assertThat(sent.requestedBy()).isEqualTo("Front Desk");
        assertThat(sent.requestedAt()).isEqualTo("2026-12-01T07:00:00Z");
        assertThat(sent.changedAt()).isEqualTo("2026-12-01T09:00:01Z");
        assertThat(sent.member().passportNumber()).isEqualTo("P1234567");
        assertThat(sent.member().fullName()).isEqualTo("John Visitor");
        assertThat(sent.provider().minetServiceProviderId()).isEqualTo("1001");
        assertThat(sent.benefitName()).isEqualTo("Inpatient");
        assertThat(sent.insurerName()).isEqualTo("Inbound Insurer");
        assertThat(sent.diagnosisCode()).isEqualTo("NA00");
        assertThat(sent.diagnosisDescription()).isEqualTo("Fracture");
        assertThat(sent.schemePublicId()).isEqualTo(SCHEME_ID);
        verify(repository).markSent(eq(preauthId), eq(3L), any(Instant.class));
    }

    @Test
    void detailThatCannotBeLookedUpIsLeftOut() {
        when(benefitService.getById(benefitId)).thenThrow(new ResourceNotFoundException("Benefit", benefitId));
        when(userService.getById(insurerUserId)).thenThrow(new ResourceNotFoundException("User", insurerUserId));

        service.send(sync(1, 0));

        ArgumentCaptor<MinetPreauthExport> captor = ArgumentCaptor.forClass(MinetPreauthExport.class);
        verify(minetClient).sendPreauth(captor.capture());
        assertThat(captor.getValue().benefitName()).isNull();
        assertThat(captor.getValue().decidedBy()).isNull();
        assertThat(captor.getValue().member().passportNumber()).isEqualTo("P1234567");
    }

    @Test
    void failedSendIsTriedAgainLater() {
        doThrow(new MinetClientException("Minet pre-authorization sync failed with status 503", 503))
                .when(minetClient).sendPreauth(any());
        Instant before = Instant.now();

        service.send(sync(2, 1, 3));

        ArgumentCaptor<Instant> next = ArgumentCaptor.forClass(Instant.class);
        verify(repository).markFailed(eq(preauthId), eq(2L), next.capture(),
                eq("Minet pre-authorization sync failed with status 503"), any(Instant.class));
        // 4th attempt waits 8 minutes
        assertThat(next.getValue()).isAfterOrEqualTo(before.plus(Duration.ofMinutes(8)));
        verify(repository, never()).markSent(any(), anyLong(), any());
    }

    @Test
    void preauthCreatedInMinetIsNeverSentBack() {
        preauthorization.setSource(RecordSource.MINET);

        service.send(sync(1, 0));

        verify(minetClient, never()).sendPreauth(any());
        verify(repository).settle(eq(preauthId), anyString(), any(Instant.class));
    }

    @Test
    void deletedPreauthIsSettled() {
        when(preauthorizationService.getEntityById(preauthId))
                .thenThrow(new ResourceNotFoundException("Preauthorization", preauthId));

        service.send(sync(1, 0));

        verify(minetClient, never()).sendPreauth(any());
        verify(repository).settle(eq(preauthId), anyString(), any(Instant.class));
    }

    @Test
    void blankUrlTurnsTheCopyOff() {
        assertThat(service.enabled()).isTrue();
        properties.setPreauthsUrl(" ");
        assertThat(service.enabled()).isFalse();
    }

    @Test
    void backoffDoublesUpToAnHour() {
        assertThat(MinetPreauthSyncService.backoffMinutes(1)).isEqualTo(1);
        assertThat(MinetPreauthSyncService.backoffMinutes(2)).isEqualTo(2);
        assertThat(MinetPreauthSyncService.backoffMinutes(6)).isEqualTo(32);
        assertThat(MinetPreauthSyncService.backoffMinutes(7)).isEqualTo(60);
        assertThat(MinetPreauthSyncService.backoffMinutes(30)).isEqualTo(60);
    }

    private MinetPreauthSync sync(long changeVersion, long sentVersion) {
        return sync(changeVersion, sentVersion, 0);
    }

    private MinetPreauthSync sync(long changeVersion, long sentVersion, int attempts) {
        MinetPreauthSync sync = MinetPreauthSync.newFor(preauthId, Instant.now());
        sync.setChangeVersion(changeVersion);
        sync.setSentVersion(sentVersion);
        sync.setAttempts(attempts);
        return sync;
    }

    private static UserResponse user(String first, String last, String email) {
        UserResponse user = mock(UserResponse.class);
        when(user.firstName()).thenReturn(first);
        when(user.lastName()).thenReturn(last);
        when(user.email()).thenReturn(email);
        return user;
    }
}
