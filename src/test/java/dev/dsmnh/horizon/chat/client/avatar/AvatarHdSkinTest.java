package dev.dsmnh.horizon.chat.client.avatar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.junit.Test;

/** 高清皮肤头像按逻辑像素区域缩小，不能直接按 64×64 的固定坐标取样。 */
public class AvatarHdSkinTest {

    @Test
    public void hdModernFaceIsAveragedAndHatStillBlends() throws Exception {
        int scale = 16; // 1024×1024 现代高清皮肤
        int size = 64 * scale;
        BufferedImage source = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        // 整个脸底层填红，再在第一个逻辑像素的 16×16 区域里改一个蓝像素。
        for (int y = 8 * scale; y < 16 * scale; y++) {
            for (int x = 8 * scale; x < 16 * scale; x++) source.setRGB(x, y, 0xFFFF0000);
        }
        source.setRGB(8 * scale, 8 * scale, 0xFF0000FF);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(source, "png", out);
        BufferedImage face = AvatarTextureCache.faceFromPng(out.toByteArray());
        assertNotNull(face);
        assertEquals(8, face.getWidth());
        assertEquals(8, face.getHeight());
        int expectedRed = (255 * 255) / 256;
        int expectedBlue = 255 / 256;
        assertEquals(0xFF000000 | expectedRed << 16 | expectedBlue, face.getRGB(0, 0));
        assertEquals(0xFFFF0000, face.getRGB(1, 0));
    }

    @Test
    public void hdLegacyFaceUsesScaledCoordinatesWithoutModernHat() throws Exception {
        int scale = 16; // 1024×512 旧版两倍宽高比高清皮肤
        BufferedImage source = new BufferedImage(64 * scale, 32 * scale, BufferedImage.TYPE_INT_ARGB);
        for (int y = 8 * scale; y < 16 * scale; y++) {
            for (int x = 8 * scale; x < 16 * scale; x++) source.setRGB(x, y, 0xFF336699);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(source, "png", out);
        BufferedImage face = AvatarTextureCache.faceFromPng(out.toByteArray());
        assertNotNull(face);
        assertEquals(0xFF336699, face.getRGB(0, 0));
        assertEquals(0xFF336699, face.getRGB(7, 7));
    }
}
