package com.travel.insurance.publicpurchase.scan;

import com.travel.insurance.config.PublicPurchaseProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Runs the {@code tesseract} command-line tool on one image. The CLI is used rather than a JNI binding because it
 * only needs the {@code tesseract-ocr} package in the runtime image. Output is restricted to the characters an MRZ
 * can contain, and at most {@code max-concurrent} processes run at once.
 */
@Slf4j
@Component
public class TesseractCliOcrEngine implements OcrEngine {

    static final String MRZ_CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789<";
    private static final long MAX_WAIT_FOR_SLOT_SECONDS = 10;

    private final PublicPurchaseProperties.Ocr properties;
    private final Semaphore slots;

    public TesseractCliOcrEngine(PublicPurchaseProperties properties) {
        this.properties = properties.getOcr();
        this.slots = new Semaphore(Math.max(1, this.properties.getMaxConcurrent()), true);
    }

    @Override
    public String readText(BufferedImage image) {
        boolean acquired = false;
        Path file = null;
        try {
            acquired = slots.tryAcquire(MAX_WAIT_FOR_SLOT_SECONDS, TimeUnit.SECONDS);
            if (!acquired) {
                throw new PassportScanUnavailableException("Passport scanning is busy; please try again");
            }
            file = Files.createTempFile("passport-scan-", ".png");
            ImageIO.write(image, "png", file.toFile());
            return run(file);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PassportScanUnavailableException("Passport scanning was interrupted", e);
        } catch (IOException e) {
            throw new PassportScanUnavailableException("Passport scanning is unavailable", e);
        } finally {
            if (acquired) {
                slots.release();
            }
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    log.warn("Could not delete temporary scan file {}", file);
                }
            }
        }
    }

    private String run(Path file) throws IOException, InterruptedException {
        List<String> command = List.of(properties.getTesseractPath(), file.toString(), "stdout",
                "--psm", "6", "-l", "eng",
                "-c", "tessedit_char_whitelist=" + MRZ_CHARACTERS,
                "-c", "load_system_dawg=0", "-c", "load_freq_dawg=0");
        Process process = new ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            String output;
            try (InputStream in = process.getInputStream()) {
                // Read on this thread; the timeout below kills the process, which closes the stream.
                Thread watchdog = Thread.startVirtualThread(() -> killAfterTimeout(process));
                try {
                    output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                } finally {
                    watchdog.interrupt();
                }
            }
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new PassportScanUnavailableException("Passport scanning failed");
            }
            return output;
        } finally {
            kill(process);
        }
    }

    /** Kills the process and anything it spawned, since a surviving child would keep the output pipe open. */
    private static void kill(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private void killAfterTimeout(Process process) {
        try {
            if (!process.waitFor(properties.getTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("Tesseract exceeded {}; killing it", properties.getTimeout());
                kill(process);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
