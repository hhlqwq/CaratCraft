package com.platform.modules.sys.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/** 仅保存当前安装的最近一次手机号能力观测, 不接受客户资料或微信响应原文. */
@Service
public class MiniappPhoneDiagnostics {
    private static final String KEY = "caratcraft:miniapp-phone:last";

    /** 固定原因代码, 避免将第三方异常原文传入诊断. */
    public enum Outcome {
        VERIFIED, CONFIGURATION, APP_ID_MISMATCH, CODE_INVALID, PERMISSION, WECHAT_ERROR,
        NUMBER_UNSUPPORTED, STORAGE_ERROR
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
