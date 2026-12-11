package com.ebee.common.service;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class ImageConversionServiceTest {

    private final ImageConversionService service = new ImageConversionService();

    private static byte[] image(int width, int height, int type, String format) throws IOException {
        BufferedImage image = new BufferedImage(width, height, type);
        Random random = new Random(1);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, random.nextInt());
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    private static BufferedImage read(byte[] bytes) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    /** Adds an EXIF block saying how the camera was held. */
    private static byte[] withOrientation(byte[] jpeg, int orientation) {
        ByteBuffer exif = ByteBuffer.allocate(36);
        exif.putShort((short) 0xFFE1).putShort((short) 34).put("Exif\0\0".getBytes());
        exif.put("MM".getBytes()).putShort((short) 42).putInt(8);
        exif.putShort((short) 1).putShort((short) 0x0112).putShort((short) 3).putInt(1)
                .putShort((short) orientation).putShort((short) 0).putInt(0);
        return ByteBuffer.allocate(jpeg.length + 36).put(jpeg, 0, 2).put(exif.array())
                .put(jpeg, 2, jpeg.length - 2).array();
    }

    @Test
    void shrinksAndWritesWebP() throws IOException {
        byte[] original = image(1600, 800, BufferedImage.TYPE_INT_RGB, "png");

        byte[] webp = service.convertToWebP(original, 1200);

        assertThat(new String(webp, 8, 4)).isEqualTo("WEBP");
        assertThat(webp.length).isLessThan(original.length);
        assertThat(read(webp).getWidth()).isEqualTo(1200);
        assertThat(read(webp).getHeight()).isEqualTo(600);
    }

    @Test
    void keepsTransparency() throws IOException {
        byte[] webp = service.convertToWebP(image(300, 300, BufferedImage.TYPE_INT_ARGB, "png"), 1200);

        assertThat(read(webp).getColorModel().hasAlpha()).isTrue();
    }

    @Test
    void turnsAPhotoTakenSidewaysUpright() throws IOException {
        byte[] sideways = withOrientation(image(400, 200, BufferedImage.TYPE_INT_RGB, "jpg"), 6);

        BufferedImage result = read(service.convertToWebP(sideways, 100));

        assertThat(result.getWidth()).isEqualTo(50);
        assertThat(result.getHeight()).isEqualTo(100);
    }
}
