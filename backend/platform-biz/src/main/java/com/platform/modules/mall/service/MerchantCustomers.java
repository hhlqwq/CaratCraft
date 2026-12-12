package com.platform.modules.mall.service;

import com.platform.common.utils.JsonContract;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 微信顾客经营档案, 使用可证实的工作室归属及经过脱敏的白名单字段. */
@Service
@RequiredArgsConstructor
public class MerchantCustomers {
    static final String MINI_ACCOUNT = "CHAR_LENGTH(TRIM(u.MA_OPENID))>0";
    private static final String ACCOUNT_DATE =
            "CASE WHEN u.REGISTER_TIME>= '1000-01-01' AND u.REGISTER_TIME<=NOW()"
                    + " THEN u.REGISTER_TIME END";
    private static final String REGISTERED_AT =
            "CASE WHEN p.registration_verified=1 THEN p.registered_at ELSE "
                    + ACCOUNT_DATE
                    + " END";
    private static final String MOBILE =
            """
            CASE WHEN CHAR_LENGTH(TRIM(u.PHONE)) >= 7
              THEN CONCAT(LEFT(TRIM(u.PHONE),3),'****',RIGHT(TRIM(u.PHONE),4))
              WHEN CHAR_LENGTH(TRIM(u.PHONE)) > 0 THEN '已绑定' ELSE NULL END
            """;

    private final JdbcTemplate jdbc;
    private final BusinessOrganization organizations;

    /** 仅新建账号记录工作室注册, 旧账号只补充已有关系内可信的原注册日期. */
    @Transactional
    public void visit(Long userId, boolean registered) {
        String org = organizations.defaultOrganization();
        if (org == null) {
            return;
        }
        if (registered) {
            jdbc.update(
                    """
                    INSERT INTO CC_CUSTOMER_PROFILE(scope_org_no,user_id,registered_at,registration_verified)
                    SELECT ?,u.ID,register_date,IF(register_date IS NULL,0,1)
                    FROM (SELECT u.ID,%s AS register_date FROM WX_USER u WHERE u.ID=? AND %s) u
                    ON DUPLICATE KEY UPDATE registered_at=VALUES(registered_at),
                        registration_verified=VALUES(registration_verified)
                    """
                            .formatted(ACCOUNT_DATE, MINI_ACCOUNT),
                    org,
                    userId);
        } else {
            jdbc.update(
                    """
                    INSERT INTO CC_CUSTOMER_PROFILE(scope_org_no,user_id,registered_at)
                    SELECT ?,u.ID,%s FROM WX_USER u WHERE u.ID=? AND %s AND %s IS NOT NULL
                      AND (EXISTS(SELECT 1 FROM CC_CUSTOMER_PROFILE p WHERE p.user_id=u.ID AND p.scope_org_no=?)
                        OR EXISTS(SELECT 1 FROM mall_order o WHERE o.user_id=u.ID AND o.scope_org_no=?))
                    ON DUPLICATE KEY UPDATE registered_at=IF(registration_verified=1,
                        CC_CUSTOMER_PROFILE.registered_at,VALUES(registered_at))
                    """
                            .formatted(ACCOUNT_DATE, MINI_ACCOUNT, ACCOUNT_DATE),
                    org,
                    userId,
                    org,
                    org);
        }
        jdbc.update(
                """
                INSERT INTO CC_CUSTOMER_ACTIVE_DAY(scope_org_no,activity_day,user_id)
                VALUES (?,CURRENT_DATE,?) ON DUPLICATE KEY UPDATE user_id=user_id
                """,
                org,
                userId);
    }

