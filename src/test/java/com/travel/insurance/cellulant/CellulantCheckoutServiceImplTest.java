package com.travel.insurance.cellulant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.cellulant.dto.CellulantPaymentStatus;
import com.travel.insurance.cellulant.dto.CheckoutLinkRequest;
import com.travel.insurance.cellulant.dto.CheckoutLinkResponse;
import com.travel.insurance.config.CellulantProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CellulantCheckoutServiceImplTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final CellulantProperties properties = new CellulantProperties();

    @Mock
    private CellulantPayloadEncryptor encryptor;

    @Mock
    private CellulantStatusClient statusClient;

    private CellulantCheckoutServiceImpl service;

    @BeforeEach
    void setUp() {
        properties.setCheckoutUrl("https://online.sandbox.tingg.africa/approval/express/checkout");
        properties.setServiceCode("SVC");
        properties.setAccessKey("access-key");
        properties.setSecretKey("secret");
        properties.setIvKey("iv");
        properties.setCountryCode("KE");
        properties.setWebhookUrl("https://example.com/hook");
        service = new CellulantCheckoutServiceImpl(properties, encryptor, objectMapper, statusClient);
    }

    private CheckoutLinkRequest request(String merchantTransactionId, String description) {
        return new CheckoutLinkRequest(new BigDecimal("1500.50"), "KES", "ACC-1", "+254700000000",
                "Jane", "Traveler", "jane@example.com", "https://example.com/ok", "https://example.com/fail",
                description, merchantTransactionId);
    }

    @Test
    void buildsRedirectUrlWithEncryptedPayload() throws Exception {
        when(encryptor.encrypt(anyString())).thenReturn("ENCRYPTED");

        CheckoutLinkResponse response = service.createCheckoutLink(request("TX-1", "Premium"));

        assertThat(response.merchantTransactionId()).isEqualTo("TX-1");
        assertThat(response.paymentUrl()).isEqualTo(
                "https://online.sandbox.tingg.africa/approval/express/checkout"
                        + "?accessKey=access-key&params=ENCRYPTED&countryCode=KE");
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(encryptor).encrypt(json.capture());
        JsonNode payload = objectMapper.readTree(json.getValue());
        assertThat(payload.get("merchantTransactionID").asText()).isEqualTo("TX-1");
        assertThat(payload.get("requestAmount").asText()).isEqualTo("1500.50");
        assertThat(payload.get("currencyCode").asText()).isEqualTo("KES");
        assertThat(payload.get("accountNumber").asText()).isEqualTo("ACC-1");
        assertThat(payload.get("serviceCode").asText()).isEqualTo("SVC");
        assertThat(payload.get("countryCode").asText()).isEqualTo("KE");
        assertThat(payload.get("MSISDN").asText()).isEqualTo("254700000000");
        assertThat(payload.get("customerFirstName").asText()).isEqualTo("Jane");
        assertThat(payload.get("customerLastName").asText()).isEqualTo("Traveler");
        assertThat(payload.get("customerEmail").asText()).isEqualTo("jane@example.com");
        assertThat(payload.get("successRedirectUrl").asText()).isEqualTo("https://example.com/ok");
        assertThat(payload.get("failRedirectUrl").asText()).isEqualTo("https://example.com/fail");
        assertThat(payload.get("paymentWebhookUrl").asText()).isEqualTo("https://example.com/hook");
        assertThat(payload.get("requestDescription").asText()).isEqualTo("Premium");
    }

    @Test
    void generatesMerchantTransactionIdAndOmitsDescriptionWhenNotProvided() throws Exception {
        when(encryptor.encrypt(anyString())).thenReturn("ENCRYPTED");

        CheckoutLinkResponse response = service.createCheckoutLink(request(null, null));

        assertThat(response.merchantTransactionId()).matches("[A-Za-z0-9]{32}");
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(encryptor).encrypt(json.capture());
        JsonNode payload = objectMapper.readTree(json.getValue());
        assertThat(payload.get("merchantTransactionID").asText()).isEqualTo(response.merchantTransactionId());
        assertThat(payload.has("requestDescription")).isFalse();
    }

    @Test
    void failsWhenWebhookUrlIsMissing() {
        properties.setWebhookUrl("");

        assertThatThrownBy(() -> service.createCheckoutLink(request("TX-1", null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Cellulant checkout is not configured");
    }

    @Test
    void failsWhenNotConfigured() {
        properties.setAccessKey("");

        assertThatThrownBy(() -> service.createCheckoutLink(request("TX-1", null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Cellulant checkout is not configured");
    }

    @Test
    void queryPaymentStatusDelegatesToTheStatusClient() {
        properties.setApiUrl("http://tingg");
        properties.setClientId("id");
        properties.setClientSecret("secret");
        CellulantPaymentStatus status = new CellulantPaymentStatus(178, BigDecimal.TEN, "USD", "1", "ref");
        when(statusClient.queryStatus("TX-1")).thenReturn(status);

        assertThat(service.queryPaymentStatus("TX-1")).isSameAs(status);
    }

    @Test
    void queryPaymentStatusFailsWhenTheStatusApiIsNotConfigured() {
        assertThatThrownBy(() -> service.queryPaymentStatus("TX-1"))
                .isInstanceOf(CellulantClientException.class)
                .hasMessage("Cellulant status API is not configured");
    }

    @Test
    void normalizesPhoneNumbersToDigitsOnlyInternationalForm() {
        assertThat(service.normalizeMsisdn("+254748640310")).isEqualTo("254748640310");
        assertThat(service.normalizeMsisdn("+254 748-640 310")).isEqualTo("254748640310");
        assertThat(service.normalizeMsisdn("254748640310")).isEqualTo("254748640310");
        assertThat(service.normalizeMsisdn("0748640310")).isEqualTo("254748640310");
        assertThat(service.normalizeMsisdn("00254748640310")).isEqualTo("254748640310");
        assertThat(service.normalizeMsisdn("+44 7700 900123")).isEqualTo("447700900123");
        assertThat(service.normalizeMsisdn(null)).isEmpty();
    }

    @Test
    void doesNotPrefixLocalNumbersWhenTheMerchantCountryIsNotKenya() {
        properties.setCountryCode("UG");

        assertThat(service.normalizeMsisdn("0772000000")).isEqualTo("0772000000");
    }
}
