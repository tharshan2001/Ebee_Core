package com.ebee.common.upload;

import com.ebee.common.port.StoragePort;
import com.ebee.common.service.ImageConversionService;
import com.ebee.common.service.MinioService;
import com.ebee.profile.ProfileService;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A file that can't be used says so, instead of "Something went wrong". */
@Transactional
class UploadedPicturesTest extends RealDatabaseTest {

    @MockBean private StoragePort storage;
    @Autowired private ProfileService profiles;

    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static MockMultipartFile file(String name, String type, byte[] bytes) {
        return new MockMultipartFile("file", name, type, bytes);
    }

    @Test
    void aDamagedPictureIsExplained() throws IOException {
        MinioService uploads = new MinioService(null, null, new ImageConversionService());
        byte[] cutOff = Arrays.copyOf(png(), 60);
        for (byte[] damaged : new byte[][]{"not a picture".getBytes(), cutOff}) {
            for (String type : new String[]{"image/png", "image/jpeg", "image/webp"}) {
                assertThatThrownBy(() -> uploads.uploadFile(file("photo.png", type, damaged), "products/x", "x"))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageContaining("damaged");
            }
        }
    }

    @Test
    void aProfilePhotoMustBeAPicture() {
        assertThatThrownBy(() -> profiles.uploadPhoto(admin.getEmail(), file("me.pdf", "application/pdf", new byte[]{1})))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Choose a picture");
        verify(storage, never()).uploadFile(any(), anyString(), anyString());
    }

    @Test
    void aRefusedProfilePhotoLeavesTheOldOne() throws IOException {
        admin.setProfilePictureUrl("old.webp");
        userRepository.save(admin);
        when(storage.uploadFile(any(), anyString(), anyString())).thenThrow(new IllegalArgumentException("damaged"));

        assertThatThrownBy(() -> profiles.uploadPhoto(admin.getEmail(), file("me.png", "image/png", png())));

        verify(storage, never()).deleteFile(anyString());
        assertThat(admin.getProfilePictureUrl()).isEqualTo("old.webp");
    }
}
