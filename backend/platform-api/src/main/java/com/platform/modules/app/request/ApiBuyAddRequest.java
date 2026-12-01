package com.platform.modules.app.request;

import lombok.Data;

@Data
public class ApiBuyAddRequest {
    private Integer goodsId;
    private Integer productId;
    private Integer number;
    private Long designSnapshotId;
    private Long sourcePostId;
}