    /** 列表按当前动作的工作室范围查询, 不使用历史 mall_user 作为另一身份来源. */
    public Map<String, Object> list(
            int page, int size, String search, Long tier, OrgActionScope scope) {
        if (page < 1
                || page > 10000
                || size < 1
                || size > 100
                || search != null && search.length() > 60) {
            throw new IllegalArgumentException("分页或搜索参数不正确");
        }
        var args = new ArrayList<Object>();
        String customerSet = customerSet(scope, args);
        String from =
                """
                FROM (%s) c JOIN WX_USER u ON c.user_id=u.ID
                LEFT JOIN CC_CUSTOMER_PROFILE p ON p.scope_org_no=c.scope_org_no AND p.user_id=c.user_id
                LEFT JOIN CC_CUSTOMER_TIER t ON t.scope_org_no=c.scope_org_no AND t.id=p.tier_id
                WHERE %s
                """
                        .formatted(customerSet, MINI_ACCOUNT);
        if (search != null && !search.isBlank()) {
            from += " AND INSTR(u.NICKNAME,?)>0";
            args.add(search.trim());
        }
        if (tier != null) {
            from += " AND p.tier_id=?";
            args.add(tier);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) " + from, Long.class, args.toArray());
        args.add(size);
        args.add((page - 1) * size);
        var records =
                jdbc.queryForList(
                        "SELECT c.user_id AS id,c.scope_org_no AS organization,u.NICKNAME AS name,"
                                + MOBILE
                                + " AS maskedPhone,t.name AS tierName,"
                                + REGISTERED_AT
                                + " AS"
                                + " registeredAt,p.tags "
                                + from
                                + " ORDER BY c.user_id DESC,c.scope_org_no LIMIT ? OFFSET ?",
                        args.toArray());
        records.forEach(MerchantCustomers::normalizeTags);
        return Map.of(
                "records",
                records,
                "total",
                total == null ? 0 : total,
                "current",
                page,
                "size",
                size);
    }

    /** 返回统一标签数组, 历史内容无法按标签使用时原样保留供商家查看. */
    private static void normalizeTags(Map<String, Object> record) {
        Object stored = record.get("tags");
        record.put("tags", List.of());
        if (stored == null) return;
        String raw = stored instanceof String value ? value
                : stored instanceof byte[] bytes ? new String(bytes, java.nio.charset.StandardCharsets.UTF_8)
                : JsonContract.write(stored);
        try {
            var root = JsonContract.read(raw, com.fasterxml.jackson.databind.JsonNode.class);
            if (root == null || root.isNull()) return;
            if (root.isTextual()) {
                String label = root.asText().trim();
                if (!label.isEmpty() && label.length() <= 20) record.put("tags", List.of(label));
                else if (!label.isEmpty()) record.put("legacyTags", raw);
                return;
            }
            if (root.isArray()) {
                var names = new ArrayList<String>();
                boolean needsReview = false;
                for (var label : root) {
                    if (label.isTextual() && !label.asText().isBlank()
                            && label.asText().trim().length() <= 20 && names.size() < 12) {
                        names.add(label.asText().trim());
                    } else {
                        needsReview = true;
                    }
                }
                record.put("tags", names.stream().distinct().toList());
                if (needsReview) record.put("legacyTags", raw);
                return;
            }
        } catch (IllegalArgumentException invalidJson) {
            // 保留无法解析的历史内容, 避免详情失效或静默覆盖.
        }
        record.put("legacyTags", raw);
    }

