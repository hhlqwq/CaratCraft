package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.StorefrontSettings;
import com.platform.modules.mall.service.WechatPaymentGateway;
import com.platform.modules.sys.service.ServiceSettings;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    private final ServiceSettings serviceSettings;

    /** 读取工作室当前公开店铺内容及配送规则. */
    @GetMapping
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> current() {
        authority.requireWorkspace(LIST);
        return RestResponse.ok(settings.campaignEditor());
    }

    /** 视觉选择器与发布入口使用同一已授权工作室. */
    @GetMapping("/choices")
    @RequiresPermissions(PUBLISH)
    public RestResponse<java.util.List<Map<String, Object>>> choices(
            @RequestParam(required = false) String keyword) {
        authority.requireWorkspace(PUBLISH);
        return RestResponse.ok(settings.choices(keyword));
    }

    /** 查看本店已引用素材, 复用首页编辑授权, 不开放跨机构或删除权限. */
    @GetMapping("/assets")
    @RequiresPermissions(PUBLISH)
    public RestResponse<java.util.List<Map<String, Object>>> assets(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword) {
        authority.requireWorkspace(PUBLISH);
        return RestResponse.ok(settings.assets(category, keyword));
    }

    /** 运营入口仅能链接本店的公开作品. */
    @GetMapping("/inspiration-choices")
    @RequiresPermissions(PUBLISH)
    public RestResponse<java.util.List<Map<String, Object>>> inspirationChoices(
            @RequestParam(required = false) String keyword) {
        authority.requireWorkspace(PUBLISH);
        return RestResponse.ok(settings.inspirationChoices(keyword));
    }

    /** 经营配置历史与当前工作室读取同一范围, 凭据不进入版本记录. */
    @GetMapping("/history/{section}")
    @RequiresPermissions(LIST)
    public RestResponse<java.util.List<Map<String, Object>>> history(@PathVariable String section) {
        authority.requireWorkspace(LIST);
        if ("WARRANTY".equals(section)) {
            authority.requireWorkspace("mall:care:policy");
        }
        if ("DELIVERY".equals(section)) {
            authority.requireWorkspace(DELIVERY);
        }
        return RestResponse.ok(settings.history(section));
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

    /** 使用首页维护权限重新打开本工作室的私有草稿. */
    @GetMapping("/landing/draft")
    @RequiresPermissions(PUBLISH)
    public RestResponse<Map<String, Object>> landingDraft() {
        authority.requireWorkspace(PUBLISH);
        return RestResponse.ok(settings.landingDraft());
    }

    /** 草稿沿用首页素材及商品校验, 不改当前公开内容. */
    @PostMapping("/landing/draft")
    @RequiresPermissions(PUBLISH)
    @Transactional
    public RestResponse<Map<String, Object>> saveLandingDraft(
            @RequestBody StorefrontSettings.Landing form) {
        authority.requireWorkspace(PUBLISH);
        var draft = settings.saveLandingDraft(form);
        authority.audit("保存店铺首页草稿", "商城首页", "保存工作室内部草稿");
        return RestResponse.ok(draft);
    }

    /** 配送负责人读取当前工作室的运费和内部收发货地址. */
    @GetMapping("/delivery")
    @RequiresPermissions(DELIVERY)
    public RestResponse<Map<String, Object>> deliveryDetails() {
        authority.requireWorkspace(DELIVERY);
        return RestResponse.ok(settings.deliveryDetails());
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
        String miniappId = serviceSettings.active(ServiceSettings.MINI).get("appid");
        String callback = serviceSettings.active(ServiceSettings.PAY).get("notifyUrl");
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
