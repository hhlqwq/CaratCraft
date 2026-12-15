package com.platform.modules.custom.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.dao.CustomDesignSnapshotDao;
import com.platform.modules.custom.dao.CustomOrderCustomizationDao;
import com.platform.modules.custom.dao.ProductionWorkOrderDao;
import com.platform.modules.custom.dto.CustomQuoteRequest;
import com.platform.modules.custom.entity.CustomDesignSnapshotEntity;
import com.platform.modules.custom.entity.CustomOrderCustomizationEntity;
import com.platform.modules.custom.entity.ProductionWorkOrderEntity;
import com.platform.modules.custom.service.CustomDesignService;
import com.platform.modules.custom.service.CustomQuoteService;
import com.platform.modules.custom.service.FormalCustomization;
import com.platform.modules.custom.service.DesignPreview;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 定制设计服务实现 / Custom design service implementation. */
@Service
public class CustomDesignServiceImpl implements CustomDesignService {
    private final CustomDesignSnapshotDao snapshotDao;
    private final CustomOrderCustomizationDao orderCustomizationDao;
    private final ProductionWorkOrderDao workOrderDao;
    private final CustomQuoteService quoteService;
    private final ComponentStockDao componentStockDao;
    private final FormalCustomization formal;

    private final com.platform.modules.custom.dao.WorkOrderLogDao workOrderLogDao;

    /** 注入草稿、订单、工单、报价和库存的唯一持久化来源. */
    public CustomDesignServiceImpl(
            CustomDesignSnapshotDao snapshotDao,
            CustomOrderCustomizationDao orderCustomizationDao,
            ProductionWorkOrderDao workOrderDao,
            CustomQuoteService quoteService,
            ComponentStockDao componentStockDao,
            com.platform.modules.custom.dao.WorkOrderLogDao workOrderLogDao,
            FormalCustomization formal) {
        this.snapshotDao = snapshotDao;
        this.orderCustomizationDao = orderCustomizationDao;
        this.workOrderDao = workOrderDao;
        this.quoteService = quoteService;
        this.componentStockDao = componentStockDao;
        this.workOrderLogDao = workOrderLogDao;
        this.formal = formal;
    }

