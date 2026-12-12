package com.platform.modules.sys.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

/** 只调用维护容器固定认证接口, 不将Docker接口或命令参数暴露给网页. */
@Service
public class MaintenanceClient {
    private final ObjectMapper json;
    private final URI base;
    private final Path tokenFile;
    private final HttpClient client =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** 从受信任部署配置读取内部地址与专用令牌文件. */
    public MaintenanceClient(
            ObjectMapper json,
            @Value("${caratcraft.maintenance-url:http://maintenance:8090}") String url,
            @Value("${caratcraft.maintenance-token-file:/run/platform-maintenance/token}")
                    String token) {
        this.json = json;
        base = URI.create(url);
        tokenFile = Path.of(token);
    }

    /** 获取固定的非敏感状态, 不接受客户端传入的URL. */
    public JsonNode read(String resource) {
        if (!java.util.Set.of("monitor", "release", "jobs", "log-status", "resource-preview", "backup-inventory")
                .contains(resource)) {
            throw new IllegalArgumentException("无效维护查询");
        }
        return send(resource, HttpRequest.BodyPublishers.noBody(), false);
    }

    /** 只将服务端预览签名、时限及候选键发送到固定清理入口. */
    public JsonNode cleanupResources(JsonNode confirmation) {
        return send("resource-cleanup",
                HttpRequest.BodyPublishers.ofString(confirmation.toString()), true);
    }

    /** 仅校验固定类别的私有备份完整性. */
    public JsonNode checkBackup(JsonNode backup) {
        return send("backup-check", HttpRequest.BodyPublishers.ofString(backup.toString()), true);
    }

    /** 策略仅发送至固定维护入口, 不接受客户端URL或命令. */
    public JsonNode policy(JsonNode policy) {
        try {
            return send(
                    "log-policy",
                    HttpRequest.BodyPublishers.ofString(json.writeValueAsString(policy)),
                    true);
        } catch (java.io.IOException error) {
            throw new IllegalArgumentException("日志策略编码失败");
        }
    }

    /** 用固定参数分页查询私有归档索引, 不接受任意查询串或路径. */
    public JsonNode logStatus(int page, int size, String category, String month) {
        if (page < 1 || page > 100000 || !java.util.Set.of(10, 20, 50, 100).contains(size)) {
            throw new IllegalArgumentException("归档分页参数无效");
        }
        String resource = "log-status?page=" + page + "&size=" + size;
        if (category != null && !category.isBlank()) {
            if (!java.util.Set.of(
                            "BUSINESS",
                            "LOGIN",
                            "SECURITY",
                            "ACCOUNT",
                            "CONFIG",
                            "MAINTENANCE",
                            "UNKNOWN")
                    .contains(category)) {
                throw new IllegalArgumentException("归档分类无效");
            }
            resource += "&category=" + category;
        }
        if (month != null && !month.isBlank()) {
            if (!month.matches("[0-9]{4}-[0-9]{2}")) throw new IllegalArgumentException("归档月份无效");
            java.time.YearMonth.parse(month);
            resource += "&month=" + month;
        }
        return send(resource, HttpRequest.BodyPublishers.noBody(), false);
    }

    /** 使用专用认证打开归档流, 错误不回传维护器原始响应或凭据. */
    public HttpResponse<InputStream> download(String id) {
        return download("log-archives", id);
    }

    /** 从固定维护路径下载诊断包. */
    public HttpResponse<InputStream> diagnosticDownload(String id) {
        return download("diagnostics", id);
    }

