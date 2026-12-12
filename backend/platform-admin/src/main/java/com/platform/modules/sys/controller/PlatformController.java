package com.platform.modules.sys.controller;

import com.platform.common.annotation.SysLog;
import com.platform.common.utils.RestResponse;
import com.platform.modules.sys.service.BackOfficePermissions;
import com.platform.modules.sys.service.MaintenanceClient;
import com.platform.modules.sys.service.PlatformConsole;
import com.platform.modules.sys.service.PlatformWorkspace;

import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

/** 超管固定操作入口, 各接口独立鉴权且不接受任意维护命令. */
@RestController
@RequestMapping("/platform")
@RequiredArgsConstructor
public class PlatformController {
    private final PlatformConsole console;
    private final PlatformWorkspace workspace;
    private final MaintenanceClient maintenance;
    private final com.platform.modules.sys.service.HostMonitorService hostMonitor;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    /** 获取平台系统总览. */
    @GetMapping("/overview")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_OVERVIEW)
    public RestResponse<?> overview() {
        return RestResponse.ok(console.overview());
    }

    /** 获取默认工作室基本资料. */
    @GetMapping("/workspace")
    @RequiresPermissions(BackOfficePermissions.MANAGE_MERCHANTS)
    public RestResponse<?> workspace() {
        console.requirePlatform();
        return RestResponse.ok(workspace.get());
    }

    /** 只更新明确允许的工作室名称. */
    @PostMapping("/workspace")
    @RequiresPermissions(BackOfficePermissions.MANAGE_MERCHANTS)
    @SysLog("修改工作室基本信息")
    public RestResponse<?> workspace(@RequestBody Map<String, String> request) {
        console.requirePlatform();
        if (!request.keySet().equals(java.util.Set.of("name"))) {
            throw new IllegalArgumentException("仅允许修改工作室名称");
        }
        workspace.rename(request.get("name"));
        return RestResponse.ok();
    }

    /** 获取真实宿主及容器监控. */
    @GetMapping("/monitor")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_MONITOR)
    public RestResponse<?> monitor() {
        console.requirePlatform();
        var result =
                (com.fasterxml.jackson.databind.node.ObjectNode)
                        console.maintenanceState("monitor");
        result.set("jvm", json.valueToTree(hostMonitor.currentJvm()));
        return RestResponse.ok(result);
    }

    /** 获取独立的软件发行记录. */
    @GetMapping("/release")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    public RestResponse<?> release() {
        console.requirePlatform();
        return RestResponse.ok(maintenance.read("release"));
    }

    /** 备份列表独立于资源盘点, 不提供下载路径及执行入口. */
    @GetMapping("/backup-inventory")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    public RestResponse<?> backups() {
        console.requirePlatform();
        return RestResponse.ok(maintenance.read("backup-inventory"));
    }

    /** 读取超管专用的资源清理预览. */
    @GetMapping("/resource-preview")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    public RestResponse<?> resourcePreview() {
        console.requirePlatform();
        return RestResponse.ok(maintenance.read("resource-preview"));
    }

    /** 二次确认后执行有限候选, 维护服务会在锁内重新检查保护范围. */
    @PostMapping("/resource-cleanup")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    @SysLog("清理平台历史资源")
    public RestResponse<?> resourceCleanup(@RequestBody com.fasterxml.jackson.databind.JsonNode confirmation) {
        console.requirePlatform();
        if (!confirmation.isObject() || confirmation.size() != 3
                || !confirmation.path("plan").asText("").matches("[a-f0-9]{64}")
                || !confirmation.path("expires").isIntegralNumber()
                || !confirmation.path("selected").isArray()
                || confirmation.path("selected").size() > 24
                || confirmation.toString().length() > 4096) {
            throw new IllegalArgumentException("清理确认无效，请重新预览");
        }
        return RestResponse.ok(maintenance.cleanupResources(confirmation));
    }

    /** 校验已登记的固定备份, 不读取备份内容或调用恢复操作. */
    @PostMapping("/backup-check")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    @SysLog("校验平台备份")
    public RestResponse<?> backupCheck(@RequestBody com.fasterxml.jackson.databind.JsonNode backup) {
        console.requirePlatform();
        String id = backup.path("id").asText("");
        String kind = backup.path("kind").asText("");
        if (!backup.isObject() || backup.size() != 2 || !id.matches("[0-9a-fT+Z.\\-]{8,64}")
                || !java.util.Set.of("startup", "upgrade").contains(kind)) {
            throw new IllegalArgumentException("备份校验参数无效");
        }
        return RestResponse.ok(maintenance.checkBackup(backup));
    }

    /** 获取持久升级进度并同步重要结果到统一审计. */
    @GetMapping("/jobs")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    public RestResponse<?> jobs() {
        return RestResponse.ok(console.jobs());
    }

    /** 流式上传发行包, 校验通过后仍需明确确认才执行. */
    @PostMapping(value = "/packages", consumes = "application/octet-stream")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    @SysLog("校验离线发行包")
    public RestResponse<?> upload(HttpServletRequest request) throws IOException {
        console.requirePlatform();
        return RestResponse.ok(
                maintenance.upload(
                        request.getInputStream(),
                        request.getContentLengthLong(),
                        request.getHeader("X-Upgrade-Task")));
    }

    /** 将限时只读凭证写入任务状态路径专用的HttpOnly Cookie. */
    @PostMapping("/progress-ticket")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    public RestResponse<?> progressTicket(
            @RequestBody Task task,
            HttpServletRequest request,
            jakarta.servlet.http.HttpServletResponse response) {
        console.requirePlatform();
        var grant = maintenance.progressTicket(task.id());
        var cookie =
                org.springframework.http.ResponseCookie.from(
                                "cc_progress", grant.path("ticket").asText())
                        .httpOnly(true)
                        .sameSite("Strict")
                        .path("/maintenance-progress/status")
                        .secure(
                                request.isSecure()
                                        || "https".equals(request.getHeader("X-Forwarded-Proto")))
                        .maxAge(grant.path("maxAge").asInt())
                        .build();
        response.addHeader("Set-Cookie", cookie.toString());
        response.setHeader("Cache-Control", "no-store");
        return RestResponse.ok(Map.of("id", grant.path("id").asText()));
    }

    /** 确认升级持久任务, 不在Web请求中执行部署. */
    @PostMapping("/confirm")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    @SysLog("确认离线升级")
    public RestResponse<?> confirm(@RequestBody Task request) {
        console.requirePlatform();
        return RestResponse.ok(maintenance.action("confirm", request.id()));
    }

    /** 明确请求恢复失败任务的一致备份. */
    @PostMapping("/restore")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_RELEASE)
    @SysLog("恢复失败升级")
    public RestResponse<?> restore(@RequestBody Task request) {
        console.requirePlatform();
        return RestResponse.ok(maintenance.action("restore", request.id()));
    }

    /** 按账号、模块、结果和日期分页查询安全平台审计. */
    @GetMapping("/logs")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_AUDIT)
    public RestResponse<?> logs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String account,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String result,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String start,
            @RequestParam(required = false) String end) {
        return RestResponse.ok(
                console.logs(page, pageSize, account, module, result, type, start, end));
    }

    /** 日志管理只向唯一超管开放, 归档文件保存在维护私有持久卷. */
    @GetMapping("/logs/management")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_AUDIT)
    public RestResponse<?> logManagement(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String month) {
        console.requirePlatform();
        return RestResponse.ok(maintenance.logStatus(page, pageSize, category, month));
    }

    /** 更新受校验的生命周期策略, 成功审计由维护服务统一记录. */
    @PostMapping("/logs/policy")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_AUDIT)
    public RestResponse<?> logPolicy(@RequestBody com.fasterxml.jackson.databind.JsonNode policy) {
        console.requirePlatform();
        return RestResponse.ok(maintenance.policy(policy));
    }

    /** 授权后流式下载已经校验的安全审计归档, 不接受文件路径. */
    @GetMapping("/logs/archives/{id}")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_AUDIT)
    public org.springframework.http.ResponseEntity<
                    org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody>
            archive(@PathVariable String id) {
        console.requirePlatform();
        java.util.UUID.fromString(id);
        var body = stream(maintenance.download(id).body());
        return org.springframework.http.ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("Content-Disposition", "attachment; filename=\"audit-" + id + ".jsonl.gz\"")
                .contentType(org.springframework.http.MediaType.parseMediaType("application/gzip"))
                .body(body);
    }

    /** 唯一超管按服务、时段和受限条件查询程序运行日志. */
    @GetMapping("/runtime-logs")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_MONITOR)
    public RestResponse<?> runtimeLogs(
            @RequestParam(defaultValue = "24") int hours,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(required = false) String service,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String trace) {
        console.requirePlatform();
        return RestResponse.ok(
                maintenance.runtimeLogs(hours, page, service, level, keyword, trace));
    }

    /** 超管生成私有的限时诊断包, 操作进入系统审计. */
    @PostMapping("/diagnostics")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_MONITOR)
    @SysLog("导出故障诊断包")
    public RestResponse<?> diagnostic(@RequestBody DiagnosticRequest request) {
        console.requirePlatform();
        return RestResponse.ok(maintenance.diagnostic(request.hours()));
    }

    /** 已授权超管可以流式下载有效诊断文件. */
    @GetMapping("/diagnostics/{id}")
    @RequiresPermissions(BackOfficePermissions.PLATFORM_MONITOR)
    public org.springframework.http.ResponseEntity<
                    org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody>
            diagnosticDownload(@PathVariable String id) {
        console.requirePlatform();
        var body = stream(maintenance.diagnosticDownload(id).body());
        return org.springframework.http.ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header(
                        "Content-Disposition",
                        "attachment; filename=\"CaratCraft-diagnostic-" + id + ".zip\"")
                .contentType(org.springframework.http.MediaType.parseMediaType("application/zip"))
                .body(body);
    }

    /** 异步文件线程携带创建请求的追踪编号, 结束后清理线程上下文. */
    private org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody stream(
            java.io.InputStream input) {
        String trace = org.slf4j.MDC.get("traceId");
        return output -> {
            try (input;
                    var context = org.slf4j.MDC.putCloseable("traceId", trace)) {
                input.transferTo(output);
            }
        };
    }

    /** 诊断包只接收时间窗口. */
    public record DiagnosticRequest(int hours) {}

    /** 任务标识不携带容器名或执行参数. */
    public record Task(String id) {}
}
