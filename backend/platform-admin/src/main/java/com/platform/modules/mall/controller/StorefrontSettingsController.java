package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.StorefrontSettings;
import com.platform.modules.mall.service.WechatPaymentGateway;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 固定布局店铺配置, 配送变更与支付诊断具备独立授权. */
@RestController
@RequestMapping("/merchant/storefront")
@RequiredArgsConstructor
public class StorefrontSettingsController {
    private static final String LIST = "merchant:storefront:list";
    private static final String PUBLISH = "merchant:storefront:publish";
    private static final String DELIVERY = "merchant:delivery:update";
    private static final String PAYMENT = "merchant:payment:status";
    private final StorefrontSettings settings;
    private final StaffAuthority authority;
    private final ObjectProvider<WechatPaymentGateway> gateway;

    @Value("${wx.miniapp.appid:}")
    private String miniappId;

    @Value("${wx.pay.baseNotifyUrl:}")
    private String callback;

    /** 读取工作室当前公开店铺内容及配送规则. */
    @GetMapping
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> current() {
        authority.requireWorkspace(LIST);
        return RestResponse.ok(settings.current());
    }

    /** 发布固定布局和实际实拍图, 不修改支付及账户配置. */
    @PostMapping("/landing")
    @RequiresPermissions(PUBLISH)
    @Transactional
    public RestResponse<Void> landing(@RequestBody StorefrontSettings.Landing form) {
        authority.requireWorkspace(PUBLISH);
        settings.landing(form);
        authority.audit("发布店铺首页", "商城首页", "更新工作室公开内容");
        return RestResponse.ok();
    }

    /** 限定经营配送定价权限, 已有订单价款继续保留. */
    @PostMapping("/delivery")
    @RequiresPermissions(DELIVERY)
    @Transactional
    public RestResponse<Void> delivery(@RequestBody StorefrontSettings.Delivery form) {
        authority.requireWorkspace(DELIVERY);
        settings.delivery(form);
        authority.audit("更新配送规则", "商品运费", "新结算采用已发布配置");
        return RestResponse.ok();
    }

    /** 检查真实运行配置, 浏览器只得到布尔状态及有限标识. */
    @GetMapping("/payment")
    @RequiresPermissions(PAYMENT)
    public RestResponse<Map<String, Object>> payment() {
        authority.requireWorkspace(PAYMENT);
        WechatPaymentGateway active = gateway.getIfAvailable();
        String last =
                miniappId.isBlank() ? "" : miniappId.substring(Math.max(0, miniappId.length() - 4));
        return RestResponse.ok(
                Map.of(
                        "configured",
                        active != null,
                        "applicationMatches",
                        active != null && !miniappId.isBlank() && miniappId.equals(active.appId()),
                        "httpsCallback",
                        callback.startsWith("https://"),
                        "maskedAppId",
                        last.isBlank() ? "" : "••••" + last));
    }
}
