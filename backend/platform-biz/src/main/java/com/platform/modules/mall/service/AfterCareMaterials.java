package com.platform.modules.mall.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.service.ComponentRules;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** 维修改款的可选材料、冻结明细与一次开工领料, 沿用现有定制库存台账. */
@Service
@RequiredArgsConstructor
public class AfterCareMaterials {
    private static final String CATALOG =
            """
            SELECT o.id,o.goods_id,o.component_type,o.option_code,o.name,o.material_params,
                NULL AS material_id,g.name AS goods_name,
                CASE WHEN o.material_id IS NULL THEN COALESCE(s.stock,0) ELSE COALESCE(m.stock,0) END AS available
            FROM CC_COMPONENT_OPTION o JOIN mall_goods g ON g.id=o.goods_id
            LEFT JOIN CC_COMPONENT_STOCK s ON s.goods_id=o.goods_id
                AND s.component_type=o.component_type AND s.option_code=o.option_code
            LEFT JOIN CC_MATERIAL m ON m.id=o.material_id AND m.scope_org_no=g.scope_org_no AND m.enabled=1
            WHERE g.scope_org_no=? AND g.is_delete=0 AND o.enabled=1
              AND COALESCE(CAST(o.material_params->>'$.stockQuantity' AS SIGNED),1)>0
            """;
    private static final String INDEPENDENT =
            """
            SELECT 0 AS id,0 AS goods_id,component_type,material_no AS option_code,name,
               physical_json AS material_params,id AS material_id,'独立库存' AS goods_name,stock AS available
            FROM CC_MATERIAL WHERE scope_org_no=? AND enabled=1
              AND COALESCE(CAST(physical_json->>'$.stockQuantity' AS SIGNED),1)>0
            """;
    private static final Comparator<Frozen> STOCK_ORDER =
            Comparator.comparingInt(Frozen::goodsId)
                    .thenComparing(Frozen::materialId, Comparator.nullsFirst(Long::compareTo))
                    .thenComparing(Frozen::componentType)
                    .thenComparing(Frozen::optionCode);

    private final JdbcTemplate jdbc;
    private final ComponentStockDao stock;

    /** 报价只接受商家选定的编号、使用方式、实际库存单位数及人民币单价. */
    public record Selection(
            long optionId, Usage usage, int quantity, BigDecimal unitPrice, Long materialId) {
        /** 保留既有旧款选项请求契约. */
        public Selection(long optionId, Usage usage, int quantity, BigDecimal unitPrice) {
            this(optionId, usage, quantity, unitPrice, null);
        }
    }

    /** 区分新装材料与替换耗材, 两者都从商家现货领用. */
    public enum Usage {
        ADD,
        REPLACE
    }

    /** 领料前用冻结的选项和库存键校验真实归属及单位. */
    public record Frozen(
            long optionId,
            int goodsId,
            String componentType,
            String optionCode,
            String description,
            String unit,
            Usage usage,
            int quantity,
            BigDecimal unitPrice,
            Long materialId) {}

    /** 搜索结果显示商家物料编号、所属商品、库存单位和实际可用量. */
    public record Choice(
            long optionId,
            int goodsId,
            String componentType,
            String optionCode,
            String description,
            String goodsName,
            String unit,
            int available,
            Long materialId) {}

    /** 同一售后单的选材搜索只读本单工作室, 限制单次返回体积. */
    public List<Choice> choices(String shop, String text) {
        String search = text == null ? "" : text.trim();
        if (search.length() > 64) {
            throw new IllegalArgumentException("材料搜索最多 64 字");
        }
        var shared =
                jdbc.query(
                        INDEPENDENT
                                + " AND (?='' OR INSTR(name,?)>0 OR INSTR(material_no,?)>0) ORDER"
                                + " BY name,id LIMIT 30",
                        (row, index) -> map(row),
                        shop,
                        search,
                        search,
                        search);
        var legacy =
                jdbc.query(
                        CATALOG
                                + " AND o.material_id IS NULL AND (?='' OR INSTR(o.name,?)>0 OR"
                                + " INSTR(o.option_code,?)>0 OR INSTR(g.name,?)>0) ORDER BY"
                                + " o.name,o.id LIMIT 30",
                        (row, index) -> map(row),
                        shop,
                        search,
                        search,
                        search,
                        search);
        return java.util.stream.Stream.concat(shared.stream(), legacy.stream()).limit(30).toList();
    }

