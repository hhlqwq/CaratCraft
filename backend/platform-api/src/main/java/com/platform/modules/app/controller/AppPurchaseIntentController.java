package com.platform.modules.app.controller;

import com.platform.annotation.LoginUser;
import com.platform.common.utils.RestResponse;
import com.platform.modules.app.service.PurchaseContactPhoneService;
import com.platform.modules.mall.service.ContactPhone;
import com.platform.modules.mall.service.PurchaseIntentService;
import com.platform.modules.custom.service.FormalCustomization;
import com.platform.modules.sys.service.MiniappPhoneDiagnostics;
import com.platform.modules.sys.service.ServiceSettings;
import com.platform.modules.wx.entity.WxUserEntity;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 顾客提交及查询本人的联系确认记录. */
@RestController
@RequestMapping("/app/purchase-intent")
@RequiredArgsConstructor
public class AppPurchaseIntentController {
    private final PurchaseIntentService intents;
    private final PurchaseContactPhoneService phones;
    private final FormalCustomization customization;
    private final MiniappPhoneDiagnostics diagnostics;
    private final ServiceSettings settings;

    /** 微信授权只供当前账号、当前结算使用. */
    public record PhoneAuthorization(String requestKey, String code, String appId) {}

    /** 客户端只报告固定原因、页面和运行环境. */
    public record PhoneObservation(MiniappPhoneDiagnostics.ClientOutcome outcome, String environment, String entry) {}

    /** 单独记录未获得凭据的情况, 此入口不会请求微信或签发购买凭据. */
    @PostMapping("/contact-phone-observation")
    public RestResponse<?> observe(@LoginUser WxUserEntity user, @RequestBody PhoneObservation observation) {
        if (user == null || observation == null) {
            throw new IllegalArgumentException("无效的手机号诊断");
        }
        return diagnostics.recordClient(observation.outcome(), observation.environment(), observation.entry(),
                settings.active(ServiceSettings.MINI).revision())
                ? RestResponse.ok() : RestResponse.fail("诊断暂不可用");
    }

    /** 结算内容与已经核验的手机号凭据分开读取. */
    public record ContactSubmission(PurchaseIntentService.Submit checkout, String phoneGrant,
            boolean reuseDesignContact, String manualPhone, Integer addressId) {}

    /** 对微信号码返回掩码, 不接受手动填写的号码. */
    @PostMapping("/contact-phone")
    public RestResponse<?> authorize(@LoginUser WxUserEntity user, @RequestBody PhoneAuthorization form) {
        return RestResponse.ok(phones.authorize(user.getId(), form.requestKey(), form.code(), form.appId()));
    }

    /** 记录顾客明示授权的联系需求. */
    @PostMapping
    public RestResponse<?> submit(@LoginUser WxUserEntity user, @RequestBody ContactSubmission form) {
        if (form == null || form.checkout() == null) {
            throw new IllegalArgumentException("请更新小程序后，通过微信授权手机号再提交购买需求");
        }
        if (!form.checkout().consent()) {
            throw new IllegalArgumentException("请授权商家就本次需求联系你");
        }
        var checkout = form.checkout();
        if (form.addressId() != null) return RestResponse.ok(intents.submitWithAddress(user, checkout, form.addressId()));
        ContactPhone phone;
        if (form.reuseDesignContact() && checkout.designId() != null && checkout.quoteVersion() != null) {
            phone = customization.purchaseContact(checkout.designId(), user.getId(), checkout.quoteVersion());
            if (phone == null) throw new IllegalArgumentException("本次定制没有可复用的手机号，请补充联系方式");
        } else {
            phone = phones.resolve(user.getId(), checkout.requestKey(), form.phoneGrant(), form.manualPhone());
        }
        return RestResponse.ok(intents.submit(user, new PurchaseIntentService.Submit(
                checkout.type(), checkout.checkoutId(), checkout.requestKey(), checkout.expectedAmount(),
                checkout.items(), phone.number(), checkout.consent(), checkout.designId(), checkout.quoteVersion(),
                checkout.termsVersion()), phone.source()));
    }

    /** 顾客确认复用前只查看同一申请的掩码. */
    @GetMapping("/design-contact")
    public RestResponse<?> designContact(@LoginUser WxUserEntity user, @RequestParam long designId,
            @RequestParam int quoteVersion) {
        ContactPhone phone = customization.purchaseContact(designId, user.getId(), quoteVersion);
        return RestResponse.ok(java.util.Map.of(
                "masked", phone == null ? "" : PurchaseContactPhoneService.mask(phone.number()),
                "phone", phone == null ? "" : phone.number()));
    }

    /** 分页返回本人提交记录. */
    @GetMapping
    public RestResponse<?> list(@LoginUser WxUserEntity user, @RequestParam(defaultValue = "1") int page) {
        return RestResponse.ok(intents.list(user.getId(), null, null, page));
    }

    /** 查询本人记录及买卖双方看到的冻结明细. */
    @GetMapping("/{id}")
    public RestResponse<?> detail(@LoginUser WxUserEntity user, @PathVariable long id) {
        return RestResponse.ok(intents.detail(id, user.getId(), null));
    }

    /** 顾客可撤回仍在联系过程中的记录. */
    @PostMapping("/{id}/cancel")
    public RestResponse<?> cancel(@LoginUser WxUserEntity user, @PathVariable long id,
            @RequestBody PurchaseIntentService.Action action) {
        intents.change(id, user.getId(), null, action);
        return RestResponse.ok();
    }
}
