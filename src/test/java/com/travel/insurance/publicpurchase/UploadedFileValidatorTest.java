package com.travel.insurance.publicpurchase;

import com.travel.insurance.document.DocumentTooLargeException;
import com.travel.insurance.document.UnsupportedDocumentTypeException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadedFileValidatorTest {

    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0};
    private static final byte[] PDF = "%PDF-1.7 body".getBytes();

    private final UploadedFileValidator validator = new UploadedFileValidator();

    private static MockMultipartFile file(byte[] content, String claimedType) {
        return new MockMultipartFile("f", "name.bin", claimedType, content);
    }

    @Test
    void detectsTypeFromContentNotFromTheClaimedContentType() {
        var allowed = Set.of(UploadedFileValidator.JPEG, UploadedFileValidator.PNG, UploadedFileValidator.PDF);

        assertThat(validator.validate(file(JPEG, "application/pdf"), "File", allowed).contentType())
                .isEqualTo(UploadedFileValidator.JPEG);
        assertThat(validator.validate(file(PNG, "image/jpeg"), "File", allowed).extension()).isEqualTo("png");
        assertThat(validator.validate(file(PDF, "image/png"), "File", allowed).extension()).isEqualTo("pdf");
    }

    @Test
    void rejectsATypeThatIsNotAllowedForTheField() {
        assertThatThrownBy(() -> validator.validate(file(PDF, "application/pdf"), "Face photo",
                Set.of(UploadedFileValidator.JPEG, UploadedFileValidator.PNG)))
                .isInstanceOf(UnsupportedDocumentTypeException.class);
    }

    @Test
    void rejectsUnrecognisedContent() {
        assertThatThrownBy(() -> validator.validate(file("hello".getBytes(), "image/jpeg"), "File",
                Set.of(UploadedFileValidator.JPEG)))
                .isInstanceOf(UnsupportedDocumentTypeException.class);
    }

    @Test
    void rejectsMissingOrEmptyFiles() {
        assertThatThrownBy(() -> validator.validate(null, "Face photo", Set.of(UploadedFileValidator.JPEG)))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Face photo is required");
        assertThatThrownBy(() -> validator.validate(file(new byte[0], "image/jpeg"), "Face photo",
                Set.of(UploadedFileValidator.JPEG))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsFilesOverFiveMegabytes() {
        byte[] big = new byte[(int) UploadedFileValidator.MAX_BYTES + 1];
        System.arraycopy(JPEG, 0, big, 0, JPEG.length);
        assertThatThrownBy(() -> validator.validate(file(big, "image/jpeg"), "Face photo",
                Set.of(UploadedFileValidator.JPEG))).isInstanceOf(DocumentTooLargeException.class);
    }
}
