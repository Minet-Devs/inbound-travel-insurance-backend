package com.travel.insurance.otp;

import com.travel.insurance.otp.dto.OtpListItemResponse;
import com.travel.insurance.otp.dto.SendOtpRequest;
import com.travel.insurance.otp.dto.VerifyOtpRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface OtpService {

    void send(SendOtpRequest request);

    void verify(VerifyOtpRequest request);

    /** All OTPs (including used/superseded), newest first. Page size/number honoured; sort is fixed. */
    Page<OtpListItemResponse> list(Pageable pageable);
}
