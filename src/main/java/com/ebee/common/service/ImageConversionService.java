package com.ebee.common.service;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.exif.ExifIFD0Directory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Set;

/** Shrinks uploaded photos and re-encodes them as WebP. */
@Slf4j
@Service
public class ImageConversionService {

    // GIF is left alone: re-encoding would drop its animation.
    private static final Set<String> CONVERTIBLE = Set.of("image/jpeg", "image/png", "image/webp");

    private static final float WEBP_QUALITY = 0.8f;

    public boolean isImage(String contentType) {
        return contentType != null && CONVERTIBLE.contains(contentType);
    }

    /**
     * WebP bytes with the longer side at most {@code maxEdge} pixels, or null when the original
     * should be kept: it is already smaller, or WebP cannot be written on this machine.
     */
    public byte[] convertToWebP(byte[] original, int maxEdge) throws IOException {
        BufferedImage image = read(original);
        int orientation = orientation(original);
        boolean oversized = Math.max(image.getWidth(), image.getHeight()) > maxEdge;
        try {
            byte[] webp = encode(upright(shrink(image, maxEdge), orientation));
            return oversized || webp.length < original.length ? webp : null;
        } catch (LinkageError e) {
            log.error("WebP library did not load, keeping the original image", e);
            return null;
        }
    }

    /** A damaged picture fails in many ways inside the readers; to the person it is one thing. */
    private BufferedImage read(byte[] original) {
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(original));
        } catch (IOException | RuntimeException e) {
            log.info("Picture refused: {}", e.toString());
            image = null;
        }
        if (image == null) {
            throw new IllegalArgumentException("This picture is damaged and can't be opened. Choose another one.");
        }
        return image;
    }

    private byte[] encode(BufferedImage image) throws IOException {
        var writers = ImageIO.getImageWritersByMIMEType("image/webp");
        if (!writers.hasNext()) {
            log.warn("No WebP writer available, keeping the original image");
            throw new IOException("No WebP writer available");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionType("Lossy");
            param.setCompressionQuality(WEBP_QUALITY);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    /** Halves repeatedly before the last step, which keeps fine detail from breaking up. */
    private BufferedImage shrink(BufferedImage image, int maxEdge) {
        double scale = Math.min(1d, (double) maxEdge / Math.max(image.getWidth(), image.getHeight()));
        int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
        BufferedImage current = image;
        do {
            int w = Math.max(width, current.getWidth() / 2);
            int h = Math.max(height, current.getHeight() / 2);
            BufferedImage next = canvas(current, w, h);
            Graphics2D g = next.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(current, 0, 0, w, h, null);
            g.dispose();
            current = next;
        } while (current.getWidth() != width || current.getHeight() != height);
        return current;
    }

    /** Applies the camera's EXIF orientation (1 to 8) to the pixels. */
    private BufferedImage upright(BufferedImage image, int orientation) {
        int w = image.getWidth();
        int h = image.getHeight();
        AffineTransform turn = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w);
            default -> null;
        };
        if (turn == null) {
            return image;
        }
        BufferedImage turned = orientation >= 5 ? canvas(image, h, w) : canvas(image, w, h);
        Graphics2D g = turned.createGraphics();
        g.drawImage(image, turn, null);
        g.dispose();
        return turned;
    }

    private BufferedImage canvas(BufferedImage like, int width, int height) {
        return new BufferedImage(width, height,
                like.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
    }

    private int orientation(byte[] original) {
        try {
            var exif = ImageMetadataReader.readMetadata(new ByteArrayInputStream(original))
                    .getFirstDirectoryOfType(ExifIFD0Directory.class);
            return exif != null && exif.containsTag(ExifIFD0Directory.TAG_ORIENTATION)
                    ? exif.getInt(ExifIFD0Directory.TAG_ORIENTATION) : 1;
        } catch (Exception e) {
            return 1;
        }
    }
}
