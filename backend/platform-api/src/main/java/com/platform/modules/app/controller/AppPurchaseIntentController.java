package com.platform.modules.app.controller;

import com.platform.annotation.LoginUser;
import com.platform.common.utils.RestResponse;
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

    /** 记录顾客明示授权的联系需求. */
    @PostMapping
    public RestResponse<?> submit(@LoginUser WxUserEntity user, @RequestBody PurchaseIntentService.Submit form) {
        return RestResponse.ok(intents.submit(user, form));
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
