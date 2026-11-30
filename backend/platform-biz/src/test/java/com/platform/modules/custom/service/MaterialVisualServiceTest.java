package com.platform.modules.custom.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** 检查受控模型容器及外部资源限制. */
class MaterialVisualServiceTest {
    /** 允许内嵌模型, 拒绝会触发外部或跨域资源加载的图片地址. */
    @Test
    void onlyAcceptsEmbeddedGlbResources() {
        String header =
                "{\"asset\":{\"version\":\"2.0\"},\"meshes\":[{}],\"buffers\":[{\"byteLength\":4}]";
        assertDoesNotThrow(() -> MaterialVisualService.validateGlb(glb(header + "}")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        MaterialVisualService.validateGlb(
                                glb(
                                        header
                                                + ",\"images\":[{\"uri\":\"https://example.test/image.png\"}]}")));
        byte[] broken = glb(header + "}");
        broken[8] = 0;
        assertThrows(
                IllegalArgumentException.class, () -> MaterialVisualService.validateGlb(broken));
    }

    /** 构造最小的内嵌 GLB 容器以隔离二进制边界验证. */
    private static byte[] glb(String json) {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        int aligned = (data.length + 3) / 4 * 4;
        var result = ByteBuffer.allocate(28 + aligned + 4).order(ByteOrder.LITTLE_ENDIAN);
        result.putInt(0x46546c67).putInt(2).putInt(result.capacity());
        result.putInt(aligned).putInt(0x4e4f534a).put(data);
        while (result.position() < 20 + aligned) {
            result.put((byte) ' ');
        }
        return result.putInt(4).putInt(0x004e4942).putInt(0).array();
    }
}