    /** 根据实际目录生成冻结报价材料, 拒绝重复、虚拟、跨工作室或缺货材料. */
    public List<Frozen> freeze(String shop, List<Selection> lines) {
        if (lines == null || lines.size() > 60) {
            throw new IllegalArgumentException("请核对材料和数量");
        }
        var included = new HashSet<String>();
        return lines.stream()
                .map(
                        line -> {
                            if (line == null
                                    || !validIdentity(line.optionId(), line.materialId())
                                    || !included.add(key(line.optionId(), line.materialId()))
                                    || line.usage() == null
                                    || !validQuantity(line.quantity())) {
                                throw new IllegalArgumentException("请选择实际材料、用途和数量, 每种材料请合并为一行");
                            }
                            var choice = find(shop, line.optionId(), line.materialId(), false);
                            requireAvailable(choice, line.quantity());
                            return new Frozen(
                                    choice.optionId(),
                                    choice.goodsId(),
                                    choice.componentType(),
                                    choice.optionCode(),
                                    choice.description(),
                                    choice.unit(),
                                    line.usage(),
                                    line.quantity(),
                                    line.unitPrice(),
                                    choice.materialId());
                        })
                .toList();
    }

    /** 顾客确认前检查余量, 此时未发生领料. */
    public void requireAvailable(String shop, JsonNode offer) {
        for (var line : frozen(offer)) {
            requireAvailable(verify(shop, line, false), line.quantity());
        }
    }

    /** 调用方持有售后单行锁, 库存和流水随其状态事务一起提交或回滚. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(long careId, String shop, JsonNode offer, String operator) {
        for (var line : frozen(offer).stream().sorted(STOCK_ORDER).toList()) {
            requireAvailable(verify(shop, line, true), line.quantity());
            if (line.materialId() != null) {
                consumeMaterial(careId, shop, line, operator);
                continue;
            }
            if (stock.deductStock(
                            line.goodsId(),
                            line.componentType(),
                            line.optionCode(),
                            line.quantity())
                    != 1) {
                throw new IllegalArgumentException("材料库存不足, 未开工: " + line.description());
            }
            if (stock.logMovement(
                            line.goodsId(),
                            line.componentType(),
                            line.optionCode(),
                            -line.quantity(),
                            operator,
                            "售后单 #" + careId + " 开工领料")
                    != 1) {
                throw new IllegalStateException("售后用料流水保存失败, 本次开工回滚");
            }
        }
    }

    /** 独立材料直接修改唯一共享余额, 使用同一事务登记用料流水. */
    private void consumeMaterial(long careId, String shop, Frozen line, String operator) {
        if (jdbc.update(
                        "UPDATE CC_MATERIAL SET stock=stock-?, revision=revision+1"
                                + " WHERE id=? AND scope_org_no=? AND stock>=?",
                        line.quantity(),
                        line.materialId(),
                        shop,
                        line.quantity())
                != 1) {
            throw new IllegalArgumentException("材料库存不足, 未开工: " + line.description());
        }
        if (jdbc.update(
                        """
                        INSERT INTO CC_STOCK_LOG(goods_id,component_type,option_code,material_id,quantity_delta,balance,operator_name,reason)
                        SELECT 0,component_type,material_no,id,?,stock,?,? FROM CC_MATERIAL WHERE id=? AND scope_org_no=?
                        """,
                        -line.quantity(),
                        operator,
                        "售后单 #" + careId + " 开工领料",
                        line.materialId(),
                        shop)
                != 1) {
            throw new IllegalStateException("售后用料流水保存失败, 本次开工回滚");
        }
    }

