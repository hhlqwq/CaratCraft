package com.platform.modules.custom.dto;

import lombok.Data;

import java.util.List;

/** DIY报价请求 / DIY quote request. */
@Data
public class CustomQuoteRequest {
    private Integer goodsId;
    private List<Long> optionIds;
    // 有序材料实例, 同一选项可以重复; null表示历史单选模型.
    private List<Long> arrangementOptionIds;
    private String engraving;
    private String designName;
    private String previewUrl;
    private String previewPng;
    private String previewThumbnailPng;
    private Boolean freeStyle;
    private Boolean recreatedStyle;
    private Boolean assessment;
    private String notes;
    private java.math.BigDecimal referenceEstimate;
    private Long draftId;
    private Long version;
    private java.math.BigDecimal neckCircumferenceMm;
    private java.math.BigDecimal targetLengthMm;
    private java.math.BigDecimal layoutSpacingMm;
    private java.math.BigDecimal layoutOffsetMm;
}
