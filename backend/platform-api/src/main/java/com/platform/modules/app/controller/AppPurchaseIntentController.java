package com.platform.modules.app.controller;

import com.platform.annotation.LoginUser;
import com.platform.common.utils.RestResponse;
import com.platform.modules.app.service.PurchaseContactPhoneService;
import com.platform.modules.mall.service.PurchaseIntentService;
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

    /** 微信授权只供当前账号、当前结算使用. */
    public record PhoneAuthorization(String requestKey, String code) {}

    /** 结算内容与已经核验的手机号凭据分开读取. */
    public record ContactSubmission(PurchaseIntentService.Submit checkout, String phoneGrant) {}

    /** 对微信号码返回掩码, 不接受手动填写的号码. */
    @PostMapping("/contact-phone")
    public RestResponse<?> authorize(@LoginUser WxUserEntity user, @RequestBody PhoneAuthorization form) {
        return RestResponse.ok(phones.authorize(user.getId(), form.requestKey(), form.code()));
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
        String phone = phones.contactPhone(user.getId(), checkout.requestKey(), form.phoneGrant());
        return RestResponse.ok(intents.submit(user, new PurchaseIntentService.Submit(
                checkout.type(), checkout.checkoutId(), checkout.requestKey(), checkout.expectedAmount(),
                checkout.items(), phone, checkout.consent(), checkout.designId(), checkout.quoteVersion(),
                checkout.termsVersion())));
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