    /** 保存设计草稿，并固化当时的服务端报价 / Saves a draft and its server quote. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveDraft(Long userId, CustomQuoteRequest request) {
        if (userId == null) {
            throw new IllegalArgumentException("请先登录");
        }
        if (request == null || request.getGoodsId() == null) {
            throw new IllegalArgumentException("请选择定制商品");
        }
        if (request.getDraftId() != null) formal.requireDraftChange(request.getDraftId(), userId, false);
        CustomDesignSnapshotEntity snapshot =
                request.getDraftId() == null
                        ? new CustomDesignSnapshotEntity()
                        : getOwned(request.getDraftId(), userId);
        boolean creating = snapshot.getId() == null;
        if (!creating
                && (!"DRAFT".equals(snapshot.getStatus())
                        || request.getVersion() == null
                        || !request.getVersion().equals(snapshot.getVersion())
                        || !request.getGoodsId().equals(snapshot.getGoodsId()))) {
            throw new IllegalStateException("草稿已被修改或锁定, 请刷新后再编辑");
        }
        Map<String, Object> quote = quoteService.quoteDraft(request);
        snapshot.setUserId(userId);
        snapshot.setGoodsId(request.getGoodsId());
        DesignPreview.Images preview = DesignPreview.prepare(request.getPreviewPng());
        request.setPreviewPng(preview.detail());
        request.setPreviewThumbnailPng(preview.thumbnail());
        Object total = quote.get("totalPrice");
        request.setReferenceEstimate(total == null ? null : new BigDecimal(total.toString()));
        snapshot.setConfigurationJson(JsonContract.write(request));
        snapshot.setPriceBreakdownJson(JsonContract.write(quote));
        snapshot.setPreviewUrl(previewUrl(request.getPreviewUrl(), quote));
        snapshot.setStatus("DRAFT");
        snapshot.setUpdateTime(new Date());
        if (creating) {
            snapshot.setVersion(0L);
            snapshot.setCreateTime(new Date());
            snapshotDao.insert(snapshot);
        } else {
            if (snapshotDao.update(
                            null,
                            new UpdateWrapper<CustomDesignSnapshotEntity>()
                                    .eq("id", snapshot.getId())
                                    .eq("user_id", userId)
                                    .eq("status", "DRAFT")
                                    .eq("version", request.getVersion())
                                    .set("configuration_json", snapshot.getConfigurationJson())
                                    .set("price_breakdown_json", snapshot.getPriceBreakdownJson())
                                    .set("preview_url", snapshot.getPreviewUrl())
                                    .set("update_time", new Date())
                                    .setSql("version=version+1"))
                    != 1) {
                throw new IllegalStateException("草稿发生并发编辑, 请刷新重试");
            }
            snapshot.setVersion(snapshot.getVersion() + 1);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("snapshotId", snapshot.getId());
        result.put("version", snapshot.getVersion());
        result.put("status", snapshot.getStatus());
        result.put("quote", quote);
        return result;
    }

    /** 仅选用当前材料的可信图层作缩略图, 不将任意用户URL作为预览来源. */
    private static String previewUrl(String requested, Map<String, Object> quote) {
        String fallback = null;
        boolean matched = false;
        if (quote.get("components") instanceof List<?> components) {
            for (Object value : components) {
                if (value instanceof Map<?, ?> line
                        && line.get("assetUrl") instanceof String url
                        && !url.isBlank()) {
                    if (fallback == null) {
                        fallback = url;
                    }
                    matched |= url.equals(requested);
                }
            }
        }
        if (requested != null && !requested.isBlank() && !matched) {
            throw new IllegalArgumentException("预览图片须来自当前设计材料");
        }
        return matched ? requested : fallback;
    }

    /** 仅归档本人可编辑草稿, 不物理删除订单历史. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void archive(Long id, Long userId, Long version) {
        if (id == null) throw new IllegalArgumentException("请选择设计");
        formal.requireDraftChange(id, userId, true);
        if (version == null
                || snapshotDao.update(
                                null,
                                new UpdateWrapper<CustomDesignSnapshotEntity>()
                                        .eq("id", id)
                                        .eq("user_id", userId)
                                        .eq("status", "DRAFT")
                                        .eq("version", version)
                                        .set("status", "ARCHIVED")
                                        .set("update_time", new Date())
                                        .setSql("version=version+1"))
                        != 1) {
            throw new IllegalArgumentException("草稿已变化、下单或不属于当前用户");
        }
    }

    /** 获取当前用户拥有的设计 / Gets a design owned by the current user. */
    @Override
    public CustomDesignSnapshotEntity getOwned(Long snapshotId, Long userId) {
        CustomDesignSnapshotEntity snapshot = snapshotDao.selectById(snapshotId);
        if (snapshot == null || !userId.equals(snapshot.getUserId())) {
            throw new IllegalArgumentException("设计不存在或无权访问");
        }
        return snapshot;
    }