    /** 请求维护服务固定的归档或诊断包路径. */
    private HttpResponse<InputStream> download(String resource, String id) {
        java.util.UUID.fromString(id);
        try {
            var request =
                    requestFor("/" + resource + "/" + id)
                            .timeout(Duration.ofSeconds(30))
                            .header(
                                    "Authorization",
                                    "Bearer " + Files.readString(tokenFile).strip())
                            .GET()
                            .build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                response.body().close();
                throw new IllegalArgumentException("归档不可下载, 请核对状态和完整性");
            }
            return response;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("归档下载已中断");
        } catch (java.io.IOException error) {
            throw new IllegalStateException("维护服务暂不可用");
        }
    }

    /** 只提交任务标识, 由维护服务核对任务状态及原安装身份. */
    public JsonNode action(String operation, String id) {
        if (!java.util.Set.of("confirm", "restore").contains(operation)) {
            throw new IllegalArgumentException("无效维护操作");
        }
        try {
            java.util.UUID.fromString(id);
            return send(
                    operation,
                    HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("id", id))),
                    true);
        } catch (java.io.IOException error) {
            throw new IllegalStateException("维护请求编码失败");
        }
    }

    /** 流式转发发行包且明确长度, 避免在Java堆中保存镜像文件. */
    public JsonNode upload(InputStream input, long length, String task) {
        if (length <= 0 || length > 4L * 1024 * 1024 * 1024) {
            throw new IllegalArgumentException("请选择不超过4 GiB的离线发行包");
        }
        return send(
                task == null ? "packages" : "packages?task=" + java.util.UUID.fromString(task),
                HttpRequest.BodyPublishers.fromPublisher(
                        HttpRequest.BodyPublishers.ofInputStream(() -> input), length),
                true);
    }

    /** 由已鉴权的管理操作签发限单任务的只读进度凭证. */
    public JsonNode progressTicket(String id) {
        String body = id == null ? "{}" : "{\"id\":\"" + java.util.UUID.fromString(id) + "\"}";
        return send("progress-ticket", HttpRequest.BodyPublishers.ofString(body), true);
    }

    /** 转发受限日志筛选条件, 编码后只能构造固定查询路径. */
    public JsonNode runtimeLogs(
            int hours, int page, String service, String level, String keyword, String trace) {
        String resource =
                "runtime-logs?hours="
                        + hours
                        + "&page="
                        + page
                        + "&service="
                        + parameter(service)
                        + "&level="
                        + parameter(level)
                        + "&keyword="
                        + parameter(keyword)
                        + "&trace="
                        + parameter(trace);
        return send(resource, HttpRequest.BodyPublishers.noBody(), false);
    }

    /** 对查询项编码并限制最大长度, 保留空筛选语义. */
    private String parameter(String value) {
        if (value == null) return "";
        if (value.length() > 80) throw new IllegalArgumentException("日志筛选参数过长");
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 创建限时诊断包, 仅请求固定时间范围. */
    public JsonNode diagnostic(int hours) {
        return send(
                "diagnostics",
                HttpRequest.BodyPublishers.ofString("{\"hours\":" + hours + "}"),
                true);
    }

    /** 内部维护HTTP沿用调用方的请求追踪编号. */
    private HttpRequest.Builder requestFor(String path) {
        var request = HttpRequest.newBuilder(base.resolve(path));
        String trace = org.slf4j.MDC.get("traceId");
        if (trace != null) {
            request.header("X-Trace-Id", trace);
        }
        return request;
    }

    /** 为固定目标添加内部认证, 失败只向业务界面返回受控摘要. */
    private JsonNode send(String resource, HttpRequest.BodyPublisher body, boolean post) {
        try {
            String token = Files.readString(tokenFile).strip();
            if (!token.matches("[A-Za-z0-9_-]{43}")) {
                throw new IllegalStateException("维护认证配置无效");
            }
            var request =
                    requestFor("/" + resource)
                            .timeout(post ? Duration.ofMinutes(15) : Duration.ofSeconds(10))
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/octet-stream")
                            .method(post ? "POST" : "GET", body)
                            .build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.body().length() > 2 * 1024 * 1024) {
                throw new IllegalStateException("维护响应大小异常");
            }
            JsonNode result = json.readTree(response.body());
            // 旧安装的维护服务可能尚未更新, 仅在缺少只读端点时兼容旧盘点.
            if (response.statusCode() == 404 && "backup-inventory".equals(resource)) {
                return read("resource-preview");
            }
            if (response.statusCode() != 200) {
                throw new IllegalArgumentException(result.path("message").asText("维护操作未完成"));
            }
            return result;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("维护请求已中断");
        } catch (java.io.IOException error) {
            throw new IllegalStateException("维护服务暂不可用, 请核对标准启动结果");
        }
    }
}
