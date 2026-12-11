package com.platform.modules.sys.controller;

import com.platform.common.annotation.SysLog;
import com.platform.common.utils.RestResponse;
import com.platform.modules.sys.service.BackOfficePermissions;
import com.platform.modules.sys.service.PlatformConsole;
import com.platform.modules.sys.service.ServiceSettings;
import com.platform.modules.sys.service.MiniappPhoneDiagnostics;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 仅超管访问, 所有输入只经固定服务字段校验, 不透传维护命令. */
@RestController
@RequestMapping("/platform/service-settings")
@RequiredArgsConstructor
@RequiresPermissions(BackOfficePermissions.PLATFORM_SETTINGS)
public class PlatformServiceSettingsController {
    private final ServiceSettings settings;
    private final PlatformConsole console;
    private final MiniappPhoneDiagnostics phoneDiagnostics;

    /** 单一入口展示生效、安全回退和启动依赖状态. */
    @GetMapping
    public RestResponse<?> describe() {
        console.requirePlatform();
        var result = new java.util.LinkedHashMap<>(settings.describe());
        result.put("miniappPhone", phoneDiagnostics.latest());
        result.put("miniappPhoneClient", phoneDiagnostics.latestClient());
        return RestResponse.ok(result);
    }

    /** 新值只保存成待生效版本, 审计不包含表单. */
    @PostMapping("/save")
    @SysLog("保存环境与服务设置草稿")
    public RestResponse<?> save(@RequestBody Save request) {
        console.requirePlatform();
        return RestResponse.ok(settings.save(request.channel(), request.revision(), request.fields()));
    }

    /** 超管确认后原子交换当前生效指针. */
    @PostMapping("/apply")
    @SysLog("生效或回退环境与服务设置")
    public RestResponse<?> apply(@RequestBody Apply request) {
        console.requirePlatform();
        if (!request.confirmed()) throw new IllegalArgumentException("请确认变更后的服务影响");
        long revision = settings.apply(request.channel(), request.revision(), request.rollback());
        return RestResponse.ok(Map.of("revision", revision));
    }

    /** 固定的写入契约; 避免密钥在通用调试中通过 toString 输出. */
    public record Save(String channel, long revision, Map<String, String> fields) {
        /** 仅输出审计允许的操作对象. */
        @Override
        public String toString() {
            return "ServiceSettingsSave[revision=" + revision + "]";
        }
    }

    /** 客户端显式提交当前版本和生效或回退意图. */
    public record Apply(String channel, long revision, boolean rollback, boolean confirmed) {}
}
