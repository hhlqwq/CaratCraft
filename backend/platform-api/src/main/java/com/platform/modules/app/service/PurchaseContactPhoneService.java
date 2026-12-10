package com.platform.modules.app.service;

import cn.binarywang.wx.miniapp.api.WxMaService;
import com.platform.modules.mall.service.LegalDocumentService;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import me.chanjar.weixin.common.error.WxErrorException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/** 仅向当前购买会话提供限时手机号授权, 不更新公开资料或客户档案. */
@Service
@RequiredArgsConstructor
public class PurchaseContactPhoneService {
    private final WxMaService wechat;
    private final StringRedisTemplate redis;
    private final LegalDocumentService legal;

    /** 通过微信核实号码, 客户端只收到掩码和与本次结算绑定的凭据. */
    public Map<String, String> authorize(long userId, String requestKey, String code) {
        legal.requireAccepted(userId);
        if (code == null || code.isBlank() || code.length() > 256) {
            throw new IllegalArgumentException("微信未返回手机号，请重新授权");
        }
        var config = wechat.getWxMaConfig();
        if (config == null || config.getAppid() == null || config.getAppid().isBlank()
                || config.getSecret() == null || config.getSecret().isBlank()) {
            throw new IllegalArgumentException("店铺的微信手机号授权暂不可用");
        }
        String grant = UUID.randomUUID().toString();
        String key = redisKey(userId, requestKey, grant);
        try {
            var number = wechat.getUserService().getPhoneNoInfo(code);
            String phone = number == null ? null : number.getPurePhoneNumber();
            if (phone == null || !phone.matches("1[3-9][0-9]{9}")) {
                throw new IllegalArgumentException("微信未返回受支持的手机号码，请重新授权");
            }
            redis.opsForValue().set(key, phone, Duration.ofMinutes(30));
            return Map.of("grant", grant, "masked", phone.substring(0, 3) + "****" + phone.substring(7));
        } catch (WxErrorException failure) {
            throw new IllegalArgumentException("获取微信手机号失败，请重新授权");
        }
    }

    /** 凭据只可供同一账号和结算复核, 保留网络重试所需的有效期. */
    public String contactPhone(long userId, String requestKey, String grant) {
        String phone = redis.opsForValue().get(redisKey(userId, requestKey, grant));
        if (phone == null) throw new IllegalArgumentException("本次手机号授权已失效，请重新授权");
        return phone;
    }

    /** 键内仅接受结算使用的已知格式, 不接受号码或客户端路径. */
    private String redisKey(long userId, String requestKey, String grant) {
        if (requestKey == null || !requestKey.matches("[A-Za-z0-9_-]{16,80}")
                || grant == null || !grant.matches("[0-9a-f-]{36}")) {
            throw new IllegalArgumentException("请先取得本次购买的微信手机号授权");
        }
        return "caratcraft:purchase-phone:" + userId + ":" + requestKey + ":" + grant;
    }
}
