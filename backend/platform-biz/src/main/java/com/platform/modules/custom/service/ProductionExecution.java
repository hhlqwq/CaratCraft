package com.platform.modules.custom.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.dao.ProductionWorkOrderDao;
import com.platform.modules.custom.dao.WorkOrderLogDao;
import com.platform.modules.custom.entity.ProductionWorkOrderEntity;
import com.platform.modules.custom.entity.WorkOrderLogEntity;
import com.platform.modules.mall.service.MallOrderService;
import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 工单的实际制作、库存差额、私有成品照片和质检结果. */
@Service
@RequiredArgsConstructor
public class ProductionExecution {
    private final JdbcTemplate jdbc;
    private final MallOrderService orders;
    private final ProductionWorkOrderDao workOrders;
    private final ComponentStockDao stocks;
    private final WorkOrderLogDao history;

    /** 使用已有材料身份和库存单位记载累计领料、使用、损耗与退料量. */
    public record Usage(long optionId, int extra, int used, int loss, int returned) {}

    /** 工单工作记录使用版本关联上一次保存, 防止覆盖领退料流水. */
    public record Form(int revision, String makerId, String instructions, List<Usage> materials) {}

    /** 质检结论必须由有权验收的员工明确提交. */
    public record Quality(boolean passed, BigDecimal measuredLengthMm, String note) {}

    /** 冻结材料与业务库存的稳定键. */
    private record Planned(
            long id, String type, String code, int quantity, String name, String unit) {}

    /** 读取可分配员工、实际用料、照片和现场质量信息. */
    public Map<String, Object> detail(long id, OrgActionScope scope, OrgActionScope assignment) {
        var work = workOrders.selectById(id);
        if (work == null) {
            throw new IllegalArgumentException("工单不存在");
        }
        var order = orders.getById(work.getOrderId());
        if (order == null || !scope.permits(order.getScopeOrgNo())) {
            throw new IllegalArgumentException("无权查看该工单");
        }
        var record = current(id);
        var summary = new LinkedHashMap<>(record);
        summary.remove("materials_json");
        return Map.of(
                "record",
                summary,
                "planned",
                planned(work).values(),
                "usage",
                usage(record).values(),
                "photos",
                jdbc.queryForList(
                        "SELECT id FROM CC_WORK_ORDER_PHOTO WHERE work_order_id=? ORDER BY id",
                        Long.class,
                        id),
                "makers",
                assignment.permits(order.getScopeOrgNo())
                        ? jdbc.queryForList(
                                """
                                SELECT USER_ID AS id,REAL_NAME AS name FROM SYS_USER
                                WHERE ORG_NO=? AND STATUS=1 AND ACCOUNT_TYPE IN ('MERCHANT_ADMIN','EMPLOYEE')
                                ORDER BY REAL_NAME,USER_ID LIMIT 500
                                """,
                                order.getScopeOrgNo())
                        : List.of());
    }

    /** 在同一订单锁下登记真实用量, 只对增加的领料和退料更新库存. */
    @Transactional
    public void save(long id, Form form, OrgActionScope scope, long actor, String actorName) {
        var work = lock(id, scope);
        if (!List.of("REVIEWED", "PRODUCING").contains(work.getStatus())) {
            throw new IllegalArgumentException("仅已审核或制作中的工单可修改制作记录");
        }
        var order = orders.getById(work.getOrderId());
        var names =
                jdbc.queryForList(
                        "SELECT REAL_NAME FROM SYS_USER WHERE USER_ID=? AND ORG_NO=? AND STATUS=1"
                                + " AND ACCOUNT_TYPE IN ('MERCHANT_ADMIN','EMPLOYEE')",
                        String.class,
                        form.makerId(),
                        order.getScopeOrgNo());
        if (names.isEmpty()
                || form.instructions() == null
                || form.instructions().length() > 1000
                || form.materials() == null) {
            throw new IllegalArgumentException("请分配本工作室启用员工并核对制作记录");
        }
        var existing = current(id);
        if (((Number) existing.getOrDefault("revision", 0)).intValue() != form.revision()) {
            throw new IllegalArgumentException("制作记录已变更, 请刷新后重试");
        }
        var planned = planned(work);
        var prior = usage(existing);
        if (planned.isEmpty() || form.materials().size() != planned.size()) {
            throw new IllegalArgumentException("冻结用料清单缺失或存在未填写材料, 请核对原订单");
        }
        var touched = new java.util.HashSet<Long>();
        var lines = new ArrayList<Usage>();
        int goodsId = JsonContract.object(work.getCraftJson()).path("goodsId").asInt();
        if (goodsId < 1) {
            throw new IllegalArgumentException("工单缺少冻结商品编号");
        }
        for (var input : form.materials()) {
            if (input == null
                    || !touched.add(input.optionId())
                    || !planned.containsKey(input.optionId())) {
                throw new IllegalArgumentException("用料必须来自顾客已确认的材料, 不可自行替换");
            }
            var material = planned.get(input.optionId());
            var old = prior.getOrDefault(input.optionId(), new Usage(input.optionId(), 0, 0, 0, 0));
            if ("REVIEWED".equals(work.getStatus()) && !input.equals(old)) {
                throw new IllegalArgumentException("开工之前只可分配制作人员, 不记录库存消耗或领退料");
            }
            validate(material, old, input);
            move(goodsId, work, material, input.extra() - old.extra(), false, actorName);
            move(goodsId, work, material, input.returned() - old.returned(), true, actorName);
            lines.add(input);
        }
        jdbc.update(
                """
                INSERT INTO CC_WORK_ORDER_EXECUTION(work_order_id,revision,maker_id,maker_name,
                    instructions,materials_json) VALUES (?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE revision=revision+1,maker_id=VALUES(maker_id),
                    maker_name=VALUES(maker_name),instructions=VALUES(instructions),
                    materials_json=VALUES(materials_json)
                """,
                id,
                form.revision() + 1,
                form.makerId(),
                names.getFirst(),
                form.instructions().trim(),
                JsonContract.write(lines));
        log(work, actor, actorName, "记录制作人员、用料及领退料");
    }

