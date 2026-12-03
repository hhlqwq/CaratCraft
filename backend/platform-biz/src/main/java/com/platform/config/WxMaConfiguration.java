/*
 *
 *      Copyright (c) 2018-2099, hehailong All rights reserved.
 *
 *  Redistribution and use in source and binary forms, with or without
 *  modification, are permitted provided that the following conditions are met:
 *
 * Redistributions of source code must retain the above copyright notice,
 *  this list of conditions and the following disclaimer in the
 *  documentation and/or other materials provided with the distribution.
 *  Neither the name of the openwtai.com developer nor the names of its
 *  contributors may be used to endorse or promote products derived from
 *  this software without specific prior written permission.
 *  Author: hehailong(845367567@qq.com)
 *
 */
package com.platform.config;

import cn.binarywang.wx.miniapp.api.WxMaAnalysisService;
import cn.binarywang.wx.miniapp.api.WxMaMsgService;
import cn.binarywang.wx.miniapp.api.WxMaQrcodeService;
import cn.binarywang.wx.miniapp.api.WxMaService;
import cn.binarywang.wx.miniapp.api.impl.WxMaMsgServiceImpl;
import cn.binarywang.wx.miniapp.api.impl.WxMaServiceImpl;
import cn.binarywang.wx.miniapp.bean.WxMaCodeLineColor;
import cn.binarywang.wx.miniapp.bean.WxMaKefuMessage;
import cn.binarywang.wx.miniapp.config.impl.WxMaRedisBetterConfigImpl;
import cn.binarywang.wx.miniapp.message.WxMaMessageHandler;
import cn.binarywang.wx.miniapp.message.WxMaMessageRouter;

import com.platform.common.utils.Constant;
import com.platform.modules.sys.service.ServiceSettings;
import com.platform.modules.sys.service.ServiceSettings.RuntimeSettings;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import me.chanjar.weixin.common.bean.result.WxMediaUploadResult;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.common.redis.RedisTemplateWxRedisOps;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.File;

/**
 * wechat ma configuration
 *
 * @author hehailong
 */
@RequiredArgsConstructor
@Slf4j
@Configuration
@EnableConfigurationProperties(WxMaProperties.class)
public class WxMaConfiguration {
    private final WxMaProperties properties;
    private final StringRedisTemplate stringRedisTemplate;
    private final ServiceSettings settings;
    private final VersionedChannelClient<WxMaService> clients = new VersionedChannelClient<>();

    /** 装配小程序SDK服务及当前账号配置. */
    @Bean
    public WxMaService wxMaService() {
        return VersionedChannelClient.delegate(WxMaService.class,
                () -> clients.resolve(settings.active(ServiceSettings.MINI), this::createClient));
    }

    /** 提供小程序二维码相关SDK能力. */
    @Bean
    public WxMaQrcodeService wxMaQrcodeService() {
        return VersionedChannelClient.delegate(WxMaQrcodeService.class, () -> wxMaService().getQrcodeService());
    }

    /** 提供小程序数据分析相关SDK能力. */
    @Bean
    public WxMaAnalysisService wxMaAnalysisService() {
        return VersionedChannelClient.delegate(WxMaAnalysisService.class, () -> wxMaService().getAnalysisService());
    }

    /** 提供小程序消息相关SDK能力. */
    @Bean
    public WxMaMsgService wxMaMsgService(WxMaService service) {
        return new WxMaMsgServiceImpl(service);
    }

    /** 切换生效版本时隔离 SDK access-token 缓存. */
    private WxMaService createClient(RuntimeSettings binding) {
        var storage = new WxMaRedisBetterConfigImpl(
                new RedisTemplateWxRedisOps(stringRedisTemplate),
                binding.revision() == 0 ? Constant.WX_MA_CONFIG : Constant.WX_MA_CONFIG + ":" + binding.revision());
        storage.setAppid(binding.get("appid"));
        storage.setSecret(binding.get("secret"));
        storage.setToken(binding.get("token"));
        storage.setAesKey(binding.get("aesKey"));
        storage.setMsgDataFormat(properties.getMsgDataFormat());
        WxMaService service = new WxMaServiceImpl();
        service.setWxMaConfig(storage);
        return service;
    }

    /** 构建当前微信消息处理路由. */
    @Bean
    public WxMaMessageRouter newRouter(WxMaService service) {
        final WxMaMessageRouter router = new WxMaMessageRouter(service);
        router.rule()
                .handler(logHandler)
                .next()
                .rule()
                .async(false)
                .content("旗舰版")
                .handler(textHandler)
                .end()
                .rule()
                .async(false)
                .content("推广")
                .handler(qrcodeHandler)
                .end();
        return router;
    }

    private final WxMaMessageHandler logHandler = (message, context, service, sessionManager) -> {
        log.debug("收到微信小程序消息");
        return null;
    };

    private final WxMaMessageHandler textHandler =
            (wxMessage, context, service, sessionManager) -> {
                service.getMsgService()
                        .sendKefuMsg(
                                WxMaKefuMessage.newTextBuilder()
                                        .content(
                                                "您好，旗舰版支持多商户模式，使用uni-app重构移动端，支持iOS、Android、H5、以及微信小程序等多个平台。如有需要请加客服微信（15209831990）咨询")
                                        .toUser(wxMessage.getFromUser())
                                        .build());
                return null;
            };

    private final WxMaMessageHandler qrcodeHandler =
            (wxMessage, context, service, sessionManager) -> {
                try {
                    String page = "/pages/index/index?referrer=" + wxMessage.getFromUser();
                    final File file =
                            service.getQrcodeService()
                                    .createWxaCode(
                                            page,
                                            "release",
                                            500,
                                            false,
                                            new WxMaCodeLineColor("0", "0", "0"),
                                            true);
                    WxMediaUploadResult uploadResult =
                            service.getMediaService().uploadMedia("image", file);
                    service.getMsgService()
                            .sendKefuMsg(
                                    WxMaKefuMessage.newImageBuilder()
                                            .mediaId(uploadResult.getMediaId())
                                            .toUser(wxMessage.getFromUser())
                                            .build());
                } catch (WxErrorException e) {
                    e.printStackTrace();
                }

                return null;
            };
}
