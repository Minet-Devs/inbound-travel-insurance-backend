package com.travel.insurance.publicpurchase;

import com.travel.insurance.auth.JwtTokenProvider;
import com.travel.insurance.config.PublicPurchaseProperties;
import com.travel.insurance.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Uses the real {@link SecurityConfig}: the pages are opened by the visitor's browser with no token. */
@WebMvcTest(PaymentResultController.class)
@Import(SecurityConfig.class)
@EnableConfigurationProperties(PublicPurchaseProperties.class)
@TestPropertySource(properties = "app.public-purchase.app-url=https://app.example/login?a=1&b=2")
class PaymentResultControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private JwtTokenProvider jwtTokenProvider;

    @Test
    void successPageIsPublicHtmlAndLinksToTheApp() throws Exception {
        mockMvc.perform(get("/api/v1/public/purchase/payment-result/success"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/html;charset=UTF-8"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Thank you, your payment was received")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("certificate will be emailed")))
                // The configured URL is HTML-escaped inside the attribute.
                .andExpect(content().string(org.hamcrest.Matchers.containsString("href=\"https://app.example/login?a=1&amp;b=2\"")));
    }

    @Test
    void failPageIsPublicHtml() throws Exception {
        mockMvc.perform(get("/api/v1/public/purchase/payment-result/fail")
                        .param("merchantTransactionID", "abc"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Your payment was not completed")));
    }

    @Test
    void unknownOutcomeIsNotFound() throws Exception {
        mockMvc.perform(get("/api/v1/public/purchase/payment-result/other"))
                .andExpect(status().isNotFound());
    }
}