    /** 详情从已核对的真实客户关系读取; 交易及退款分别接受独立动作范围. */
    public Map<String, Object> detail(
            long id,
            String org,
            OrgActionScope scope,
            OrgActionScope orders,
            OrgActionScope refunds,
            OrgActionScope requests,
            OrgActionScope care) {
        requireCustomer(id, org, scope);
        var detail =
                jdbc.queryForMap(
                        """
                        SELECT u.ID AS id,u.NICKNAME AS name,%s AS maskedPhone,
                          %s AS registeredAt,p.tier_id AS tierId,
                          p.tags, p.note, COALESCE(p.version,0) AS version
                        FROM WX_USER u LEFT JOIN CC_CUSTOMER_PROFILE p ON p.user_id=u.ID AND p.scope_org_no=?
                        WHERE u.ID=?
                        """
                                .formatted(MOBILE, REGISTERED_AT),
                        org,
                        id);
        normalizeTags(detail);
        detail.put("organization", org);
        if (orders.permits(org)) {
            detail.put(
                    "orders",
                    jdbc.queryForList(
                            """
                            SELECT id,order_sn AS number,order_status AS status,actual_price AS amount,
                              add_time AS placedAt,pay_time AS paidAt
                            FROM mall_order WHERE user_id=? AND scope_org_no=? ORDER BY id DESC LIMIT 20
                            """,
                            id,
                            org));
        }
        if (refunds.permits(org)) {
            detail.put(
                    "refunds",
                    jdbc.queryForList(
                            """
                            SELECT o.order_sn AS orderNumber,r.status,r.amount_fen/100.0 AS amount,r.update_time AS updatedAt
                            FROM CC_REFUND r JOIN mall_order o ON o.id=r.order_id
                            WHERE o.user_id=? AND o.scope_org_no=? ORDER BY r.update_time DESC,r.order_id DESC LIMIT 20
                            """,
                            id,
                            org));
        }
        if (requests.permits(org)) {
            detail.put(
                    "requests",
                    jdbc.queryForList(
                            """
                            SELECT id,status,design_revision AS designRevision,quote_version AS quoteVersion,updated_at AS updatedAt
                            FROM CC_CUSTOM_REQUEST WHERE user_id=? AND scope_org_no=? ORDER BY id DESC LIMIT 20
                            """,
                            id,
                            org));
        }
        if (care.permits(org)) {
            detail.put(
                    "care",
                    jdbc.queryForList(
                            """
                            SELECT id,kind,status,subject,updated_at AS updatedAt FROM CC_AFTER_CARE
                            WHERE customer_id=? AND scope_org_no=? ORDER BY id DESC LIMIT 20
                            """,
                            id,
                            org));
        }
        return detail;
    }

    /** 档案维护提交时携带版本, 防止已打开的窗体覆盖其他员工最新修改. */
    public record ProfileForm(
            String organization, Integer version, Long tierId, List<String> tags, String note) {}

    /** 保存标签、内部备注和等级, 已有作用域只按真实订单或小程序关系建立. */
    @Transactional
    public void update(long id, ProfileForm form, OrgActionScope scope) {
        requireCustomer(id, form.organization(), scope);
        if (form.version() == null
                || form.version() < 0
                || form.tags() == null
                || form.tags().size() > 12
                || form.tags().stream()
                        .anyMatch(tag -> tag == null || tag.isBlank() || tag.length() > 20)
                || form.note() == null
                || form.note().length() > 500) {
            throw new IllegalArgumentException("请检查备注和标签长度, 单个标签最多 20 字");
        }
        if (form.tierId() != null
                && jdbc.queryForList(
                                """
                                SELECT t.id FROM CC_CUSTOMER_TIER t
                                WHERE t.id=? AND t.scope_org_no=? AND (t.enabled=1 OR EXISTS(
                                  SELECT 1 FROM CC_CUSTOMER_PROFILE p WHERE p.scope_org_no=t.scope_org_no
                                  AND p.tier_id=t.id AND p.user_id=?))
                                """,
                                Long.class,
                                form.tierId(),
                                form.organization(),
                                id)
                        .isEmpty()) {
            throw new IllegalArgumentException("该会员等级不可用");
        }
        String tags =
                JsonContract.write(form.tags().stream().map(String::trim).distinct().toList());
        if (form.version() > 0) {
            var stored = jdbc.queryForList("SELECT tags FROM CC_CUSTOMER_PROFILE WHERE user_id=? AND scope_org_no=?",
                    id, form.organization()).stream().findFirst().orElse(null);
            if (stored != null) {
                normalizeTags(stored);
                if (stored.containsKey("legacyTags") && stored.get("tags").equals(
                        form.tags().stream().map(String::trim).distinct().toList())) {
                    tags = (String) stored.get("legacyTags");
                }
            }
        }
        if (form.version() == 0) {
            jdbc.update(
                    "INSERT INTO CC_CUSTOMER_PROFILE(scope_org_no,user_id,version) VALUES (?,?,0)"
                            + " ON DUPLICATE KEY UPDATE user_id=user_id",
                    form.organization(),
                    id);
        }
        int updated =
                jdbc.update(
                        """
                        UPDATE CC_CUSTOMER_PROFILE SET tier_id=?,tags=?,note=?,version=version+1
                        WHERE scope_org_no=? AND user_id=? AND version=?
                        """,
                        form.tierId(),
                        tags,
                        form.note().trim(),
                        form.organization(),
                        id,
                        form.version());
        if (updated != 1) {
            throw new IllegalArgumentException("档案已由其他员工更新, 请重新打开核对");
        }
    }

