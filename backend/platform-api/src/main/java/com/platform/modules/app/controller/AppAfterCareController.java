package com.platform.modules.app.controller;

import com.platform.annotation.LoginUser;
import com.platform.common.utils.RestResponse;
import com.platform.modules.mall.service.AfterCareService;
import com.platform.modules.wx.entity.WxUserEntity;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 本人维修、改款、报价确认与服务费用查询. */
@RestController
@RequestMapping("/app/care")
@RequiredArgsConstructor
public class AppAfterCareController {
    private final AfterCareService care;

    /** 分页查看仅属于本人的售后记录. */
    @GetMapping
    public RestResponse<Map<String, Object>> list(
            @LoginUser WxUserEntity user, @RequestParam(defaultValue = "1") int page) {
        return RestResponse.ok(care.list(null, user.getId(), null, page, null));
    }

    /** 本店商品售后申请使用本人真实订单. */
    @PostMapping
    public RestResponse<Long> open(
            @LoginUser WxUserEntity user, @RequestBody AfterCareService.Intake form) {
        return RestResponse.ok(care.openCustomer(user.getId(), form));
    }

    /** 获取本人售后处理、往返物流及付款明细. */
    @GetMapping("/{id}")
    public RestResponse<Map<String, Object>> detail(
            @LoginUser WxUserEntity user, @PathVariable long id) {
        return RestResponse.ok(care.detail(id, null, user.getId()));
    }

    /** 顾客只可登记寄回及确认收到. */
    @PostMapping("/{id}/process")
    public RestResponse<Void> action(
            @LoginUser WxUserEntity user,
            @PathVariable long id,
            @RequestBody AfterCareService.Action form) {
        care.customerAction(id, user.getId(), form);
        return RestResponse.ok();
    }

    /** 保存顾客对报价及旧配件处理的明确选择. */
    @PostMapping("/{id}/decision")
    public RestResponse<Void> decide(
            @LoginUser WxUserEntity user,
            @PathVariable long id,
            @RequestBody AfterCareService.Decision form) {
        care.decide(id, user.getId(), form);
        return RestResponse.ok();
    }

    /** 已关闭的旧费用订单允许重新获取相同金额. */
    @PostMapping("/{id}/renew")
    public RestResponse<Void> renew(
            @LoginUser WxUserEntity user, @PathVariable long id, @RequestParam int revision) {
        care.renewFee(id, user.getId(), revision);
        return RestResponse.ok();
    }

    /** 保存一份属于本人、基于历史订单的改款草稿. */
    @PostMapping("/{id}/design")
    public RestResponse<Map<String, Object>> copyDesign(
            @LoginUser WxUserEntity user, @PathVariable long id) {
        return RestResponse.ok(care.copyDesign(id, user.getId()));
    }

    /** 照片存储不向公开静态路径暴露. */
    @GetMapping("/{id}/photo/{image}")
    public ResponseEntity<byte[]> photo(
            @LoginUser WxUserEntity user, @PathVariable long id, @PathVariable long image) {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore())
                .body(care.photo(id, image, null, user.getId()));
    }
}
