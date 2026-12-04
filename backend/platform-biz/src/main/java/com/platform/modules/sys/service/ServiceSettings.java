package com.platform.modules.sys.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 提供服务设置的独立版本、旧配置回退及加密存储, 不接收启动层参数. */
@Service
public class ServiceSettings {
    public static final String MINI = "miniapp";
    public static final String MP = "wechat-mp";
    public static final String PAY = "wechat-pay";
    public static final String SMS = "sms";
    public static final String MAIL = "email";
    public static final String ADDRESSES = "addresses";
    public static final String WORKSPACE = "workspace";
    public static final String COMMERCE = "commerce";
    public static final String CONTACT = "CONTACT";
    public static final String ONLINE = "ONLINE";

    private static final String SELECT =
            "SELECT revision,draft,active,previous,active_revision,previous_revision,applied_at"
                    + " FROM CC_SERVICE_SETTING WHERE channel=?";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_BYTES = 12;
    private static final TypeReference<Map<String, String>> FIELDS = new TypeReference<>() {};
    private static final Set<String> SECRET =
            Set.of("secret", "token", "aesKey", "apiV3Key", "privateKey", "certificate",
                    "publicKey", "appkey", "accessKeyId", "accessSecret", "password");
    private static final Map<String, List<String>> CHANNELS =
            Map.of(
                    MINI, List.of("appid", "secret", "token", "aesKey"),
                    MP, List.of("appid", "secret", "token", "aesKey"),
                    PAY, List.of("appid", "mchId", "apiV3Key", "merchantSerialNumber",
                            "publicKeyId", "notifyUrl", "privateKey", "certificate", "publicKey"),
                    SMS, List.of("enabled", "type", "appid", "appkey", "templateId", "accessKeyId",
                            "accessSecret", "templateCode", "sign", "recoveryEnabled"),
                    MAIL, List.of("enabled", "host", "port", "username", "password", "startTls"),
                    ADDRESSES, List.of("local", "lan", "trial", "release"),
                    WORKSPACE, List.of("organization"),
                    COMMERCE, List.of("mode"));

    private final JdbcTemplate jdbc;
    private final Environment environment;
    private final ObjectMapper json;
    private final Map<String, RuntimeSettings> cache = new ConcurrentHashMap<>();

    /** 只从部署提供的私有文件加载独立加密根密钥. */
    public ServiceSettings(JdbcTemplate jdbc, Environment environment, ObjectMapper json) {
        this.jdbc = jdbc;
        this.environment = environment;
        this.json = json;
    }

    /** 调用方读取完整的一次生效快照; 持久化前仅沿用部署配置. */
    public RuntimeSettings active(String channel) {
        keys(channel);
        var rows = jdbc.query(
                "SELECT active_revision,active FROM CC_SERVICE_SETTING WHERE channel=?",
                (rs, index) -> new Active(rs.getLong(1), rs.getString(2)),
                channel);
        if (rows.isEmpty() || rows.getFirst().ciphertext() == null) {
            return new RuntimeSettings(0, fallback(channel));
        }
        Active active = rows.getFirst();
        return cache.compute(channel, (key, old) ->
                old != null && old.revision() == active.revision()
                        ? old
                        : new RuntimeSettings(active.revision(),
                                decode(channel, active.revision(), active.ciphertext())));
    }

