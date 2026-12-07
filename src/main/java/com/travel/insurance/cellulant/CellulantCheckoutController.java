package com.travel.insurance.cellulant;

import com.travel.insurance.cellulant.dto.CheckoutLinkRequest;
import com.travel.insurance.cellulant.dto.CheckoutLinkResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments/cellulant")
@RequiredArgsConstructor
public class CellulantCheckoutController {

    private final CellulantCheckoutService checkoutService;

    @PostMapping("/checkout-link")
    public ResponseEntity<CheckoutLinkResponse> createCheckoutLink(@Valid @RequestBody CheckoutLinkRequest request) {
        return ResponseEntity.ok(checkoutService.createCheckoutLink(request));
    }
}