    /** 读取工作室已维护的会员等级及权益说明. */
    public List<Map<String, Object>> tiers(OrgActionScope scope, boolean enabledOnly) {
        var args = new ArrayList<Object>();
        String where = scope.andWhere("scope_org_no", args);
        return jdbc.queryForList(
                """
                SELECT id,scope_org_no AS organization,name,benefits,enabled,version
                FROM CC_CUSTOMER_TIER WHERE 1=1
                """
                        + where
                        + (enabledOnly ? " AND enabled=1" : "")
                        + " ORDER BY enabled DESC,name,id LIMIT 500",
                args.toArray());
    }

    /** 按工作室明确配置名称、权益说明和启用状态. */
    public record TierForm(
            Long id,
            String organization,
            String name,
            String benefits,
            boolean enabled,
            Integer version) {}

    /** 新建或维护会员等级, 历史授权在停用后保留, 不能继续新分配. */
    @Transactional
    public void saveTier(TierForm form, OrgActionScope scope) {
        requireOrg(form.organization(), scope);
        if (form.name() == null
                || form.name().isBlank()
                || form.name().length() > 48
                || form.benefits() == null
                || form.benefits().length() > 600) {
            throw new IllegalArgumentException("会员等级名称不能为空, 权益说明最多 600 字");
        }
        if (form.id() == null) {
            jdbc.update(
                    "INSERT INTO CC_CUSTOMER_TIER(scope_org_no,name,benefits,enabled) VALUES"
                            + " (?,?,?,?)",
                    form.organization(),
                    form.name().trim(),
                    form.benefits().trim(),
                    form.enabled());
            return;
        }
        if (jdbc.update(
                        """
                        UPDATE CC_CUSTOMER_TIER SET name=?,benefits=?,enabled=?,version=version+1
                        WHERE id=? AND scope_org_no=? AND version=?
                        """,
                        form.name().trim(),
                        form.benefits().trim(),
                        form.enabled(),
                        form.id(),
                        form.organization(),
                        form.version())
                != 1) {
            throw new IllegalArgumentException("会员等级已变更或不存在, 请重新读取");
        }
    }

    /** 小程序仅显示当前店铺本人已分配且启用的会员等级. */
    public String memberName(long userId) {
        String org = organizations.defaultOrganization();
        if (org == null) {
            return "普通会员";
        }
        return jdbc
                .queryForList(
                        """
                        SELECT t.name FROM CC_CUSTOMER_PROFILE p JOIN CC_CUSTOMER_TIER t
                          ON p.scope_org_no=t.scope_org_no AND p.tier_id=t.id
                        WHERE p.scope_org_no=? AND p.user_id=? AND t.enabled=1
                        """,
                        String.class,
                        org,
                        userId)
                .stream()
                .findFirst()
                .orElse("普通会员");
    }

    /** 会员发放只选择当前商城可用的满减或包邮券, 不混入自动新人券. */
    public List<Map<String, Object>> couponChoices(long id, String org, OrgActionScope scope) {
        requireMemberCouponScope(id, org, scope);
        return jdbc.queryForList(
                """
                SELECT c.id,c.name,c.type_money AS amount,c.send_type AS type FROM mall_coupon c
                WHERE c.id<=255 AND c.send_type IN (0,7)
                  AND (c.send_start_date IS NULL OR c.send_start_date<=NOW())
                  AND (c.send_end_date IS NULL OR c.send_end_date>NOW())
                  AND (c.use_end_date IS NULL OR c.use_end_date>NOW())
                ORDER BY c.id DESC LIMIT 100
                """);
    }