    /** 批量装配设计与订单关联, 避免列表逐条查询 / Batch assembles design-order relations. */
    @Override
    public Map<String, Object> listOwnedWithOrders(Long userId, int page, int limit, boolean editableOnly) {
        if (page < 1 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("分页参数不正确");
        }
        var selectedPage =
                snapshotDao.selectPage(
                        new com.baomidou.mybatisplus.extension.plugins.pagination.Page<
                                CustomDesignSnapshotEntity>(page, limit),
                        new LambdaQueryWrapper<CustomDesignSnapshotEntity>()
                                .eq(CustomDesignSnapshotEntity::getUserId, userId)
                                .ne(CustomDesignSnapshotEntity::getStatus, "ARCHIVED")
                                .eq(editableOnly, CustomDesignSnapshotEntity::getStatus, "DRAFT")
                                .notInSql(editableOnly, CustomDesignSnapshotEntity::getId,
                                        "SELECT snapshot_id FROM CC_CUSTOM_REQUEST WHERE snapshot_id IS NOT NULL"
                                                + " AND status NOT IN ('CHANGES','DECLINED')")
                                .orderByDesc(CustomDesignSnapshotEntity::getUpdateTime)
                                .orderByDesc(CustomDesignSnapshotEntity::getId));
        List<CustomDesignSnapshotEntity> snapshots = selectedPage.getRecords();
        Map<Long, Integer> orderIdsBySnapshot = new HashMap<>();
        if (!snapshots.isEmpty()) {
            List<Long> snapshotIds =
                    snapshots.stream().map(CustomDesignSnapshotEntity::getId).toList();
            List<CustomOrderCustomizationEntity> bindings =
                    orderCustomizationDao.selectList(
                            new LambdaQueryWrapper<CustomOrderCustomizationEntity>()
                                    .in(
                                            CustomOrderCustomizationEntity::getSnapshotId,
                                            snapshotIds));
            for (CustomOrderCustomizationEntity binding : bindings) {
                orderIdsBySnapshot.put(binding.getSnapshotId(), binding.getOrderId());
            }
        }
        Map<Long, Map<String, Object>> requests = formal.linkedRequests(userId, snapshots.stream()
                .map(CustomDesignSnapshotEntity::getId).toList());
        List<Map<String, Object>> records =
                snapshots.stream()
                        .map(
                                snapshot -> {
                                    Map<String, Object> item = new LinkedHashMap<>();
                                    item.put("id", snapshot.getId());
                                    item.put("goodsId", snapshot.getGoodsId());
                                    item.put("version", snapshot.getVersion());
                                    item.put("configurationJson", snapshot.getConfigurationJson());
                                    item.put(
                                            "priceBreakdownJson", snapshot.getPriceBreakdownJson());
                                    item.put("previewUrl", snapshot.getPreviewUrl());
                                    item.put("status", snapshot.getStatus());
                                    item.put("createTime", snapshot.getCreateTime());
                                    item.put("updateTime", snapshot.getUpdateTime());
                                    item.put("orderId", orderIdsBySnapshot.get(snapshot.getId()));
                                    item.put("request", requests.get(snapshot.getId()));
                                    return item;
                                })
                        .toList();
        return Map.of("records", records, "total", selectedPage.getTotal());
    }

    /** 解析快照并返回最新报价 / Parses a snapshot and returns its latest quote. */
    @Override
    public Map<String, Object> quoteOwned(Long snapshotId, Long userId) {
        var result = new java.util.LinkedHashMap<String, Object>();
        formal.forCheckout(snapshotId, userId, false)
                .fields()
                .forEachRemaining(entry -> result.put(entry.getKey(), entry.getValue()));
        return result;
    }

