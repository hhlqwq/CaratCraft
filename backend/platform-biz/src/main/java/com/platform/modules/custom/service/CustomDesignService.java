package com.platform.modules.custom.service;

import com.platform.modules.custom.dto.CustomQuoteRequest;
import com.platform.modules.custom.entity.CustomDesignSnapshotEntity;

import java.math.BigDecimal;
import java.util.Map;

/** 定制设计服务 / Custom design service. */
public interface CustomDesignService {
    /** 有定制模板的款式必须通过已确认的正式报价购买. */
    boolean isTemplate(Integer goodsId);

    /** 保存设计草稿 / Saves a design draft. */
    Map<String, Object> saveDraft(Long userId, CustomQuoteRequest request);

    /** 归档本人指定版本草稿, 不删除关联订单历史. */
    void archive(Long id, Long userId, Long version);

    /** 获取当前用户的设计 / Gets an owned design. */
    CustomDesignSnapshotEntity getOwned(Long snapshotId, Long userId);

    /** 查询带订单关联的设计列表 / Lists owned designs with related orders. */
    Map<String, Object> listOwnedWithOrders(Long userId, int page, int limit, boolean editableOnly);

    /** 读取顾客已确认且仍有效的正式报价. */
    Map<String, Object> quoteOwned(Long snapshotId, Long userId);

    /** 重新报价并锁定设计 / Requotes and locks a design. */
    BigDecimal lockAndGetPrice(Long snapshotId, Long userId);

    /** 绑定设计与订单商品 / Binds a design to an order item. */
    void bindOrder(Long snapshotId, Long userId, Integer orderId, Integer orderGoodsId);

    /** 支付成功后生成生产工单 / Creates a work order after payment. */
    void markOrderPaid(Integer orderId);

    /** 取消关联的定制生产流程 / Cancels the related production workflow. */
    void cancelOrder(Integer orderId);

    /** 校验定制订单是否仍可退款取消 / Validates whether a custom order can be cancelled. */
    void assertOrderCancellable(Integer orderId);
}
