package com.platform.modules.custom.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.oss.cloud.UploadFactory;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** 为稳定材料选项管理独立且不可覆盖的视觉资源版本. */
@Service
@RequiredArgsConstructor
public class MaterialVisualService {
    private static final int MAX_MODEL_BYTES = 5 * 1024 * 1024;
    private static final BigDecimal LIMIT_MM = new BigDecimal("3000");
    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    /** 按实际模型坐标记录制作连接点, 坐标单位为毫米. */
    public record Connection(String name, BigDecimal x, BigDecimal y, BigDecimal z) {}

    /** 可视化修订参数, 颜色和反光只影响显示, 不代表实物鉴定. */
    public record Form(
            String template,
            String tint,
            BigDecimal metallic,
            BigDecimal roughness,
            BigDecimal widthMm,
            BigDecimal heightMm,
            BigDecimal depthMm,
            List<Connection> connections,
            Integer reuseRevision) {}

    /** 同一版本包含完整参数和持久资源, 可由设计及生产稳定引用. */
    public record Version(int revision, Form form, String modelUrl) {}

    /** 批量读取由调用方已校验归属的材料资源, 避免逐个读取配置. */
    public Map<Long, Version> latest(Collection<Long> optionIds) {
        if (optionIds.isEmpty()) {
            return Map.of();
        }
        String keys = String.join(",", Collections.nCopies(optionIds.size(), "?"));
        return jdbc.query(
                """
                SELECT v.option_id,v.resource_json FROM CC_MATERIAL_VISUAL_REVISION v
                JOIN (SELECT option_id,MAX(revision) AS revision
                    FROM CC_MATERIAL_VISUAL_REVISION WHERE option_id IN (%s) GROUP BY option_id) r
                ON r.option_id=v.option_id AND r.revision=v.revision
                """
                        .formatted(keys),
                rows -> {
                    Map<Long, Version> result = new LinkedHashMap<>();
                    while (rows.next()) {
                        result.put(
                                rows.getLong("option_id"),
                                JsonContract.read(rows.getString("resource_json"), Version.class));
                    }
                    return result;
                },
                optionIds.toArray());
    }

    /** 最新结果最多返回一页, 可按指定版本读取历史. */
    public List<Version> history(long optionId, Integer revision) {
        if (revision != null && revision < 1) {
            throw new IllegalArgumentException("资源版本无效");
        }
        return jdbc.query(
                """
                SELECT resource_json FROM CC_MATERIAL_VISUAL_REVISION
                WHERE option_id=? AND (? IS NULL OR revision=?)
                ORDER BY revision DESC LIMIT 20
                """,
                (row, index) -> JsonContract.read(row.getString(1), Version.class),
                optionId,
                revision,
                revision);
    }

    /** 上传通过后追加版本, 事务内锁定材料行串行分配版本号. */
    public Version publish(long optionId, Form form, MultipartFile model) throws IOException {
        validate(form);
        String modelUrl = modelUrl(optionId, form, model);
        return transactions.execute(
                status -> {
                    jdbc.queryForObject(
                            "SELECT id FROM CC_COMPONENT_OPTION WHERE id=? FOR UPDATE",
                            Long.class,
                            optionId);
                    int revision =
                            jdbc.queryForObject(
                                    "SELECT COALESCE(MAX(revision),0)+1 FROM"
                                            + " CC_MATERIAL_VISUAL_REVISION WHERE option_id=?",
                                    Integer.class,
                                    optionId);
                    Form fixed =
                            new Form(
                                    form.template(),
                                    form.tint().toUpperCase(Locale.ROOT),
                                    form.metallic(),
                                    form.roughness(),
                                    form.widthMm(),
                                    form.heightMm(),
                                    form.depthMm(),
                                    List.copyOf(form.connections()),
                                    null);
                    Version result = new Version(revision, fixed, modelUrl);
                    jdbc.update(
                            "INSERT INTO"
                                + " CC_MATERIAL_VISUAL_REVISION(option_id,revision,resource_json)"
                                + " VALUES (?,?,?)",
                            optionId,
                            revision,
                            JsonContract.write(result));
                    return result;
                });
    }