    /** 结算按已确认金额锁定, 材料和工艺由服务端重新核对. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public BigDecimal lockAndGetPrice(Long snapshotId, Long userId) {
        CustomDesignSnapshotEntity snapshot = getOwned(snapshotId, userId);
        if (!"DRAFT".equals(snapshot.getStatus())) {
            throw new IllegalArgumentException("该设计正在结算或已提交订单");
        }
        var quote = formal.forCheckout(snapshotId, userId, true);
        BigDecimal totalPrice =
                quote.path("totalPrice")
                        .decimalValue()
                        .setScale(2, java.math.RoundingMode.UNNECESSARY);
        int updated =
                snapshotDao.update(
                        null,
                        new UpdateWrapper<CustomDesignSnapshotEntity>()
                                .eq("id", snapshotId)
                                .eq("user_id", userId)
                                .eq("status", "DRAFT")
                                .eq("version", snapshot.getVersion())
                                .set("price_breakdown_json", quote.toString())
                                .setSql("version=version+1")
                                .set("status", "LOCKED")
                                .set("update_time", new Date()));
        if (updated != 1) {
            throw new IllegalStateException("设计已被其他结算请求占用");
        }
        return totalPrice;
    }

    /** 将已锁定设计绑定到订单商品 / Binds a locked design to an order item. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void bindOrder(Long snapshotId, Long userId, Integer orderId, Integer orderGoodsId) {
        CustomDesignSnapshotEntity snapshot = getOwned(snapshotId, userId);
        if (!"LOCKED".equals(snapshot.getStatus())) {
            throw new IllegalArgumentException("设计尚未锁定");
        }
        // 扣减组件库存 / Deduct component stock.
        deductComponentStock(snapshot);
        CustomOrderCustomizationEntity binding = new CustomOrderCustomizationEntity();
        binding.setOrderId(orderId);
        binding.setOrderGoodsId(orderGoodsId);
        binding.setSnapshotId(snapshotId);
        binding.setStatus("LOCKED");
        binding.setCreateTime(new Date());
        binding.setUpdateTime(new Date());
        orderCustomizationDao.insert(binding);
        formal.orderCreated(snapshotId, userId, orderId);
        snapshot.setStatus("ORDERED");
        snapshot.setUpdateTime(new Date());
        snapshotDao.updateById(snapshot);
    }

    /** 常规订单入口用于判断该商品是否只能走定制工作流. */
    @Override
    public boolean isTemplate(Integer goodsId) {
        return formal.isTemplate(goodsId);
    }

    /** 按报价冻结的稳定代码和实际用量扣减, 不依赖可变的选项配置. */
    private void deductComponentStock(CustomDesignSnapshotEntity snapshot) {
        moveStock(snapshot, false);
    }

    /** 按下单时的用量恢复, 后续配置改动不能改变回补数量. */
    private void restoreComponentStock(CustomDesignSnapshotEntity snapshot) {
        moveStock(snapshot, true);
    }

    /** 仅按完整冻结清单扣补实际用量, 不回退到可变选项或猜测单位数量. */
    private void moveStock(CustomDesignSnapshotEntity snapshot, boolean restore) {
        for (FrozenStockLine line : frozenStockLines(snapshot)) {
            if (line.quantity() == 0) {
                continue;
            }
            int updated =
                    restore
                            ? componentStockDao.restoreStock(
                                    snapshot.getGoodsId(),
                                    line.type(),
                                    line.code(),
                                    line.quantity())
                            : componentStockDao.deductStock(
                                    snapshot.getGoodsId(),
                                    line.type(),
                                    line.code(),
                                    line.quantity());
            if (updated != 1
                    || componentStockDao.logMovement(
                                    snapshot.getGoodsId(),
                                    line.type(),
                                    line.code(),
                                    restore ? line.quantity() : -line.quantity(),
                                    "订单库存服务",
                                    "设计快照: " + snapshot.getId())
                            != 1) {
                throw new IllegalStateException("材料库存或流水更新失败, 本次交易回滚");
            }
        }
    }

    /** 库存变动前校验完整清单, 拒绝缺项、隐式数值转换和重复材料身份. */
    private List<FrozenStockLine> frozenStockLines(CustomDesignSnapshotEntity snapshot) {
        JsonNode quote;
        try {
            quote = JsonContract.object(snapshot.getPriceBreakdownJson());
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException("冻结材料清单无效, 请重新生成设计快照");
        }
        if (quote == null
                || !quote.path("components").isArray()
                || quote.path("components").isEmpty()) {
            throw new IllegalStateException("冻结材料清单缺失, 请重新生成设计快照");
        }
        var result = new ArrayList<FrozenStockLine>();
        var identities = new HashSet<List<String>>();
        for (JsonNode line : quote.path("components")) {
            JsonNode count = line.path("quantity");
            int quantity = count.intValue();
            String type = line.path("componentType").asText();
            String code = line.path("optionCode").asText();
            if (!line.isObject()
                    || !count.isIntegralNumber()
                    || !count.canConvertToInt()
                    || quantity < 0
                    || quantity > 10000
                    || !line.path("componentType").isTextual()
                    || type.isBlank()
                    || !type.equals(type.trim())
                    || type.length() > 32
                    || !line.path("optionCode").isTextual()
                    || code.isBlank()
                    || !code.equals(code.trim())
                    || code.length() > 64
                    || !identities.add(List.of(type, code))) {
                throw new IllegalStateException("冻结材料身份或用量无效, 本次交易回滚");
            }
            result.add(new FrozenStockLine(type, code, quantity));
        }
        return List.copyOf(result);
    }

