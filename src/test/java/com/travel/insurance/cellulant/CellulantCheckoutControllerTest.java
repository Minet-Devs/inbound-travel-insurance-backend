package com.travel.insurance.cellulant;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.cellulant.dto.CheckoutLinkRequest;
import com.travel.insurance.cellulant.dto.CheckoutLinkResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CellulantCheckoutController.class)
class CellulantCheckoutControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private CellulantCheckoutService checkoutService;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    private CheckoutLinkRequest request(BigDecimal amount) {
        return new CheckoutLinkRequest(amount, "KES", "ACC-1", "+254700000000", "Jane", "Traveler",
                "jane@example.com", "https://example.com/ok", "https://example.com/fail", null, null);
    }

    @Test
    @WithMockUser
    void returnsPaymentLink() throws Exception {
        when(checkoutService.createCheckoutLink(any(CheckoutLinkRequest.class)))
                .thenReturn(new CheckoutLinkResponse("TX-1", "https://pay.example/checkout?x=1"));

        mockMvc.perform(post("/api/v1/payments/cellulant/checkout-link")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(new BigDecimal("100.00")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchantTransactionId").value("TX-1"))
                .andExpect(jsonPath("$.paymentUrl").value("https://pay.example/checkout?x=1"));
    }

    @Test
    @WithMockUser
    void rejectsInvalidBody() throws Exception {
        mockMvc.perform(post("/api/v1/payments/cellulant/checkout-link")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(BigDecimal.ZERO))))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser
    void notConfiguredReturnsConflict() throws Exception {
        when(checkoutService.createCheckoutLink(any(CheckoutLinkRequest.class)))
                .thenThrow(new IllegalStateException("Cellulant checkout is not configured"));

        mockMvc.perform(post("/api/v1/payments/cellulant/checkout-link")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(new BigDecimal("100.00")))))
                .andExpect(status().isConflict());
    }

    @Test
    void withoutAuthenticationIsRejected() throws Exception {
        mockMvc.perform(post("/api/v1/payments/cellulant/checkout-link")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(new BigDecimal("100.00")))))
                .andExpect(status().isUnauthorized());
    }
}
