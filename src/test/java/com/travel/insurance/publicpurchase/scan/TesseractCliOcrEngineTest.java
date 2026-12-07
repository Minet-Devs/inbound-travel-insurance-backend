package com.travel.insurance.publicpurchase.scan;

import com.travel.insurance.config.PublicPurchaseProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uses small shell scripts in place of the real tesseract binary. */
class TesseractCliOcrEngineTest {

    private static final BufferedImage IMAGE = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);

    @TempDir
    Path dir;

    private TesseractCliOcrEngine engine(String path, Duration timeout) {
        PublicPurchaseProperties properties = new PublicPurchaseProperties();
        properties.getOcr().setTesseractPath(path);
        properties.getOcr().setTimeout(timeout);
        return new TesseractCliOcrEngine(properties);
    }

    private String script(String body) throws Exception {
        Path file = dir.resolve("fake-tesseract-" + System.nanoTime() + ".sh");
        Files.writeString(file, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return file.toString();
    }

    @Test
    void returnsWhatTesseractPrintsAndPassesTheMrzOptions() throws Exception {
        Path args = dir.resolve("args.txt");
        String path = script("echo \"$@\" > " + args + "\necho 'P<UTOERIKSSON'");

        String text = engine(path, Duration.ofSeconds(5)).readText(IMAGE);

        assertThat(text).contains("P<UTOERIKSSON");
        String passed = Files.readString(args);
        assertThat(passed).contains("stdout", "--psm 6", "tessedit_char_whitelist=" + TesseractCliOcrEngine.MRZ_CHARACTERS);
    }

    @Test
    void reportsUnavailableWhenTheBinaryIsMissing() {
        assertThatThrownBy(() -> engine(dir.resolve("missing").toString(), Duration.ofSeconds(5)).readText(IMAGE))
                .isInstanceOf(PassportScanUnavailableException.class);
    }

    @Test
    void reportsUnavailableWhenTesseractFails() throws Exception {
        String path = script("exit 1");

        assertThatThrownBy(() -> engine(path, Duration.ofSeconds(5)).readText(IMAGE))
                .isInstanceOf(PassportScanUnavailableException.class);
    }

    @Test
    void killsATesseractRunThatExceedsTheTimeout() throws Exception {
        String path = script("sleep 30");
        long start = System.nanoTime();

        assertThatThrownBy(() -> engine(path, Duration.ofMillis(300)).readText(IMAGE))
                .isInstanceOf(PassportScanUnavailableException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }
}