    /** 在同一权限和订单锁下存储清理过元数据的成品照片. */
    @Transactional
    public void addPhoto(long id, byte[] data, OrgActionScope scope, long actor, String actorName) {
        var work = lock(id, scope);
        if (!List.of("PRODUCING", "QUALITY_CHECK").contains(work.getStatus())
                || data.length > 2 * 1024 * 1024) {
            throw new IllegalArgumentException("制作、质检时可上传不超过 2 MB 的成品照片");
        }
        if (photoCount(id) >= 8) {
            throw new IllegalArgumentException("每张工单最多保留 8 张成品照片");
        }
        jdbc.update(
                "INSERT INTO CC_WORK_ORDER_PHOTO(work_order_id,content) VALUES (?,?)", id, data);
        log(work, actor, actorName, "上传成品照片");
    }

    /** 每次读取照片都校验工单的数据范围. */
    public byte[] photo(long id, long photoId, OrgActionScope scope) {
        var work = workOrders.selectById(id);
        var order = work == null ? null : orders.getById(work.getOrderId());
        if (order == null || !scope.permits(order.getScopeOrgNo())) {
            throw new IllegalArgumentException("无权查看工单照片");
        }
        return jdbc
                .queryForList(
                        "SELECT content FROM CC_WORK_ORDER_PHOTO WHERE work_order_id=? AND id=?",
                        byte[].class,
                        id,
                        photoId)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("工单照片不存在"));
    }

    /** 开工需明确制作人, 送检前要求全部材料核销与至少一张实际照片. */
    public void requireReady(ProductionWorkOrderEntity work, String target) {
        if ("PRODUCING".equals(target)
                && !"QUALITY_CHECK".equals(work.getStatus())
                && current(work.getId()).isEmpty()) {
            throw new IllegalArgumentException("请先分配制作人员并保存计划用料");
        }
        if ("QUALITY_CHECK".equals(target)) {
            var usage = usage(current(work.getId()));
            var planned = planned(work);
            if (planned.isEmpty()
                    || photoCount(work.getId()) == 0
                    || planned.values().stream()
                            .anyMatch(
                                    material -> {
                                        var actual = usage.get(material.id());
                                        return actual == null
                                                || material.quantity() + actual.extra()
                                                        != actual.used()
                                                                + actual.loss()
                                                                + actual.returned();
                                    })) {
                throw new IllegalArgumentException("送检前请核对全部用料并上传成品照片");
            }
        }
    }

    /** 质检记录由已有订单与工单事务写入, 失败与返工保留在工单日志. */
    public String recordQuality(ProductionWorkOrderEntity work, Quality quality) {
        var length = quality.measuredLengthMm();
        if (length == null
                || length.signum() <= 0
                || length.scale() > 2
                || length.compareTo(new BigDecimal("99999.99")) > 0
                || quality.note() == null
                || quality.note().isBlank()
                || quality.note().length() > 425) {
            throw new IllegalArgumentException("填写实测长度及质检说明, 说明最多 425 字");
        }
        if (quality.passed()) {
            var sizing = JsonContract.object(work.getCraftJson()).path("sizing");
            var target = sizing.path("targetLengthMm");
            var tolerance = sizing.path("rules").path("toleranceMm");
            if (target.isNumber()
                    && tolerance.isNumber()
                    && length.subtract(target.decimalValue())
                                    .abs()
                                    .compareTo(tolerance.decimalValue())
                            > 0) {
                throw new IllegalArgumentException("实测成品超出冻结工艺容差, 请登记返工");
            }
        }
        if (jdbc.update(
                        """
                        UPDATE CC_WORK_ORDER_EXECUTION SET quality_result=?, measured_length_mm=?,
                          quality_note=?, revision=revision+1 WHERE work_order_id=?
                        """,
                        quality.passed() ? "PASSED" : "REWORK",
                        length,
                        quality.note().trim(),
                        work.getId())
                != 1) {
            throw new IllegalStateException("工单缺少制作记录, 无法提交质检");
        }
        return (quality.passed() ? "质检通过" : "质检返工")
                + "，实测 "
                + length.toPlainString()
                + " mm："
                + quality.note().trim();
    }

    /** 同一个工单始终先加订单锁, 再加生产锁. */
    private ProductionWorkOrderEntity lock(long id, OrgActionScope scope) {
        var work = workOrders.selectById(id);
        if (work == null) {
            throw new IllegalArgumentException("工单不存在");
        }
        var order = orders.lockById(work.getOrderId());
        if (order == null || !scope.permits(order.getScopeOrgNo())) {
            throw new IllegalArgumentException("无权处理该工单");
        }
        if (!Integer.valueOf(2).equals(order.getPayStatus())
                || !Integer.valueOf(201).equals(order.getOrderStatus())) {
            throw new IllegalArgumentException("订单当前不可继续制作");
        }
        var locked =
                workOrders.selectOne(
                        new QueryWrapper<ProductionWorkOrderEntity>()
                                .eq("id", id)
                                .last("FOR UPDATE"));
        if (locked == null) {
            throw new IllegalArgumentException("工单不存在");
        }
        return locked;
    }

    /** 只允许累计用量递增, 释放到库存的材料不能再次消耗. */
    private void validate(Planned material, Usage old, Usage next) {
        if (next.extra() < old.extra()
                || next.used() < old.used()
                || next.loss() < old.loss()
                || next.returned() < old.returned()
                || next.extra() > 10000
                || (long) next.used() + next.loss() + next.returned()
                        > material.quantity() + next.extra()) {
            throw new IllegalArgumentException("材料累计用量、损耗或退料超出可用数量: " + material.name());
        }
    }

    /** 材料差额变动及已有库存流水在同一事务中处理. */
    private void move(
            int goodsId,
            ProductionWorkOrderEntity work,
            Planned material,
            int delta,
            boolean returning,
            String actorName) {
        if (delta == 0) {
            return;
        }
        int result =
                returning
                        ? stocks.restoreStock(goodsId, material.type(), material.code(), delta)
                        : stocks.deductStock(goodsId, material.type(), material.code(), delta);
        if (result != 1
                || stocks.logMovement(
                                goodsId,
                                material.type(),
                                material.code(),
                                returning ? delta : -delta,
                                actorName,
                                work.getWorkOrderNo() + (returning ? " 退料" : " 补充领料"))
                        != 1) {
            throw new IllegalArgumentException("材料库存不可用, 本次保存已回滚: " + material.name());
        }
    }

    /** 使用历史订单快照的冻结材料, 读取当前目录会破坏历史工艺. */
    private Map<Long, Planned> planned(ProductionWorkOrderEntity work) {
        var result = new LinkedHashMap<Long, Planned>();
        for (var line : JsonContract.object(work.getCraftJson()).path("components")) {
            if (line.path("optionId").asLong() > 0 && line.path("quantity").isIntegralNumber()) {
                var item =
                        new Planned(
                                line.path("optionId").asLong(),
                                line.path("componentType").asText(),
                                line.path("optionCode").asText(),
                                line.path("quantity").asInt(),
                                line.path("name").asText(),
                                line.path("unit").asText());
                result.put(item.id(), item);
            }
        }
        return result;
    }

    /** 生产记录始终使用绑定到唯一工单的行. */
    private Map<String, Object> current(long workId) {
        return jdbc
                .queryForList(
                        """
                        SELECT revision,maker_id AS makerId,maker_name AS makerName,instructions,
                          materials_json,quality_result AS qualityResult,measured_length_mm AS measuredLengthMm,
                          quality_note AS qualityNote,updated_at AS updatedAt
                        FROM CC_WORK_ORDER_EXECUTION WHERE work_order_id=?
                        """,
                        workId)
                .stream()
                .findFirst()
                .orElse(Map.of());
    }

    /** 将上次真实累计用量按材料索引, 仅差额写入库存. */
    private Map<Long, Usage> usage(Map<String, Object> record) {
        var result = new LinkedHashMap<Long, Usage>();
        if (!record.isEmpty()) {
            for (Usage item :
                    JsonContract.read((String) record.get("materials_json"), Usage[].class)) {
                result.put(item.optionId(), item);
            }
        }
        return result;
    }

    /** 仅查询同一工单已有照片数, 避免读入照片正文. */
    private long photoCount(long id) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM CC_WORK_ORDER_PHOTO WHERE work_order_id=?", Long.class, id);
    }

    /** 制作资料变更追加到现有工单记录, 不覆盖旧内容. */
    private void log(ProductionWorkOrderEntity work, long actor, String actorName, String note) {
        var entry = new WorkOrderLogEntity();
        entry.setWorkOrderId(work.getId());
        entry.setOperatorId(actor);
        entry.setOperatorName(actorName);
        entry.setFromStatus(work.getStatus());
        entry.setToStatus(work.getStatus());
        entry.setRemark(note);
        entry.setCreateTime(new Date());
        if (history.insert(entry) != 1) {
            throw new IllegalStateException("制作记录的审计写入失败");
        }
    }
}
