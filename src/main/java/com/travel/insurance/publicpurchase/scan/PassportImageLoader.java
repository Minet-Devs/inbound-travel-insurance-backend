package com.travel.insurance.publicpurchase.scan;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Turns an uploaded passport page (JPEG, PNG or the first page of a PDF) into grayscale crops of its lower part,
 * where the MRZ sits, scaled up and contrast-stretched for OCR. Several crops are produced because the MRZ's
 * share of the page varies with how the photo was framed.
 */
@Component
public class PassportImageLoader {

    /** Decoding limit, to refuse decompression bombs. */
    static final long MAX_PIXELS = 40_000_000L;
    private static final int PDF_DPI = 300;
    private static final int TARGET_WIDTH = 2200;
    /** Share of the page height kept from the bottom, tried in order. */
    static final double[] CROP_FRACTIONS = {0.40, 0.28, 0.20};

    public BufferedImage load(byte[] content, boolean pdf) {
        try {
            BufferedImage image = pdf ? renderFirstPage(content) : decode(content);
            if (image == null) {
                throw new IllegalArgumentException("The file could not be read as an image");
            }
            return image;
        } catch (IOException e) {
            throw new IllegalArgumentException("The file could not be read as an image");
        }
    }

    /** Candidate crops of the MRZ area, most generous first. */
    public List<BufferedImage> mrzCandidates(BufferedImage page) {
        List<BufferedImage> candidates = new ArrayList<>();
        for (double fraction : CROP_FRACTIONS) {
            int height = Math.max(1, (int) Math.round(page.getHeight() * fraction));
            BufferedImage crop = page.getSubimage(0, page.getHeight() - height, page.getWidth(), height);
            candidates.add(enhance(crop));
        }
        return candidates;
    }

    private static BufferedImage decode(byte[] content) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) {
                    throw new IllegalArgumentException("The image is too large to scan");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage renderFirstPage(byte[] content) throws IOException {
        try (PDDocument document = Loader.loadPDF(content)) {
            if (document.getNumberOfPages() == 0) {
                return null;
            }
            var box = document.getPage(0).getMediaBox();
            double scale = PDF_DPI / 72.0;
            if (box.getWidth() * scale * box.getHeight() * scale > MAX_PIXELS) {
                throw new IllegalArgumentException("The PDF page is too large to scan");
            }
            return new PDFRenderer(document).renderImageWithDPI(0, PDF_DPI);
        }
    }

    /** Grayscale, scaled to a fixed width, with the tonal range stretched to full black-to-white. */
    private static BufferedImage enhance(BufferedImage source) {
        int width = TARGET_WIDTH;
        int height = Math.max(1, (int) Math.round(source.getHeight() * (width / (double) source.getWidth())));
        BufferedImage gray = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.drawImage(source, 0, 0, width, height, null);
        g.dispose();

        int[] histogram = new int[256];
        var raster = gray.getRaster();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                histogram[raster.getSample(x, y, 0)]++;
            }
        }
        long total = (long) width * height;
        int low = percentile(histogram, total, 0.02);
        int high = Math.max(low + 1, percentile(histogram, total, 0.98));
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int v = (raster.getSample(x, y, 0) - low) * 255 / (high - low);
                raster.setSample(x, y, 0, Math.max(0, Math.min(255, v)));
            }
        }
        return gray;
    }

    private static int percentile(int[] histogram, long total, double fraction) {
        long target = (long) (total * fraction);
        long seen = 0;
        for (int level = 0; level < 256; level++) {
            seen += histogram[level];
            if (seen >= target) {
                return level;
            }
        }
        return 255;
    }
}
