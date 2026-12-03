package com.platform.modules.custom.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** 预览只接受小型 PNG, 阻止外链、损坏图片和超大解码请求. */
class DesignPreviewTest {
    /** 核对真实 PNG 且拒绝异常尺寸及外部地址. */
    @Test
    void acceptsOnlyBoundedPng() throws IOException {
        var result = DesignPreview.prepare(png(64));
        assertNotNull(result.detail());
        assertEquals(56, ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(result.thumbnail()))).getWidth());
        assertThrows(IllegalArgumentException.class, () -> DesignPreview.prepare(png(513)));
        assertThrows(IllegalArgumentException.class, () -> DesignPreview.prepare("https://example.test/picture.png"));
        assertThrows(IllegalArgumentException.class, () -> DesignPreview.prepare("dGVzdA=="));
    }

    /** 生成内存 PNG, 不读取实物或用户照片. */
    private static String png(int side) throws IOException {
        var stream = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB), "png", stream);
        return Base64.getEncoder().encodeToString(stream.toByteArray());
    }
}
