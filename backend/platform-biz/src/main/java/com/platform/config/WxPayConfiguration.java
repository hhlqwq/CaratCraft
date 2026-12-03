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

import com.platform.modules.mall.service.WechatPaymentGateway;
import com.platform.modules.mall.service.WechatV3PaymentGateway;
import com.platform.modules.sys.service.PaymentKeyMaterial;
import com.platform.modules.sys.service.ServiceSettings;
import com.platform.modules.sys.service.ServiceSettings.RuntimeSettings;
import com.wechat.pay.java.core.RSAPublicKeyConfig;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import com.wechat.pay.java.service.refund.RefundService;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Scope;

import java.security.GeneralSecurityException;
import java.util.stream.Stream;
import org.springframework.context.annotation.Configuration;

/**
 * 装配直连商户 APIv3, 使用微信支付公钥验签.
 *
 * @author Binary Wang
 */
@Configuration
@EnableConfigurationProperties(WxPayProperties.class)
public class WxPayConfiguration {
    private final VersionedChannelClient<WechatPaymentGateway> clients = new VersionedChannelClient<>();

    /** 同一业务请求获取一个不可变网关, 未配置继续返回空. */
    @Bean
    @Scope("prototype")
    public WechatPaymentGateway wxService(WxPayProperties properties, ServiceSettings settings) {
        return clients.resolve(settings.active(ServiceSettings.PAY), value -> gateway(properties, value));
    }

    /** 保持旧部署的只读挂载读取, 新版凭据只从已解密的内存快照装配. */
    private WechatPaymentGateway gateway(WxPayProperties properties, RuntimeSettings value) {
        if (Stream.of("appid", "mchId", "merchantSerialNumber", "apiV3Key", "publicKeyId")
                .anyMatch(field -> value.get(field).isBlank())) {
            return null;
        }
        var builder = new RSAPublicKeyConfig.Builder()
                .merchantId(value.get("mchId"))
                .merchantSerialNumber(value.get("merchantSerialNumber"))
                .apiV3Key(value.get("apiV3Key"))
                .publicKeyId(value.get("publicKeyId"));
        try {
            if (value.revision() == 0) {
                if (properties.getPrivateKeyPath() == null || properties.getPrivateKeyPath().isBlank()
                        || properties.getPublicKeyPath() == null || properties.getPublicKeyPath().isBlank()) return null;
                builder.privateKeyFromPath(properties.getPrivateKeyPath())
                        .publicKeyFromPath(properties.getPublicKeyPath());
            } else {
                builder.privateKey(PaymentKeyMaterial.privateKey(value.get("privateKey")))
                        .publicKey(PaymentKeyMaterial.publicKey(value.get("publicKey")));
            }
            var config = builder.build();
            return new WechatV3PaymentGateway(
                    value.get("appid"), value.get("mchId"),
                    new JsapiServiceExtension.Builder().config(config).build(),
                    new RefundService.Builder().config(config).build(),
                    new NotificationParser(config));
        } catch (GeneralSecurityException | RuntimeException error) {
            throw new IllegalStateException("微信支付证书或密钥配置无效");
        }
    }
}
