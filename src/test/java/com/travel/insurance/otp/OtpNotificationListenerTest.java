package com.travel.insurance.otp;

import com.travel.insurance.common.email.EmailService;
import com.travel.insurance.common.email.SmtpCredentials;
import com.travel.insurance.common.exception.ResourceNotFoundException;
import com.travel.insurance.config.AsyncConfig;
import com.travel.insurance.config.MailProperties;
import com.travel.insurance.organization.Organization;
import com.travel.insurance.organization.OrganizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class OtpNotificationListenerTest {

    private static final UUID OTP_SENDER_ORGANIZATION_ID = UUID.fromString("db705c1e-05e8-48c6-b0ea-62237256e7b3");

    @Mock
    private OtpRepository otpRepository;

    @Mock
    private OrganizationService organizationService;

    @Mock
    private EmailService emailService;

    private OtpNotificationListener listener;

    private final UUID otpId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        MailProperties mailProperties = new MailProperties();
        mailProperties.setFrom("no-reply@travelinsurance.example");
        mailProperties.setSystemAdminId(OTP_SENDER_ORGANIZATION_ID);
        mailProperties.setOtpCc(List.of("inbound.travel@minet.co.ke"));

        listener = new OtpNotificationListener(otpRepository, organizationService, emailService, mailProperties);
    }

    private Otp sampleOtp() {
        Otp otp = new Otp();
        otp.setOtp("123456");
        otp.setEmail("traveler@example.com");
        otp.setExpiryTime(Instant.now().plusSeconds(600));
        otp.setServiceProviderId(UUID.randomUUID());
        return otp;
    }

    private Organization sampleOrganization() {
        Organization organization = new Organization();
        organization.setHost("smtp.acme.example");
        organization.setPort(587);
        organization.setNotificationEmail("no_reply@acme.example");
        organization.setNotificationEmailPassword("s3cr3t");
        return organization;
    }

    @Test
    void sendsOtpEmailUsingOrganizationMailboxWhenFullyConfigured() {
        when(otpRepository.findById(otpId)).thenReturn(java.util.Optional.of(sampleOtp()));
        when(organizationService.getEntityById(OTP_SENDER_ORGANIZATION_ID)).thenReturn(sampleOrganization());

        listener.onOtpGenerated(new OtpGeneratedEvent(otpId));

        ArgumentCaptor<SmtpCredentials> credentialsCaptor = ArgumentCaptor.forClass(SmtpCredentials.class);
        org.mockito.Mockito.verify(emailService).send(credentialsCaptor.capture(), eq("Minet Inbound Travel Insurance <no_reply@acme.example>"),
                eq("traveler@example.com"), eq(List.of("inbound.travel@minet.co.ke")), eq(List.of()),
                eq("Your verification code"), org.mockito.ArgumentMatchers.contains("123456"),
                org.mockito.ArgumentMatchers.contains("123456"), eq(List.of()));

        assertThat(credentialsCaptor.getValue().host()).isEqualTo("smtp.acme.example");
        assertThat(credentialsCaptor.getValue().port()).isEqualTo(587);
        assertThat(credentialsCaptor.getValue().username()).isEqualTo("no_reply@acme.example");
        assertThat(credentialsCaptor.getValue().password()).isEqualTo("s3cr3t");
    }

    @Test
    void fallsBackToDefaultMailboxWhenOrganizationNotFullyConfigured() {
        when(otpRepository.findById(otpId)).thenReturn(java.util.Optional.of(sampleOtp()));
        when(organizationService.getEntityById(OTP_SENDER_ORGANIZATION_ID)).thenReturn(new Organization());

        listener.onOtpGenerated(new OtpGeneratedEvent(otpId));

        org.mockito.Mockito.verify(emailService).send(eq((SmtpCredentials) null),
                eq("Minet Inbound Travel Insurance <no-reply@travelinsurance.example>"), eq("traveler@example.com"),
                eq(List.of("inbound.travel@minet.co.ke")), eq(List.of()),
                eq("Your verification code"), org.mockito.ArgumentMatchers.contains("123456"),
                org.mockito.ArgumentMatchers.contains("123456"), eq(List.of()));
    }

    @Test
    void fallsBackToDefaultMailboxWhenOrganizationNotFound() {
        when(otpRepository.findById(otpId)).thenReturn(java.util.Optional.of(sampleOtp()));
        when(organizationService.getEntityById(OTP_SENDER_ORGANIZATION_ID))
                .thenThrow(new ResourceNotFoundException("Organization", OTP_SENDER_ORGANIZATION_ID));

        listener.onOtpGenerated(new OtpGeneratedEvent(otpId));

        org.mockito.Mockito.verify(emailService).send(eq((SmtpCredentials) null),
                eq("Minet Inbound Travel Insurance <no-reply@travelinsurance.example>"), eq("traveler@example.com"),
                eq(List.of("inbound.travel@minet.co.ke")), eq(List.of()),
                eq("Your verification code"), org.mockito.ArgumentMatchers.contains("123456"),
                org.mockito.ArgumentMatchers.contains("123456"), eq(List.of()));
    }

    @Test
    void logsWarningInsteadOfSuccessWhenSendReportsFailure(CapturedOutput output) {
        when(otpRepository.findById(otpId)).thenReturn(java.util.Optional.of(sampleOtp()));
        when(organizationService.getEntityById(OTP_SENDER_ORGANIZATION_ID)).thenReturn(new Organization());
        when(emailService.send(any(), anyString(), anyString(), anyList(), anyList(), anyString(), anyString(),
                anyString(), anyList())).thenReturn(false);

        listener.onOtpGenerated(new OtpGeneratedEvent(otpId));

        assertThat(output.getOut()).contains("was not delivered to the SMTP server")
                .doesNotContain("Sent OTP email");
    }

    @Test
    void logsSuccessWhenSendReportsSuccess(CapturedOutput output) {
        when(otpRepository.findById(otpId)).thenReturn(java.util.Optional.of(sampleOtp()));
        when(organizationService.getEntityById(OTP_SENDER_ORGANIZATION_ID)).thenReturn(new Organization());
        when(emailService.send(any(), anyString(), anyString(), anyList(), anyList(), anyString(), anyString(),
                anyString(), anyList())).thenReturn(true);

        listener.onOtpGenerated(new OtpGeneratedEvent(otpId));

        assertThat(output.getOut()).contains("Sent OTP email to traveler@example.com");
    }

    @Test
    void afterCommitListenersRunOnTheNotificationExecutor() {
        assertThat(Arrays.stream(OtpNotificationListener.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(TransactionalEventListener.class)))
                .isNotEmpty()
                .allSatisfy(m -> assertThat(m.getAnnotation(Async.class))
                        .isNotNull()
                        .extracting(Async::value).isEqualTo(AsyncConfig.NOTIFICATION_EXECUTOR));
    }
}
