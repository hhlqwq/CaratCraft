package com.platform.modules.app.controller;

import com.platform.common.utils.RestResponse;
import com.platform.config.ClientDiagnostics;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 仅由已登录的小程序会话提交有界客户端诊断数据. */
@RestController
@RequiredArgsConstructor
public class ClientDiagnosticController {
    private final ClientDiagnostics diagnostics;

    /** 记录小程序客户端安全诊断事件, 沿用现有小程序鉴权拦截器. */
    @PostMapping("/app/client-diagnostic")
    public RestResponse<?> publish(@RequestBody ClientDiagnostics.Event event) {
        diagnostics.record("miniapp", event);
        return RestResponse.ok();
    }
}
