package com.travel.insurance.publicpurchase.scan;

import org.springframework.web.multipart.MultipartFile;

public interface PassportScanService {

    /**
     * Reads the MRZ from an uploaded passport page (JPEG, PNG or PDF, up to 5 MB). Nothing is stored.
     *
     * @throws TooManyScansException            when {@code clientKey} has used up its scans for the minute
     * @throws PassportScanUnavailableException when the OCR engine cannot run
     */
    PassportScanResponse scan(MultipartFile passportBioPage, String clientKey);
}