    /** 表示经过完整校验的冻结材料身份及整数用量. */
    private record FrozenStockLine(String type, String code, int quantity) {}

    /** 幂等更新定制状态并创建待生产工单 / Idempotently marks paid and creates a work order. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markOrderPaid(Integer orderId) {
        CustomOrderCustomizationEntity binding =
                orderCustomizationDao.selectOne(
                        new LambdaQueryWrapper<CustomOrderCustomizationEntity>()
                                .eq(CustomOrderCustomizationEntity::getOrderId, orderId));
        if (binding == null) {
            return;
        }
        // 仅允许未支付绑定流转为已支付, 防止迟到回调复活已取消订单 /
        // Only LOCKED bindings may become PAID so late callbacks cannot revive cancelled orders.
        int updated =
                orderCustomizationDao.update(
                        null,
                        new UpdateWrapper<CustomOrderCustomizationEntity>()
                                .eq("id", binding.getId())
                                .eq("status", "LOCKED")
                                .set("status", "PAID")
                                .set("update_time", new Date()));
        if (updated != 1) {
            return;
        }
        Long count =
                workOrderDao.selectCount(
                        new LambdaQueryWrapper<ProductionWorkOrderEntity>()
                                .eq(ProductionWorkOrderEntity::getOrderId, orderId));
        if (count > 0) {
            return;
        }
        CustomDesignSnapshotEntity snapshot = snapshotDao.selectById(binding.getSnapshotId());
        if (snapshot == null) {
            throw new IllegalStateException("定制设计快照不存在");
        }
        ProductionWorkOrderEntity workOrder = new ProductionWorkOrderEntity();
        workOrder.setWorkOrderNo("CC-" + orderId);
        workOrder.setOrderId(orderId);
        workOrder.setOrderGoodsId(binding.getOrderGoodsId());
        workOrder.setSnapshotId(binding.getSnapshotId());
        var craft = snapshot.getPriceBreakdownJson();
        workOrder.setStatus(
                craft != null && JsonContract.object(craft).path("formalQuoteVersion").asInt() > 0
                        ? "REVIEWED"
                        : "PENDING_REVIEW");
        workOrder.setCraftJson(snapshot.getPriceBreakdownJson());
        workOrder.setCreateTime(new Date());
        workOrder.setUpdateTime(new Date());
        workOrderDao.insert(workOrder);
    }

    /**
     * 取消尚未完成的定制生产流程, 释放设计并恢复组件库存 / Cancels the workflow, releases the design and restores component
     * stock.
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrder(Integer orderId) {
        CustomOrderCustomizationEntity binding =
                orderCustomizationDao.selectOne(
                        new LambdaQueryWrapper<CustomOrderCustomizationEntity>()
                                .eq(CustomOrderCustomizationEntity::getOrderId, orderId));
        if (binding == null) {
            return;
        }
        if ("CANCELLED".equals(binding.getStatus())) {
            return;
        }
        if (!Set.of("LOCKED", "PAID").contains(binding.getStatus())) {
            throw new IllegalStateException("定制绑定状态不允许取消");
        }
        assertOrderCancellable(orderId);
        boolean wasUnpaid = "LOCKED".equals(binding.getStatus());
        // 条件更新保证取消只执行一次, 防止与支付回调并发或重复调用导致重复恢复库存 /
        // Conditional update ensures cancellation runs once, avoiding double stock restoration.
        int updated =
                orderCustomizationDao.update(
                        null,
                        new UpdateWrapper<CustomOrderCustomizationEntity>()
                                .eq("id", binding.getId())
                                .in("status", "LOCKED", "PAID")
                                .set("status", "CANCELLED")
                                .set("update_time", new Date()));
        if (updated != 1) {
            return;
        }
        if (binding.getSnapshotId() == null) {
            throw new IllegalStateException("定制设计快照标识缺失, 本次取消回滚");
        }
        CustomDesignSnapshotEntity snapshot = snapshotDao.selectById(binding.getSnapshotId());
        if (snapshot == null) {
            throw new IllegalStateException("定制设计快照缺失, 本次取消回滚");
        }
        restoreComponentStock(snapshot);
        // 保留已取消订单的原快照, 复制一个新草稿用于再次购买.
        if (wasUnpaid && "ORDERED".equals(snapshot.getStatus())) {
            CustomDesignSnapshotEntity draft = new CustomDesignSnapshotEntity();
            org.springframework.beans.BeanUtils.copyProperties(snapshot, draft);
            draft.setId(null);
            draft.setStatus("DRAFT");
            draft.setCreateTime(new Date());
            draft.setUpdateTime(new Date());
            if (snapshotDao.insert(draft) != 1) {
                throw new IllegalStateException("取消后的设计草稿复制失败");
            }
            snapshot.setStatus("CANCELLED");
            snapshot.setUpdateTime(new Date());
            snapshotDao.updateById(snapshot);
        }
        ProductionWorkOrderEntity workOrder =
                workOrderDao.selectOne(
                        new LambdaQueryWrapper<ProductionWorkOrderEntity>()
                                .eq(ProductionWorkOrderEntity::getOrderId, orderId));
        if (workOrder != null
                && !"COMPLETED".equals(workOrder.getStatus())
                && !"CANCELLED".equals(workOrder.getStatus())) {
            String previousStatus = workOrder.getStatus();
            if (workOrderDao.update(
                            null,
                            new UpdateWrapper<ProductionWorkOrderEntity>()
                                    .eq("id", workOrder.getId())
                                    .in("status", "PENDING_REVIEW", "REVIEWED")
                                    .set("status", "CANCELLED")
                                    .set("update_time", new Date()))
                    != 1) {
                throw new IllegalStateException("工单已进入生产或发生并发变更, 取消回滚");
            }
            com.platform.modules.custom.entity.WorkOrderLogEntity log =
                    new com.platform.modules.custom.entity.WorkOrderLogEntity();
            log.setWorkOrderId(workOrder.getId());
            log.setOperatorName("订单取消服务");
            log.setFromStatus(previousStatus);
            log.setToStatus("CANCELLED");
            log.setRemark("订单取消或退款完成触发, 关联订单: " + orderId);
            log.setCreateTime(new Date());
            if (workOrderLogDao.insert(log) != 1) {
                throw new IllegalStateException("工单取消日志保存失败, 本次取消回滚");
            }
        }
    }

    /** 校验已开工的定制订单不可直接退款 / Prevents direct refunds after production starts. */
    @Override
    public void assertOrderCancellable(Integer orderId) {
        ProductionWorkOrderEntity workOrder =
                workOrderDao.selectOne(
                        new LambdaQueryWrapper<ProductionWorkOrderEntity>()
                                .eq(ProductionWorkOrderEntity::getOrderId, orderId));
        if (workOrder == null) {
            return;
        }
        Set<String> nonCancellable = Set.of("PRODUCING", "QUALITY_CHECK", "COMPLETED");
        if (nonCancellable.contains(workOrder.getStatus())) {
            throw new IllegalStateException("定制商品已进入生产，请联系客服处理退款");
        }
    }
}