    /** 使用已有领券及订单核销契约, 同成员同一活动仅能发放一次. */
    @Transactional
    public void issueCoupon(long id, String org, int couponId, OrgActionScope scope) {
        requireMemberCouponScope(id, org, scope);
        jdbc.queryForObject("SELECT ID FROM WX_USER WHERE ID=? FOR UPDATE", Long.class, id);
        String source = "member:" + org + ":" + couponId;
        int inserted =
                jdbc.update(
                        """
                        INSERT INTO mall_user_coupon(coupon_id,user_id,add_time,coupon_status,source_key)
                        SELECT c.id,?,NOW(),1,? FROM mall_coupon c WHERE c.id=? AND c.id<=255 AND c.send_type IN (0,7)
                          AND (c.send_start_date IS NULL OR c.send_start_date<=NOW())
                          AND (c.send_end_date IS NULL OR c.send_end_date>NOW())
                          AND (c.use_end_date IS NULL OR c.use_end_date>NOW())
                          AND NOT EXISTS(SELECT 1 FROM mall_user_coupon u WHERE u.user_id=? AND u.source_key=?)
                        """,
                        id,
                        source,
                        couponId,
                        id,
                        source);
        if (inserted != 1) {
            throw new IllegalArgumentException("该活动已发放或优惠券已不可用");
        }
    }

    /** 旧券目录为单商城, 向当前商城且有启用等级的客户发放. */
    private void requireMemberCouponScope(long id, String org, OrgActionScope scope) {
        requireCustomer(id, org, scope);
        if (!org.equals(organizations.defaultOrganization())
                || jdbc.queryForList(
                                """
                                SELECT p.user_id FROM CC_CUSTOMER_PROFILE p JOIN CC_CUSTOMER_TIER t
                                  ON t.id=p.tier_id AND t.scope_org_no=p.scope_org_no AND t.enabled=1
                                WHERE p.user_id=? AND p.scope_org_no=?
                                """,
                                Long.class,
                                id,
                                org)
                        .isEmpty()) {
            throw new IllegalArgumentException("请为当前商城客户分配已启用的会员等级");
        }
    }

    /** 核对顾客已在动作的工作室范围且存在可追溯关系. */
    private void requireCustomer(long id, String org, OrgActionScope scope) {
        requireOrg(org, scope);
        Integer found =
                jdbc.queryForObject(
                        """
                        SELECT COUNT(*) FROM WX_USER u WHERE u.ID=? AND %s AND (
                          EXISTS(SELECT 1 FROM CC_CUSTOMER_PROFILE p WHERE p.user_id=u.ID AND p.scope_org_no=?)
                          OR EXISTS(SELECT 1 FROM mall_order o WHERE o.user_id=u.ID AND o.scope_org_no=?))
                        """
                                .formatted(MINI_ACCOUNT),
                        Integer.class,
                        id,
                        org,
                        org);
        if (found == null || found != 1) {
            throw new IllegalArgumentException("未找到此工作室的客户");
        }
    }

    /** 机构只允许使用当前动作明确授权的编码. */
    private static void requireOrg(String org, OrgActionScope scope) {
        if (org == null || org.isBlank() || !scope.permits(org)) {
            throw new IllegalArgumentException("工作室不在当前操作范围内");
        }
    }

    /** 使用 UNION 去重同一工作室通过登录和订单形成的客户关系. */
    static String customerSet(OrgActionScope scope, List<Object> args) {
        String profiles = scope.andWhere("p.scope_org_no", args);
        String orders = scope.andWhere("o.scope_org_no", args);
        return "SELECT p.scope_org_no,p.user_id FROM CC_CUSTOMER_PROFILE p WHERE 1=1"
                + profiles
                + " UNION SELECT o.scope_org_no,o.user_id FROM mall_order o WHERE o.scope_org_no IS"
                + " NOT NULL"
                + orders;
    }
}
