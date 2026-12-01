package com.platform.modules.app.controller;

import com.platform.annotation.IgnoreAuth;
import com.platform.annotation.LoginUser;
import com.platform.common.utils.RestResponse;
import com.platform.modules.community.InspirationService;
import com.platform.modules.wx.entity.WxUserEntity;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 访客读取公开灵感, 身份验证后记录真实转化动作及个人收藏. */
@RestController
@RequestMapping("/app/inspiration")
@RequiredArgsConstructor
public class AppInspirationController {
    private final InspirationService inspiration;

    /** 公开作品的在售同款信息. */
    @IgnoreAuth
    @GetMapping("/{id}")
    public RestResponse<Map<String, Object>> target(@PathVariable long id) {
        return RestResponse.ok(inspiration.publicTarget(id));
    }

    /** 请求不包含可伪造的顾客身份. */
    public record Mark(String action, boolean enabled) {}

    /** 按本人身份登记去重访问、点击及收藏. */
    @PostMapping("/{id}")
    public RestResponse<Map<String, Object>> mark(
            @LoginUser WxUserEntity user, @PathVariable long id, @RequestBody Mark body) {
        return RestResponse.ok(inspiration.mark(id, user.getId(), body.action(), body.enabled()));
    }

    /** 获取仍公开的本人收藏, 下架的作品不允许直达. */
    @GetMapping("/favorites")
    public RestResponse<List<Map<String, Object>>> favorites(@LoginUser WxUserEntity user) {
        return RestResponse.ok(inspiration.favorites(user.getId()));
    }
}
