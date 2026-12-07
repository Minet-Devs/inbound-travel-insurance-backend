package com.travel.insurance.publicpurchase;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackAck;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackPayload;
import com.travel.insurance.publicpurchase.dto.EtaCheckRequest;
import com.travel.insurance.publicpurchase.dto.EtaCheckResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStartResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStatusResponse;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationRequest;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationResponse;
import com.travel.insurance.publicpurchase.scan.PassportScanResponse;
import com.travel.insurance.publicpurchase.scan.PassportScanService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

/** Unauthenticated endpoints behind the visitor self-purchase page (permitted in {@code SecurityConfig}). */
@Slf4j
@RestController
@RequestMapping("/api/v1/public/purchase")
@RequiredArgsConstructor
public class PublicPurchaseController {

    private final PublicPurchaseService purchaseService;
    private final PassportScanService passportScanService;
    private final ObjectMapper objectMapper;

    @PostMapping("/eta-check")
    public ResponseEntity<EtaCheckResponse> checkEta(@Valid @RequestBody EtaCheckRequest request) {
        return ResponseEntity.ok(purchaseService.checkEta(request));
    }

    /** Reads the passport's MRZ so the form can be pre-filled; nothing is stored. */
    @PostMapping(value = "/passport-scan", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PassportScanResponse> scanPassport(
            @RequestPart("passportBioPage") MultipartFile passportBioPage, HttpServletRequest request) {
        return ResponseEntity.ok(passportScanService.scan(passportBioPage, request.getRemoteAddr()));
    }

    @PostMapping(value = "/applications", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PurchaseApplicationResponse> createApplication(
            @Valid @RequestPart("application") PurchaseApplicationRequest application,
            @RequestPart("passportBioPage") MultipartFile passportBioPage,
            @RequestPart("facePhoto") MultipartFile facePhoto) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(purchaseService.createApplication(application, passportBioPage, facePhoto));
    }

    @PostMapping("/applications/{applicationId}/payment")
    public ResponseEntity<PaymentStartResponse> startPayment(@PathVariable UUID applicationId) {
        return ResponseEntity.ok(purchaseService.startPayment(applicationId));
    }

    @GetMapping("/applications/{applicationId}/payment-status")
    public ResponseEntity<PaymentStatusResponse> paymentStatus(@PathVariable UUID applicationId) {
        return ResponseEntity.ok(purchaseService.getPaymentStatus(applicationId));
    }

    /** Called by Cellulant, not the browser; the body is parsed here so the raw text can be kept for audit. */
    @PostMapping("/payments/callback")
    public ResponseEntity<CellulantCallbackAck> cellulantCallback(@RequestBody(required = false) String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        CellulantCallbackPayload payload;
        try {
            payload = objectMapper.readValue(rawBody, CellulantCallbackPayload.class);
        } catch (JsonProcessingException e) {
            log.warn("Cellulant callback payload could not be parsed: {}", e.getOriginalMessage());
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(purchaseService.handleCallback(rawBody, payload));
    }
}
