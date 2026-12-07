package com.travel.insurance.publicpurchase.scan;

import java.awt.image.BufferedImage;

/** Reads the text in an image. Implementations throw {@link PassportScanUnavailableException} when they cannot run. */
public interface OcrEngine {

    String readText(BufferedImage image);
}
