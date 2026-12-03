package com.platform.modules.custom.service;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** 将当前设计的画布缩略图限制为安全且小型的 PNG. */
public final class DesignPreview {
    private static final int MAX_BYTES = 128 * 1024;
    private static final int MAX_SIDE = 512;
    private static final int THUMBNAIL_SIDE = 56;

    /** 详情预览与同来源的小型列表预览. */
    public record Images(String detail, String thumbnail) {}

    /** 工具类不允许实例化. */
    private DesignPreview() {}

    /** 拒绝链接和非 PNG 输入, 解码尺寸受限并重新编码以去掉元数据. */
    public static Images prepare(String encoded) {
        if (encoded == null || encoded.isBlank()) return new Images(null, null);
        if (encoded.length() > 4 * ((MAX_BYTES + 2) / 3)) {
            throw new IllegalArgumentException("作品预览过大，请重新生成");
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length > MAX_BYTES) throw new IllegalArgumentException();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new IOException();
                var reader = readers.next();
                try {
                    if (!"png".equalsIgnoreCase(reader.getFormatName())) throw new IOException();
                    reader.setInput(input, true, true);
                    if (reader.getWidth(0) > MAX_SIDE || reader.getHeight(0) > MAX_SIDE) {
                        throw new IOException();
                    }
                    BufferedImage image = reader.read(0);
                    return new Images(encode(image), encode(thumbnail(image)));
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | IllegalArgumentException error) {
            throw new IllegalArgumentException("作品预览格式或尺寸无效，请重新生成");
        }
    }

    /** 缩小列表图片, 保留比例并限制一次读取多条申请的传输体积. */
    private static BufferedImage thumbnail(BufferedImage image) {
        double scale = Math.min(1, (double) THUMBNAIL_SIDE / Math.max(image.getWidth(), image.getHeight()));
        int width = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(image.getHeight() * scale));
        var result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = result.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, width, height, new Color(244, 239, 235), null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    /** 重新编码已校验图像, 避免保留原始元数据. */
    private static String encode(BufferedImage image) throws IOException {
        var output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", output) || output.size() > MAX_BYTES) throw new IOException();
        return Base64.getEncoder().encodeToString(output.toByteArray());
    }
}
