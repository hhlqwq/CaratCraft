package com.platform.modules.app.controller;

import com.platform.annotation.IgnoreAuth;
import com.platform.common.utils.RestResponse;
import com.platform.modules.mall.service.StorefrontSettings;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 公开店铺配置仅包含商家已保存的首页、实拍照片和配送部分. */
@RestController
@RequestMapping("/app/merchant/storefront")
@RequiredArgsConstructor
public class AppStorefrontController {
    private final StorefrontSettings settings;

    /** 访客可浏览已发布的首页及配送说明. */
    @IgnoreAuth
    @GetMapping
    public RestResponse<Map<String, Object>> current() {
        return RestResponse.ok(settings.current());
    }
}
