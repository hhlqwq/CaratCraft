package com.platform.modules.sys.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

/** 仅保存当前安装的最近一次手机号能力观测, 不接受客户资料或微信响应原文. */
@Service
public class MiniappPhoneDiagnostics {
    private static final String KEY = "caratcraft:miniapp-phone:last";
    private static final String CLIENT = "caratcraft:miniapp-phone:client";
    private static final DefaultRedisScript<Long> SAVE_CLIENT = new DefaultRedisScript<>("""
            local acknowledged = redis.call('GET', KEYS[2])
            if acknowledged == ARGV[1] and redis.call('EXISTS', KEYS[1]) == 1 then
                return 1
            end
            redis.call('SET', KEYS[1], ARGV[2], 'EX', ARGV[3])
            redis.call('SET', KEYS[2], ARGV[1], 'EX', ARGV[4])
            return 1
            """, Long.class);

    /** 固定原因代码, 避免将第三方异常原文传入诊断. */
    public enum Outcome {
        VERIFIED, CONFIGURATION, APP_ID_MISMATCH, CODE_INVALID, PERMISSION, WECHAT_ERROR,
        NUMBER_UNSUPPORTED, STORAGE_ERROR
    }

    /** 客户端未收到微信凭据的分类, 与服务端真实核验分开保存. */
    public enum ClientOutcome {
        DENIED, UNSUPPORTED, PERMISSION_HINT, EMPTY_CALLBACK
    }

    private final StringRedisTemplate redis;

    /** 复用已有 Redis, 诊断自动过期. */
    public MiniappPhoneDiagnostics(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 记录执行结果, 诊断故障不阻断已经完成的业务. */
    public void record(Outcome outcome, Integer code, long revision) {
        try {
            redis.opsForValue().set(KEY, outcome.name() + "|" + (code == null ? "" : code)
                    + "|" + revision + "|" + Instant.now(), Duration.ofDays(7));
        } catch (org.springframework.dao.DataAccessException ignored) {
            // 诊断存储不可用时不改变本次微信响应.
        }
    }

    /** 按固定入口限频, 不保存手机号、AppID、微信原文或用户标识. */
    public boolean recordClient(ClientOutcome reason, String environment, String entry, long revision) {
        if (reason == null || environment == null || entry == null
                || !java.util.Set.of("ios", "android", "devtools", "unknown").contains(environment)
                || !java.util.Set.of("design", "checkout").contains(entry)) {
            throw new IllegalArgumentException("无效的手机号客户端诊断");
        }
        try {
            // 限频回执仅在实际保存后写入. 配置或环境改变可立即记录新观测.
            String observation = reason.name() + "|" + environment + "|" + entry + "|" + revision;
            Long result = redis.execute(SAVE_CLIENT,
                    List.of(CLIENT, CLIENT + ":ack:" + entry + ":" + reason.name()),
                    observation, observation + "|" + Instant.now(),
                    Long.toString(Duration.ofDays(7).toSeconds()), "30");
            return Long.valueOf(1).equals(result);
        } catch (org.springframework.dao.DataAccessException ignored) {
            org.slf4j.LoggerFactory.getLogger(MiniappPhoneDiagnostics.class)
                    .warn("手机号客户端诊断写入失败, 入口: {}, 配置版本: {}", entry, revision);
            return false;
        }
    }

    /** 返回最后一条客户端凭据缺失观察, 不据此判定微信能力开通. */
    public Map<String, Object> latestClient() {
        try {
            String raw = redis.opsForValue().get(CLIENT);
            if (raw != null) {
                String[] fields = raw.split("\\|", -1);
                if (fields.length == 5) {
                    return Map.of("outcome", ClientOutcome.valueOf(fields[0]).name(), "environment", fields[1],
                            "entry", fields[2], "revision", Long.parseLong(fields[3]),
                            "time", Instant.parse(fields[4]).toString());
                }
            }
        } catch (org.springframework.dao.DataAccessException error) {
            return Map.of("outcome", "UNAVAILABLE");
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException ignored) {
            // 历史格式不能作为能力观测.
        }
        return Map.of("outcome", "UNOBSERVED");
    }

    /** 只向平台设置接口展示生效版本可关联的脱敏信息. */
    public Map<String, Object> latest() {
        try {
            String raw = redis.opsForValue().get(KEY);
            if (raw != null) {
                String[] fields = raw.split("\\|", -1);
                if (fields.length == 4) {
                    return Map.of("outcome", Outcome.valueOf(fields[0]).name(), "wechatCode", fields[1],
                            "revision", Long.parseLong(fields[2]), "time", Instant.parse(fields[3]).toString());
                }
            }
        } catch (org.springframework.dao.DataAccessException error) {
            return Map.of("outcome", "UNAVAILABLE");
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException ignored) {
            // 历史诊断格式不兼容时按未观测处理.
        }
        return Map.of("outcome", "UNOBSERVED");
    }
}
