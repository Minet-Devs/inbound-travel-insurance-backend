package com.travel.insurance.publicpurchase;

import com.travel.insurance.publicpurchase.dto.CellulantCallbackAck;
import com.travel.insurance.publicpurchase.dto.CellulantCallbackPayload;
import com.travel.insurance.publicpurchase.dto.EtaCheckRequest;
import com.travel.insurance.publicpurchase.dto.EtaCheckResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStartResponse;
import com.travel.insurance.publicpurchase.dto.PaymentStatusResponse;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationRequest;
import com.travel.insurance.publicpurchase.dto.PurchaseApplicationResponse;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

public interface PublicPurchaseService {

    EtaCheckResponse checkEta(EtaCheckRequest request);

    /** Validates and stores a purchase: a {@code PENDING} visitor plus the application awaiting payment. */
    PurchaseApplicationResponse createApplication(PurchaseApplicationRequest request,
                                                  MultipartFile passportBioPage, MultipartFile facePhoto);

    /** Starts (or restarts) a Cellulant checkout for an unpaid application. */
    PaymentStartResponse startPayment(UUID applicationId);

    PaymentStatusResponse getPaymentStatus(UUID applicationId);

    /** Handles Tingg's payment notification; idempotent, and never trusts the payload on its own. */
    CellulantCallbackAck handleCallback(String rawBody, CellulantCallbackPayload payload);

    /** Expires unpaid applications past their deadline and releases the visitors' quota; returns how many. */
    int expireOverdueApplications();
}
