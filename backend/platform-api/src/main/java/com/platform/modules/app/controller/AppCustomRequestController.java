package com.platform.modules.app.controller;

import com.platform.annotation.LoginUser;
import com.platform.common.utils.RestResponse;
import com.platform.modules.custom.service.FormalCustomization;
import com.platform.modules.app.service.PurchaseContactPhoneService;
import com.platform.modules.mall.service.ContactPhone;
import com.platform.modules.wx.entity.WxUserEntity;
import com.platform.modules.wx.service.WxUserService;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 定制申请、商家报价及顾客确认仅对本人可见. */
@RestController
@RequestMapping("/app/customization/requests")
@RequiredArgsConstructor
public class AppCustomRequestController {
    private final FormalCustomization requests;
    private final PurchaseContactPhoneService phones;
    private final WxUserService users;

    /** 顾客主动提交所选草稿. */
    public record Submission(long snapshotId, Long sourcePostId, Long snapshotVersion, boolean assessment,
            String requestKey, String phoneGrant, boolean contactConsent, String manualPhone,
            boolean useAccountPhone) {}

    /** 查看本人最近的定制申请. */
    @GetMapping
    public RestResponse<List<FormalCustomization.Summary>> list(
            @LoginUser WxUserEntity user,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") long beforeId) {
        return RestResponse.ok(requests.mine(user.getId(), beforeId));
    }

    /** 返回当前顾客全部待确认报价数量. */
    @GetMapping("/waiting")
    public RestResponse<Integer> waiting(@LoginUser WxUserEntity user) {
        return RestResponse.ok(requests.waitingQuotes(user.getId()));
    }

    /** 复制提交时的设计配置, 该操作不建单也不扣库存. */
    @PostMapping
    public RestResponse<FormalCustomization.Request> submit(
            @LoginUser WxUserEntity user, @RequestBody Submission body) {
        if (!body.contactConsent() || body.requestKey() == null || !body.requestKey().matches("design_[A-Za-z0-9_-]{9,73}")) {
            throw new IllegalArgumentException("请补充手机号，并同意商家联系本次定制");
        }
        ContactPhone phone = body.useAccountPhone()
                ? ContactPhone.fromAccount(users.getById(user.getId()))
                : phones.resolve(user.getId(), body.requestKey(), body.phoneGrant(), body.manualPhone());
        if (phone == null) throw new IllegalArgumentException("账号没有可用手机号，请补充本次联系方式");
        return RestResponse.ok(
                requests.submit(body.snapshotId(), user.getId(), body.sourcePostId(), body.snapshotVersion(),
                        body.assessment(), phone));
    }

    /** 查看本人申请、报价和处理记录. */
    @GetMapping("/{id}")
    public RestResponse<Map<String, Object>> detail(
            @LoginUser WxUserEntity user, @PathVariable long id) {
        return RestResponse.ok(requests.customerDetail(id, user.getId()));
    }

    /** 确认或拒绝浏览到的明确报价版本. */
    @PostMapping("/{id}/decision")
    public RestResponse<Void> decide(
            @LoginUser WxUserEntity user,
            @PathVariable long id,
            @RequestBody FormalCustomization.Decision body) {
        requests.decide(id, user.getId(), body);
        return RestResponse.ok();
    }
}
