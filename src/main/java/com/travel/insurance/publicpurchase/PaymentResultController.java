package com.travel.insurance.publicpurchase;

import com.travel.insurance.config.PublicPurchaseProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/**
 * The pages Tingg sends the visitor back to after the hosted checkout. They are static: the redirect itself does not
 * prove a payment, so the success page only says the payment is being confirmed (the Tingg callback activates the
 * visitor and triggers the certificate email).
 */
@RestController
@RequestMapping("/api/v1/public/purchase/payment-result")
@RequiredArgsConstructor
public class PaymentResultController {

    private static final String PAGE = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>%s</title>
            <style>
              body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center;
                     background:#f5f6f8; font-family:-apple-system,Segoe UI,Roboto,Helvetica,Arial,sans-serif; color:#1f2937; }
              .card { background:#fff; max-width:440px; margin:16px; padding:40px 32px; border-radius:12px;
                      box-shadow:0 4px 24px rgba(0,0,0,.08); text-align:center; }
              .icon { width:64px; height:64px; line-height:64px; border-radius:50%%; margin:0 auto 20px;
                      font-size:34px; color:#fff; background:%s; }
              h1 { font-size:22px; margin:0 0 12px; }
              p { margin:0 0 24px; line-height:1.5; color:#4b5563; }
              a { display:inline-block; padding:12px 28px; border-radius:8px; background:#1d3a7a; color:#fff;
                  text-decoration:none; font-weight:600; }
            </style>
            </head>
            <body>
              <div class="card">
                <div class="icon">%s</div>
                <h1>%s</h1>
                <p>%s</p>
                <a href="%s">Continue</a>
              </div>
            </body>
            </html>
            """;

    private final PublicPurchaseProperties properties;

    @GetMapping("/{outcome}")
    public ResponseEntity<String> result(@PathVariable String outcome) {
        String html = switch (outcome) {
            case "success" -> page("Payment received", "#16a34a", "&#10003;", "Thank you, your payment was received",
                    "We are confirming it now. Your insurance certificate will be emailed to you shortly.");
            case "fail" -> page("Payment not completed", "#dc2626", "!", "Your payment was not completed",
                    "No money was taken, or the payment did not go through. Please go back and try again.");
            default -> null;
        };
        if (html == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html", java.nio.charset.StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .body(html);
    }

    private String page(String title, String color, String icon, String heading, String message) {
        return PAGE.formatted(title, color, icon, heading, message, HtmlUtils.htmlEscape(properties.getAppUrl()));
    }
}