    /** 管理接口只返回非秘密字段以及秘密是否设置, 不返回可逆内容. */
    public Map<String, Object> describe() {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String channel : List.of(MINI, MP, PAY, SMS, MAIL, ADDRESSES, WORKSPACE, COMMERCE)) {
            Row row = find(channel, false);
            Map<String, Object> status = new LinkedHashMap<>();
            status.put("revision", row.revision());
            status.put("activeRevision", row.activeRevision());
            status.put("pending", row.draft() != null);
            status.put("rollbackAvailable", row.previous() != null || row.previousRevision() < 0);
            status.put("appliedAt", row.appliedAt());
            try {
                RuntimeSettings running = active(channel);
                Map<String, String> staged = row.draft() == null
                        ? running.values() : decode(channel, row.revision(), row.draft());
                status.put("saved", publicFields(channel, staged));
                status.put("active", publicFields(channel, running.values()));
                String health = readiness(channel, running);
                status.put("configured", "PENDING_EXTERNAL".equals(health) || "LOCAL_READY".equals(health));
                status.put("status", health);
                status.put("configurationIssues", validation(channel, staged));
            } catch (IllegalStateException error) {
                status.put("saved", publicFields(channel, Map.of()));
                status.put("active", publicFields(channel, Map.of()));
                status.put("configured", false);
                status.put("status", "ERROR");
                status.put("configurationIssues", List.of("无法读取此服务的配置，请核对私有根密钥或历史配置"));
            }
            result.put(channel, status);
        }
        return Map.of("encryptionReady", hasKey(), "channels", result, "bootstrap", bootstrap());
    }

    /** 只汇报本地依赖检查和待验证状态, 不代替渠道调用或真机验收. */
    public Map<String, String> readiness() {
        Map<String, String> result = new LinkedHashMap<>();
        for (String channel : List.of(MINI, PAY, MP, SMS, MAIL, ADDRESSES, WORKSPACE)) {
            try {
                result.put(channel, readiness(channel, active(channel)));
            } catch (IllegalStateException error) {
                result.put(channel, "ERROR");
            }
        }
        return result;
    }

    /** 可选渠道明确区分未启用和参数缺失. */
    private String readiness(String channel, RuntimeSettings settings) {
        if ((SMS.equals(channel) || MAIL.equals(channel)) && !Boolean.parseBoolean(settings.get("enabled"))) {
            return "DISABLED";
        }
        if (MP.equals(channel) && settings.get("appid").isBlank() && settings.get("secret").isBlank()) return "DISABLED";
        if (ADDRESSES.equals(channel) && settings.values().values().stream().allMatch(String::isBlank)) return "MISSING";
        if (!validation(channel, settings.values()).isEmpty()) return "MISSING";
        return Set.of(WORKSPACE, COMMERCE).contains(channel) ? "LOCAL_READY" : "PENDING_EXTERNAL";
    }

    /** 新购买默认进入商家联系, 历史订单仍按原订单查询和付款. */
    public boolean contactCommerce() {
        return !ONLINE.equals(active(COMMERCE).get("mode"));
    }

    /** 保存并进行本地格式检查, 只接受按渠道定义的字段. */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> save(String channel, long revision, Map<String, String> fields) {
        Set<String> allowed = Set.copyOf(keys(channel));
        if (fields == null || !allowed.containsAll(fields.keySet())) {
            throw new IllegalArgumentException("包含不支持的服务设置");
        }
        var row = lock(channel, revision);
        Map<String, String> values = new LinkedHashMap<>(row.draft() == null
                ? active(channel).values() : decode(channel, row.revision(), row.draft()));
        for (var field : fields.entrySet()) {
            String value = field.getValue();
            int maximum = Set.of("privateKey", "publicKey", "certificate").contains(field.getKey()) ? 12288 : 512;
            if (value == null || value.length() > maximum || value.indexOf(0) >= 0) {
                throw new IllegalArgumentException("服务字段格式或长度无效");
            }
            if (Set.of("enabled", "recoveryEnabled", "startTls").contains(field.getKey()) &&
                    !Set.of("true", "false").contains(value)) {
                throw new IllegalArgumentException("服务开关值无效");
            }
            if (!SECRET.contains(field.getKey()) || !value.isBlank()) {
                values.put(field.getKey(), "password".equals(field.getKey()) ? value : value.strip());
            }
        }
        long next = Math.addExact(revision, 1);
        jdbc.update("UPDATE CC_SERVICE_SETTING SET revision=?,draft=? WHERE channel=?",
                next, encode(channel, next, values), channel);
        return Map.of("revision", next, "issues", validation(channel, values));
    }

    /** 由超管显式生效或回退; 版本检查保护并发写入. */
    @Transactional(rollbackFor = Exception.class)
    public long apply(String channel, long revision, boolean rollback) {
        Row row = lock(channel, revision);
        if (rollback ? row.previousRevision() == 0 : row.draft() == null) {
            throw new IllegalArgumentException(rollback ? "没有可回退的配置" : "没有待生效的配置");
        }
        boolean original = rollback && row.previousRevision() == -1;
        Map<String, String> values = original ? fallback(channel) : rollback
                ? decode(channel, row.previousRevision(), row.previous())
                : decode(channel, row.revision(), row.draft());
        List<String> issues = validation(channel, values);
        if (!original && !issues.isEmpty()) {
            throw new IllegalArgumentException(String.join("；", issues));
        }
        enforceIdentity(channel, active(channel).values(), values);
        long next = Math.addExact(revision, 1);
        jdbc.update(
                "UPDATE CC_SERVICE_SETTING SET revision=?,draft=NULL,active=?,previous=?,"
                        + "active_revision=?,previous_revision=?,applied_at=CURRENT_TIMESTAMP(3) WHERE channel=?",
                next, original ? null : encode(channel, next, values), row.active(),
                original ? 0 : next, row.active() == null ? -1 : row.activeRevision(), channel);
        return next;
    }

    /** 真实关键账号不能借配置热更新改写现有身份或交易所属渠道. */
    private void enforceIdentity(String channel, Map<String, String> old, Map<String, String> next) {
        if ((MINI.equals(channel) || MP.equals(channel)) && !old.get("appid").equals(next.get("appid"))) {
            if (Boolean.TRUE.equals(jdbc.queryForObject(
                    MINI.equals(channel) ? "SELECT EXISTS(SELECT 1 FROM WX_USER WHERE MA_OPENID IS NOT NULL AND MA_OPENID<>'')"
                        : "SELECT EXISTS(SELECT 1 FROM WX_USER WHERE OPENID IS NOT NULL AND OPENID<>'')",
                    Boolean.class))) {
                throw new IllegalArgumentException("存在历史微信身份，请核对并恢复原部署 AppID 后再使用在线配置");
            }
            if (!old.get("appid").isBlank() && !next.get("appid").isBlank()) {
                throw new IllegalArgumentException("已生效的微信 AppID 不能直接切换");
            }
            String paymentApp = MINI.equals(channel) ? active(PAY).get("appid") : "";
            if (!paymentApp.isBlank() && !paymentApp.equals(next.get("appid"))) {
                throw new IllegalArgumentException("小程序 AppID 变更不得使支付应用失配");
            }
        }
        if (PAY.equals(channel)) {
            if (!active(MINI).get("appid").equals(next.get("appid")) && !next.get("appid").isBlank()) {
                throw new IllegalArgumentException("支付 AppID 必须与当前小程序一致");
            }
            if ((!next.get("mchId").equals(old.get("mchId")) || !next.get("appid").equals(old.get("appid")))
                    && ((!old.get("mchId").isBlank() && !next.get("mchId").isBlank())
                            || Boolean.TRUE.equals(jdbc.queryForObject(
                                    "SELECT EXISTS(SELECT 1 FROM mall_order WHERE pay_status>0 AND pay_id IS NOT NULL)",
                                    Boolean.class)))) {
                throw new IllegalArgumentException("现有支付身份涉及订单或回调，不能直接切换商户或应用");
            }
        }
        if (WORKSPACE.equals(channel) && !old.get("organization").isBlank()
                && !old.get("organization").equals(next.get("organization"))) {
            throw new IllegalArgumentException("已有工作室归属，请先核对业务数据再调整");
        }
    }

    /** 加锁后比较操作者打开表单时的版本. */
    private Row lock(String channel, long revision) {
        keys(channel);
        jdbc.update("INSERT INTO CC_SERVICE_SETTING(channel) VALUES(?) ON DUPLICATE KEY UPDATE channel=channel", channel);
        Row row = find(channel, true);
        if (row.revision() != revision) {
            throw new IllegalArgumentException("设置已变化，请刷新后重试");
        }
        return row;
    }

    /** 查询单个渠道的草稿、生效及回退指针. */
    private Row find(String channel, boolean lock) {
        var rows = jdbc.query(SELECT + (lock ? " FOR UPDATE" : ""), (rs, index) ->
                new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getLong(6), rs.getTimestamp(7) == null ? null : rs.getTimestamp(7).toInstant()),
                channel);
        return rows.isEmpty() ? new Row(0, null, null, null, 0, 0, null) : rows.getFirst();
    }

    /** 保留已部署变量及旧短信数据的兼容回退入口. */
    private Map<String, String> fallback(String channel) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String key : keys(channel)) result.put(key, "");
        switch (channel) {
            case MINI, MP -> {
                String prefix = MINI.equals(channel) ? "wx.miniapp." : "wx.mp.";
                for (String key : result.keySet()) {
                    result.put(key, property(prefix + (MP.equals(channel) && "appid".equals(key) ? "appId" : key), ""));
                }
            }
            case PAY -> {
                for (String key : List.of("mchId", "apiV3Key", "merchantSerialNumber", "publicKeyId", "notifyUrl")) {
                    result.put(key, property("wx.pay." + ("notifyUrl".equals(key) ? "baseNotifyUrl" : key), ""));
                }
                result.put("appid", property("wx.pay.appId", ""));
            }
            case SMS -> {
                var old = jdbc.queryForList("SELECT PARAM_VALUE FROM SYS_CONFIG WHERE PARAM_KEY='SMS_CONFIG_KEY'", String.class);
                if (old.size() == 1 && old.getFirst() != null && !old.getFirst().isBlank()) {
                    try {
                        var settings = json.readTree(old.getFirst());
                        for (String field : result.keySet()) {
                            if (settings.hasNonNull(field)) result.put(field, settings.get(field).asText());
                        }
                    } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
                        throw new IllegalStateException("旧短信配置无法读取");
                    }
                }
                result.put("enabled", String.valueOf(!result.get("type").isBlank()));
                result.put("recoveryEnabled", property("caratcraft.staff-recovery.sms-enabled", "false"));
            }
            case MAIL -> {
                result.put("enabled", property("caratcraft.staff-recovery.email-enabled", "false"));
                for (String field : List.of("host", "username", "password")) {
                    result.put(field, property("spring.mail." + field, ""));
                }
                result.put("port", property("spring.mail.port", "587"));
                result.put("startTls", property("spring.mail.properties.mail.smtp.starttls.enable", "true"));
            }
            case ADDRESSES -> {
                for (String field : result.keySet()) {
                    result.put(field, property("MINIAPP_" + ("release".equals(field) ? "PRODUCTION" : field.toUpperCase(java.util.Locale.ROOT)) + "_ORIGIN", ""));
                }
            }
            case WORKSPACE -> {
                String value = property("caratcraft.default-business-org", "");
                if (value.isBlank()) {
                    var rows = jdbc.queryForList("SELECT PARAM_VALUE FROM SYS_CONFIG WHERE PARAM_KEY='caratcraft.business.org'", String.class);
                    if (rows.size() == 1 && rows.getFirst() != null) value = rows.getFirst().strip();
                }
                result.put("organization", value);
            }
            case COMMERCE -> result.put("mode", CONTACT);
            default -> throw new IllegalArgumentException("未知服务");
        }
        return result;
    }

    /** 校验本地格式、必填项和工作室有效性, 不调用外部渠道. */
    private List<String> validation(String channel, Map<String, String> values) {
        var issues = new java.util.ArrayList<String>();
        switch (channel) {
            case MINI, MP -> {
                if (!values.get("appid").matches("wx[0-9a-fA-F]{16}") || values.get("secret").isBlank()) {
                    issues.add("请填写有效的微信 AppID 和 AppSecret");
                }
                if (values.get("token").isBlank() != values.get("aesKey").isBlank()
                        || (!values.get("aesKey").isBlank() && !values.get("aesKey").matches("[A-Za-z0-9]{43}"))) {
                    issues.add("消息 Token 和 43 位 EncodingAESKey 须同时配置");
                }
            }
            case PAY -> {
                if (!values.get("appid").matches("wx[0-9a-fA-F]{16}")
                        || !values.get("mchId").matches("[0-9]{8,16}")
                        || values.get("apiV3Key").getBytes(StandardCharsets.UTF_8).length != 32
                        || !values.get("merchantSerialNumber").matches("[0-9a-fA-F]{8,64}")
                        || !values.get("publicKeyId").matches("PUB_KEY_ID_[A-Za-z0-9]{8,80}")
                        || !legalAddress(values.get("notifyUrl"), true)) {
                    issues.add("请核对商户、APIv3 密钥、序列号、公钥 ID 和 HTTPS 回调地址");
                }
                if (!PaymentKeyMaterial.valid(values)) issues.add("请核对商户证书、配套私钥和微信支付公钥");
            }
            case SMS -> {
                if (Boolean.parseBoolean(values.get("enabled"))) {
                    boolean tencent = "1".equals(values.get("type")) &&
                            positiveNumber(values.get("appid")) && positiveNumber(values.get("templateId")) &&
                            !values.get("appkey").isBlank();
                    boolean aliyun = "2".equals(values.get("type")) && !values.get("accessKeyId").isBlank() &&
                            !values.get("accessSecret").isBlank() && !values.get("templateCode").isBlank();
                    if ((!tencent && !aliyun) || values.get("sign").isBlank()) issues.add("请补齐所选短信平台的密钥、模板及签名");
                }
            }
            case MAIL -> {
                if (Boolean.parseBoolean(values.get("enabled")) &&
                        (!values.get("host").matches("[A-Za-z0-9.-]{1,253}") ||
                         !values.get("port").matches("[0-9]{1,5}") ||
                         Integer.parseInt(values.get("port")) < 1 || Integer.parseInt(values.get("port")) > 65535 ||
                         !values.get("username").matches("[^\\s@]+@[^\\s@]+")
                         || values.get("password").isBlank() || !"true".equals(values.get("startTls")))) {
                    issues.add("请配置 SMTP 主机、端口、邮箱、密码并启用 STARTTLS");
                }
            }
            case ADDRESSES -> values.forEach((key, value) -> {
                if (!value.isBlank() && !miniappOrigin(value, key)) {
                    issues.add("请核对 " + Map.of("local", "本地", "lan", "局域网", "trial", "体验版", "release", "正式版").get(key) + "地址");
                }
            });
            case WORKSPACE -> {
                if (!values.get("organization").matches("[A-Za-z0-9_-]{1,10}")
                        || !Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM SYS_ORG WHERE ORG_NO=? AND STATUS=1)",
                                Boolean.class, values.get("organization")))) {
                    issues.add("请选择已启用的工作室");
                }
            }
            case COMMERCE -> {
                String mode = values.get("mode");
                if (!CONTACT.equals(mode) && !ONLINE.equals(mode)) issues.add("请选择有效的经营模式");
                if (ONLINE.equals(mode) && !"PENDING_EXTERNAL".equals(readiness(PAY, active(PAY)))) {
                    issues.add("启用在线支付前请先在平台保存并生效有效的微信支付配置");
                }
            }
            default -> throw new IllegalArgumentException("未知服务");
        }
        return issues;
    }

    /** 仅校验 URL 格式, 避免服务器按用户输入访问任意地址. */
    private static boolean legalAddress(String value, boolean httpsOnly) {
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                    && uri.getQuery() == null && ("https".equalsIgnoreCase(uri.getScheme())
                            || (!httpsOnly && "http".equalsIgnoreCase(uri.getScheme())));
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    /** 发布地址应与编译工具使用的站点源兼容, 不调用目标地址. */
    private static boolean miniappOrigin(String value, String environment) {
        boolean httpsOnly = "trial".equals(environment) || "release".equals(environment);
        if (!legalAddress(value, httpsOnly)) return false;
        URI uri = URI.create(value);
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        boolean loopback = host.matches("localhost\\.?|127\\..*|\\[::1\\]");
        return (uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))
                && uri.getPort() != 0 && uri.getPort() <= 65535
                && !Set.of("0.0.0.0", "[::]").contains(host)
                && (!"lan".equals(environment) || !loopback)
                && (!httpsOnly || (!loopback && host.matches("(?:[a-z0-9-]+\\.)+[a-z][a-z0-9-]*")));
    }

    /** 短信提供方的编号需要落在现有 SDK 的 int 范围内. */
    private static boolean positiveNumber(String value) {
        try {
            return value.matches("[0-9]{1,10}") && Integer.parseInt(value) > 0;
        } catch (NumberFormatException error) {
            return false;
        }
    }

    /** 为界面提供固定的启动层状态, 刻意不提供值或改写入口. */
    private Map<String, Boolean> bootstrap() {
        return Map.of("mysql", !property("MYSQL_PASSWORD", "").isBlank(),
                "redis", !property("REDIS_PASSWORD", "").isBlank(),
                "jwt", !property("JWT_SECRET", "").isBlank(), "serviceEncryption", hasKey());
    }

    /** 避免未知渠道通过字符串参数访问通用数据库配置. */
    private static List<String> keys(String channel) {
        List<String> fields = channel == null ? null : CHANNELS.get(channel);
        if (fields == null) throw new IllegalArgumentException("未知服务");
        return fields;
    }

    /** 审计只接收已知渠道, 未知输入不能写入日志. */
    public static String auditChannel(String channel) {
        return channel != null && CHANNELS.containsKey(channel) ? channel : "unknown";
    }

    /** 返回的秘密字段只有布尔值, 不返回截断密钥、文件或密文. */
    private static Map<String, Object> publicFields(String channel, Map<String, String> value) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String field : keys(channel)) {
            String text = value.getOrDefault(field, "");
            result.put(field, SECRET.contains(field) ? !text.isBlank() : text);
        }
        return result;
    }

    /** 读取部署配置, 不在运行中写入环境文件. */
    private String property(String name, String fallback) {
        return environment.getProperty(name, fallback);
    }

    /** 在部署未提供根密钥时只允许查看配置状态. */
    private boolean hasKey() {
        try {
            key();
            return true;
        } catch (IllegalStateException error) {
            return false;
        }
    }

    /** 根密钥必须是独立的 32 字节随机值, 限制路径内容读取. */
    private SecretKeySpec key() {
        try {
            Path file = Path.of(property("CARATCRAFT_SERVICE_CONFIG_KEY_FILE", "/run/secrets/service-settings.key"));
            if (!Files.isRegularFile(file) || Files.size(file) > 120) throw new IllegalArgumentException();
            byte[] value = Base64.getDecoder().decode(Files.readString(file).strip());
            if (value.length != 32) throw new IllegalArgumentException();
            return new SecretKeySpec(value, "AES");
        } catch (Exception error) {
            throw new IllegalStateException("私有服务配置加密密钥尚未就绪");
        }
    }

    /** 绑定渠道和版本, 禁止加密记录在不同渠道或版本间替换. */
    private Cipher cipher(int mode, String channel, long revision, byte[] nonce)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key(), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(("caratcraft-service-settings:" + channel + ":" + revision).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    /** 加密服务快照, 产生独立随机的认证加密随机数. */
    private String encode(String channel, long revision, Map<String, String> value) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, channel, revision, nonce).doFinal(json.writeValueAsBytes(value));
            byte[] result = Arrays.copyOf(nonce, nonce.length + encrypted.length);
            System.arraycopy(encrypted, 0, result, nonce.length, encrypted.length);
            return Base64.getEncoder().encodeToString(result);
        } catch (Exception error) {
            throw new IllegalStateException("服务设置无法安全加密，请检查私有密钥");
        }
    }

    /** 认证校验失败时不回退旧凭据, 防止误用别的业务账号. */
    private Map<String, String> decode(String channel, long revision, String sealed) {
        try {
            byte[] data = Base64.getDecoder().decode(sealed);
            return json.readValue(cipher(Cipher.DECRYPT_MODE, channel, revision, Arrays.copyOf(data, NONCE_BYTES))
                    .doFinal(data, NONCE_BYTES, data.length - NONCE_BYTES), FIELDS);
        } catch (Exception error) {
            throw new IllegalStateException("服务设置完整性校验失败，请核对私有密钥与备份");
        }
    }

    private record Row(long revision, String draft, String active, String previous,
            long activeRevision, long previousRevision, Instant appliedAt) {}
    private record Active(long revision, String ciphertext) {}

    /** 运行快照只在服务代码使用, 禁止在日志或响应里打印秘密. */
    public record RuntimeSettings(long revision, Map<String, String> values) {
        /** 防止同一个配置快照在调用方被意外修改. */
        public RuntimeSettings {
            values = Map.copyOf(values);
        }

        /** 返回固定设置字段. */
        public String get(String key) {
            return values.getOrDefault(key, "");
        }

        /** 日志禁止包含字段值. */
        @Override
        public String toString() {
            return "RuntimeSettings[revision=" + revision + "]";
        }
    }
}
