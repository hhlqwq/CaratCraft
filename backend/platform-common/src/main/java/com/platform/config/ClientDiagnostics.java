package com.platform.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/** 仅收集固定客户端异常类别及有界上下文, 不读消息原文、请求或设备标识. */
@Component
public class ClientDiagnostics {
    private static final Logger LOG = LoggerFactory.getLogger(ClientDiagnostics.class);
    private static final Set<String> KINDS =
            Set.of("js-error", "promise-error", "request-error", "resource-error");
    private static final Set<String> ROUTES =
            Set.of("platform", "sys", "mall", "app", "community", "shop", "diy", "my", "other");
    private static final Set<String> ENVIRONMENTS =
            Set.of("web", "ios", "android", "devtools", "unknown");
    private final Set<String> seen = new HashSet<>();
    private long minute;

    /** 每个进程每分钟最多记录60条, 相同异常类别及页面在同一窗口去重. */
    public synchronized void record(String client, Event event) {
        if (event.kind() == null
                || !KINDS.contains(event.kind())
                || event.route() == null
                || !ROUTES.contains(event.route())
                || event.environment() == null
                || !ENVIRONMENTS.contains(event.environment())
                || event.version() == null
                || !event.version().matches("[0-9]{1,6}(\\.[0-9]{1,6}){2}|unknown")
                || event.trace() == null
                || !event.trace().matches("[0-9a-f]{32}|")) {
            throw new IllegalArgumentException("客户端诊断格式无效");
        }
        long now = Instant.now().getEpochSecond() / 60;
        if (minute != now) {
            seen.clear();
            minute = now;
        }
        String signature = event.kind() + ':' + event.route() + ':' + event.version();
        if (seen.size() < 60 && seen.add(signature)) {
            LOG.warn(
                    "CC_CLIENT {} {} {} {} {} {}",
                    client,
                    event.kind(),
                    event.route(),
                    event.version(),
                    event.environment(),
                    event.trace().isEmpty() ? "-" : event.trace());
        }
    }

    /** 只接收诊断白名单字段, 服务端再次验证枚举及长度. */
    public record Event(
            String kind, String route, String version, String environment, String trace) {}
}