    /** 自有模板无需文件, 独立模型必须上传或复用同材料的一份已登记文件. */
    private String modelUrl(long optionId, Form form, MultipartFile model) throws IOException {
        if (!"GLB".equals(form.template())) {
            if (model != null || form.reuseRevision() != null) {
                throw new IllegalArgumentException("参数模型无需独立文件");
            }
            return null;
        }
        if (model == null) {
            if (form.reuseRevision() == null) {
                throw new IllegalArgumentException("请上传 GLB 文件或选择该材料已保存的模型");
            }
            return history(optionId, form.reuseRevision()).stream()
                    .map(Version::modelUrl)
                    .filter(java.util.Objects::nonNull)
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("所选资源版本没有独立模型"));
        }
        if (form.reuseRevision() != null || model.isEmpty() || model.getSize() > MAX_MODEL_BYTES) {
            throw new IllegalArgumentException("请选择一个 5 MB 以内的 GLB 文件");
        }
        byte[] bytes = model.getBytes();
        validateGlb(bytes);
        try (var storage = UploadFactory.build()) {
            return storage.upload(bytes, storage.getModelPath());
        }
    }

    /** 接收包含内部纹理及缓冲区的 GLB 2, 不接受外链资源、脚本扩展或异常容器. */
    static void validateGlb(byte[] bytes) {
        if (bytes.length < 20 || bytes.length > MAX_MODEL_BYTES) {
            throw new IllegalArgumentException("GLB 文件大小无效");
        }
        var binary = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (binary.getInt() != 0x46546c67
                || binary.getInt() != 2
                || binary.getInt() != bytes.length) {
            throw new IllegalArgumentException("请选择有效的 GLB 2 模型");
        }
        int jsonLength = binary.getInt();
        if (binary.getInt() != 0x4e4f534a
                || jsonLength < 2
                || jsonLength % 4 != 0
                || jsonLength > Math.min(binary.remaining(), 1024 * 1024)) {
            throw new IllegalArgumentException("模型描述区无效");
        }
        var document =
                JsonContract.object(
                        new String(bytes, binary.position(), jsonLength, StandardCharsets.UTF_8));
        if (!"2.0".equals(document.path("asset").path("version").asText())
                || !document.path("meshes").isArray()
                || document.path("meshes").isEmpty()
                || document.path("extensionsUsed").size() > 0) {
            throw new IllegalArgumentException("请导出无需扩展的 GLB 2 网格");
        }
        for (String group : List.of("buffers", "images")) {
            for (JsonNode resource : document.path(group)) {
                if (!resource.isObject() || resource.has("uri")) {
                    throw new IllegalArgumentException("模型资源和纹理必须嵌入 GLB 文件");
                }
            }
        }
        binary.position(binary.position() + jsonLength);
        if (binary.remaining() < 8) {
            throw new IllegalArgumentException("GLB 缺少内部二进制数据");
        }
        int length = binary.getInt();
        if (binary.getInt() != 0x004e4942
                || length <= 0
                || length % 4 != 0
                || length != binary.remaining()) {
            throw new IllegalArgumentException("GLB 内部数据区无效");
        }
    }

    /** 校验显示参数及连接点范围, 不推算缺失实际尺寸. */
    private static void validate(Form form) {
        if (form == null
                || form.template() == null
                || !List.of("ROUND", "ELLIPSOID", "GLB").contains(form.template())
                || form.tint() == null
                || !COLOR.matcher(form.tint()).matches()
                || !within(form.metallic(), BigDecimal.ZERO, BigDecimal.ONE)
                || !within(form.roughness(), BigDecimal.ZERO, BigDecimal.ONE)
                || !within(form.widthMm(), new BigDecimal("0.001"), LIMIT_MM)
                || !within(form.heightMm(), new BigDecimal("0.001"), LIMIT_MM)
                || !within(form.depthMm(), new BigDecimal("0.001"), LIMIT_MM)
                || form.connections() == null
                || form.connections().isEmpty()
                || form.connections().size() > 8) {
            throw new IllegalArgumentException("请填写有效颜色、材质参数、三轴尺寸及 1 至 8 个连接点");
        }
        if ("ROUND".equals(form.template())
                && (form.widthMm().compareTo(form.heightMm()) != 0
                        || form.widthMm().compareTo(form.depthMm()) != 0)) {
            throw new IllegalArgumentException("标准圆珠的三轴尺寸须相同, 异形请选椭球或独立模型");
        }
        var names = new java.util.HashSet<String>();
        for (Connection point : form.connections()) {
            if (point == null
                    || point.name() == null
                    || point.name().isBlank()
                    || point.name().length() > 24
                    || !names.add(point.name())
                    || !within(point.x(), form.widthMm().negate(), form.widthMm())
                    || !within(point.y(), form.heightMm().negate(), form.heightMm())
                    || !within(point.z(), form.depthMm().negate(), form.depthMm())) {
                throw new IllegalArgumentException("连接点名称须唯一, 坐标不能超出三轴尺寸");
            }
        }
    }

    /** 限定十进制精度和数值区间. */
    private static boolean within(BigDecimal value, BigDecimal min, BigDecimal max) {
        return value != null
                && value.scale() <= 3
                && value.compareTo(min) >= 0
                && value.compareTo(max) <= 0;
    }
}
