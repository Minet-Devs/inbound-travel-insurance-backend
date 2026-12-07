package com.travel.insurance.publicpurchase.scan;

import com.travel.insurance.config.PublicPurchaseProperties;
import com.travel.insurance.publicpurchase.UploadedFileValidator;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PassportScanServiceImplTest {

    private static final String L1 = "P<UTOERIKSSON<<ANNA<MARIA<<<<<<<<<<<<<<<<<<<";
    private static final String L2 = "L898902C36UTO7408122F1204159ZE184226B<<<<<10";

    private final List<BufferedImage> seen = new ArrayList<>();

    private PassportScanServiceImpl service(Function<Integer, String> ocrByCall, int maxScans) {
        PublicPurchaseProperties properties = new PublicPurchaseProperties();
        properties.getOcr().setMaxScansPerMinute(maxScans);
        int[] call = {0};
        OcrEngine engine = image -> {
            seen.add(image);
            return ocrByCall.apply(call[0]++);
        };
        return new PassportScanServiceImpl(new UploadedFileValidator(), new PassportImageLoader(), engine,
                new ScanRateLimiter(properties));
    }

    private static byte[] png() throws Exception {
        BufferedImage image = new BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static MockMultipartFile upload(byte[] bytes) {
        return new MockMultipartFile("passportBioPage", "p.png", "image/png", bytes);
    }

    @Test
    void returnsTheParsedMrzAndStopsAtTheFirstValidCrop() throws Exception {
        PassportScanResponse response = service(i -> L1 + "\n" + L2, 10).scan(upload(png()), "ip");

        assertThat(response.found()).isTrue();
        assertThat(response.valid()).isTrue();
        assertThat(response.documentNumber()).isEqualTo("L898902C3");
        assertThat(response.dateOfBirth()).isEqualTo(LocalDate.of(1974, 8, 12));
        assertThat(response.surname()).isEqualTo("ERIKSSON");
        assertThat(response.mrz()).isEqualTo(L1 + "\n" + L2);
        assertThat(seen).hasSize(1);
    }

    @Test
    void triesTheNextCropWhenTheFirstIsUnreadable() throws Exception {
        PassportScanResponse response = service(i -> i == 0 ? "noise" : L1 + "\n" + L2, 10)
                .scan(upload(png()), "ip");

        assertThat(response.valid()).isTrue();
        assertThat(seen).hasSize(2);
    }

    @Test
    void keepsAPartialReadingWhenNoCropIsFullyValid() throws Exception {
        String badDob = "L898902C36UTO7408123F1204159ZE184226B<<<<<10"; // DOB check digit wrong
        PassportScanResponse response = service(i -> L1 + "\n" + badDob, 10).scan(upload(png()), "ip");

        assertThat(response.found()).isTrue();
        assertThat(response.valid()).isFalse();
        assertThat(response.documentNumber()).isEqualTo("L898902C3");
        assertThat(seen).hasSize(PassportImageLoader.CROP_FRACTIONS.length);
    }

    @Test
    void reportsNotFoundWhenNothingLooksLikeAnMrz() throws Exception {
        PassportScanResponse response = service(i -> "nothing here", 10).scan(upload(png()), "ip");

        assertThat(response.found()).isFalse();
        assertThat(response.mrz()).isNull();
    }

    @Test
    void rejectsFilesThatAreNotImagesOrPdfs() {
        assertThatThrownBy(() -> service(i -> "", 10).scan(upload("hello".getBytes()), "ip"))
                .isInstanceOf(com.travel.insurance.document.UnsupportedDocumentTypeException.class);
        assertThat(seen).isEmpty();
    }

    @Test
    void rejectsAnEmptyUpload() {
        assertThatThrownBy(() -> service(i -> "", 10).scan(upload(new byte[0]), "ip"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsACorruptImage() {
        byte[] fakePng = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        assertThatThrownBy(() -> service(i -> "", 10).scan(upload(fakePng), "ip"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void enforcesThePerClientRateLimit() throws Exception {
        PassportScanServiceImpl service = service(i -> L1 + "\n" + L2, 1);
        service.scan(upload(png()), "ip");

        assertThatThrownBy(() -> service.scan(upload(png()), "ip")).isInstanceOf(TooManyScansException.class);
    }

    @Test
    void rendersTheFirstPageOfAPdf() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (var doc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            doc.save(out);
        }
        PassportScanResponse response = service(i -> L1 + "\n" + L2, 10)
                .scan(new MockMultipartFile("passportBioPage", "p.pdf", "application/pdf", out.toByteArray()), "ip");

        assertThat(response.valid()).isTrue();
    }
}
