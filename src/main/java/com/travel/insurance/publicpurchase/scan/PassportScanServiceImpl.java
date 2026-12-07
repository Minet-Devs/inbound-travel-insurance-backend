package com.travel.insurance.publicpurchase.scan;

import com.travel.insurance.publicpurchase.UploadedFileValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.awt.image.BufferedImage;
import java.util.Optional;
import java.util.Set;

/**
 * Tries each MRZ-area crop of the page with the OCR engine until one parses into a check-digit-valid MRZ;
 * otherwise returns the best partial reading, or "not found". The upload is processed in memory and discarded.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PassportScanServiceImpl implements PassportScanService {

    private final UploadedFileValidator fileValidator;
    private final PassportImageLoader imageLoader;
    private final OcrEngine ocrEngine;
    private final ScanRateLimiter rateLimiter;

    @Override
    public PassportScanResponse scan(MultipartFile passportBioPage, String clientKey) {
        rateLimiter.check(clientKey);
        UploadedFileValidator.ValidatedFile file = fileValidator.validate(passportBioPage, "Passport bio page",
                Set.of(UploadedFileValidator.JPEG, UploadedFileValidator.PNG, UploadedFileValidator.PDF));
        BufferedImage page = imageLoader.load(file.content(), UploadedFileValidator.PDF.equals(file.contentType()));

        MrzResult best = null;
        for (BufferedImage crop : imageLoader.mrzCandidates(page)) {
            Optional<MrzResult> parsed = MrzParser.parse(ocrEngine.readText(crop));
            if (parsed.isPresent()) {
                if (parsed.get().valid()) {
                    best = parsed.get();
                    break;
                }
                if (best == null) {
                    best = parsed.get();
                }
            }
        }
        log.info("Passport scan: found={} valid={}", best != null, best != null && best.valid());
        return best == null ? PassportScanResponse.notFound() : PassportScanResponse.from(best);
    }
}
