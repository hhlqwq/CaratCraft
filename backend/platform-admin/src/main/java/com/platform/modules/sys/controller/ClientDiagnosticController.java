package com.platform.modules.sys.controller;

import com.platform.common.utils.RestResponse;
import com.platform.config.ClientDiagnostics;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 已登录后台账号可上报固定诊断字段, 查询及下载仍由超管专用接口控制. */
@RestController
@RequiredArgsConstructor
public class ClientDiagnosticController {
    private final ClientDiagnostics diagnostics;

    /** 记录后台客户端安全诊断事件. */
    @PostMapping("/client-diagnostic")
    public RestResponse<?> publish(@RequestBody ClientDiagnostics.Event event) {
        diagnostics.record("web", event);
        return RestResponse.ok();
    }
}
