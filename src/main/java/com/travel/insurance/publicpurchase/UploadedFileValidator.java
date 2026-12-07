package com.travel.insurance.publicpurchase;

import com.travel.insurance.document.DocumentTooLargeException;
import com.travel.insurance.document.UnsupportedDocumentTypeException;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Set;

/** Checks an upload by size and by its leading bytes (never by file name or the client's content type). */
@Component
public class UploadedFileValidator {

    static final long MAX_BYTES = 5L * 1024 * 1024;

    public static final String JPEG = "image/jpeg";
    public static final String PNG = "image/png";
    public static final String PDF = "application/pdf";

    /** Returns the file's bytes once it is non-empty, within the limit and one of {@code allowed}. */
    public ValidatedFile validate(MultipartFile file, String label, Set<String> allowed) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException(label + " is required");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new DocumentTooLargeException(label + " must be 5 MB or smaller");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read " + label);
        }
        String detected = detect(content);
        if (detected == null || !allowed.contains(detected)) {
            throw new UnsupportedDocumentTypeException(label + " must be one of " + allowed);
        }
        return new ValidatedFile(content, detected);
    }

    private static String detect(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return JPEG;
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
            return PNG;
        }
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') {
            return PDF;
        }
        return null;
    }

    public record ValidatedFile(byte[] content, String contentType) {

        public String extension() {
            return switch (contentType) {
                case JPEG -> "jpg";
                case PNG -> "png";
                default -> "pdf";
            };
        }
    }
}
