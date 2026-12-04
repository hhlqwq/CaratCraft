package com.platform.modules.custom.service;

import com.platform.modules.custom.dto.CustomQuoteRequest;

import java.util.Map;

/** 定制报价服务 / Custom quote service. */
public interface CustomQuoteService {
    /**
     * 根据服务端商品与组件数据计算报价 / Calculates a quote from server-side data.
     *
     * @param request 用户选择 / customer selection
     * @return 可展示并可冻结的报价明细 / quote breakdown
     */
    Map<String, Object> quote(CustomQuoteRequest request);

    /** 校验草稿结构, 无法制作时返回原因并允许保存原始配置. */
    Map<String, Object> quoteDraft(CustomQuoteRequest request);

    /** 预先核对链材和可制作长度, 无需先完成珍珠排列. */
    default Map<String, Object> basis(CustomQuoteRequest request) {
        throw new UnsupportedOperationException("此定制报价未提供基础尺寸校验");
    }
}
