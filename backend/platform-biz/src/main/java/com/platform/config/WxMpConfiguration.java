/*
 *
 *      Copyright (c) 2018-2099, hehailong All rights reserved.
 *
 *  Redistribution and use in source and binary forms, with or without
 *  modification, are permitted provided that the following conditions are met:
 *
 * Redistributions of source code must retain the above copyright notice,
 *  this list of conditions and the following disclaimer.
 *  Redistributions in binary form must reproduce the above copyright
 *  notice, this list of conditions and the following disclaimer in the
 *  documentation and/or other materials provided with the distribution.
 *  Neither the name of the openwtai.com developer nor the names of its
 *  contributors may be used to endorse or promote products derived from
 *  this software without specific prior written permission.
 *  Author: hehailong(845367567@qq.com)
 *
 */
package com.platform.config;

import com.platform.common.utils.Constant;
import com.platform.modules.sys.service.ServiceSettings;
import com.platform.modules.sys.service.ServiceSettings.RuntimeSettings;

import lombok.RequiredArgsConstructor;

import me.chanjar.weixin.common.redis.RedisTemplateWxRedisOps;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.api.impl.WxMpServiceImpl;
import me.chanjar.weixin.mp.config.impl.WxMpRedisConfigImpl;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * wechat mp configuration
 *
 * @author hehailong
 */
@RequiredArgsConstructor
@Configuration
@EnableConfigurationProperties(WxMpProperties.class)
public class WxMpConfiguration {
    private final StringRedisTemplate stringRedisTemplate;
    private final ServiceSettings settings;
    private final VersionedChannelClient<WxMpService> clients = new VersionedChannelClient<>();

    /** 装配公众号SDK服务及账号配置. */
    @Bean
    public WxMpService wxMpService() {
        return VersionedChannelClient.delegate(WxMpService.class,
                () -> clients.resolve(settings.active(ServiceSettings.MP), this::createClient));
    }

    /** 不将新公众号版本复用旧 access-token 缓存. */
    private WxMpService createClient(RuntimeSettings binding) {
        var storage = new WxMpRedisConfigImpl(
                new RedisTemplateWxRedisOps(stringRedisTemplate),
                binding.revision() == 0 ? Constant.WX_MP_CONFIG : Constant.WX_MP_CONFIG + ":" + binding.revision());
        storage.setAppId(binding.get("appid"));
        storage.setSecret(binding.get("secret"));
        storage.setToken(binding.get("token"));
        storage.setAesKey(binding.get("aesKey"));
        WxMpService service = new WxMpServiceImpl();
        service.setWxMpConfigStorage(storage);
        return service;
    }
}