    /** 旧文字明细和缺少稳定库存键的快照不能作为出库凭据. */
    private List<Frozen> frozen(JsonNode offer) {
        var materials = offer.path("materials");
        if (!materials.isArray() || materials.size() > 60) {
            throw new IllegalArgumentException("售后报价缺少完整用料清单, 请联系商家核对");
        }
        var included = new HashSet<String>();
        for (var item : materials) {
            long optionId = item.path("optionId").asLong();
            Long materialId =
                    item.path("materialId").canConvertToLong()
                            ? item.path("materialId").asLong()
                            : null;
            if (!item.path("optionId").isIntegralNumber()
                    || !item.path("optionId").canConvertToLong()
                    || !validIdentity(optionId, materialId)
                    || !included.add(key(optionId, materialId))
                    || (materialId == null
                            ? item.path("goodsId").asInt() < 1
                            : item.path("goodsId").asInt() != 0)
                    || item.path("componentType").asText().isBlank()
                    || item.path("optionCode").asText().isBlank()
                    || item.path("unit").asText().isBlank()
                    || !item.path("quantity").isIntegralNumber()
                    || !item.path("quantity").canConvertToInt()
                    || !validQuantity(item.path("quantity").asInt())) {
                throw new IllegalArgumentException("旧报价或材料凭据不完整, 请联系商家核对实际用料");
            }
        }
        return List.of(JsonContract.read(materials.toString(), Frozen[].class));
    }

    /** 检查冻结材料仍属原工作室且库存键和单位未变. */
    private Choice verify(String shop, Frozen line, boolean lock) {
        var actual = find(shop, line.optionId(), line.materialId(), lock);
        if (actual.goodsId() != line.goodsId()
                || !actual.componentType().equals(line.componentType())
                || !actual.optionCode().equals(line.optionCode())
                || !actual.unit().equals(line.unit())) {
            throw new IllegalArgumentException("报价材料档案已变更, 请联系商家核对: " + line.description());
        }
        return actual;
    }

    /** 单个库存键在开工事务中锁定材料、所属商品及现有库存状态. */
    private Choice find(String shop, long option, Long materialId, boolean lock) {
        boolean shared = materialId != null;
        return jdbc
                .query(
                        (shared
                                        ? INDEPENDENT + " AND id=?"
                                        : CATALOG + " AND o.id=? AND o.material_id IS NULL")
                                + (lock ? " FOR UPDATE" : ""),
                        (row, index) -> map(row),
                        shop,
                        shared ? materialId : option)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("材料不存在、已停用或不属于本售后工作室"));
    }

    /** 使用定制目录记录的库存单位, 保留历史未配置时的既有计件规则. */
    private Choice map(ResultSet row) throws SQLException {
        var rules = ComponentRules.parse(row.getString("material_params"));
        return new Choice(
                row.getLong("id"),
                row.getInt("goods_id"),
                row.getString("component_type"),
                row.getString("option_code"),
                row.getString("name"),
                row.getString("goods_name"),
                rules.unit(),
                row.getInt("available"),
                row.getObject("material_id", Long.class));
    }

    /** 一个报价行只能确定一种真实库存身份. */
    private boolean validIdentity(long optionId, Long materialId) {
        return materialId == null ? optionId > 0 : optionId == 0 && materialId > 0;
    }

    /** 区分旧款编号和新材料编号, 允许数字值偶然相同. */
    private String key(long optionId, Long materialId) {
        return materialId == null ? "o:" + optionId : "m:" + materialId;
    }

    /** 用实际库存单位数进行范围检查. */
    private boolean validQuantity(int quantity) {
        return quantity >= 1 && quantity <= 10000;
    }

    /** 数量不足时保留原状态, 由商家核实或补货. */
    private void requireAvailable(Choice choice, int quantity) {
        if (choice.available() < quantity) {
            throw new IllegalArgumentException("材料库存不足: " + choice.description());
        }
    }
}
