package com.platform.modules.custom.service;

import com.platform.modules.mall.service.ContactPhone;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.dao.CustomDesignSnapshotDao;
import com.platform.modules.custom.dto.CustomQuoteRequest;
import com.platform.modules.custom.entity.CustomDesignSnapshotEntity;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 定制申请、提交版本、商家正式报价及顾客确认共用一条状态链. */
@Service
@RequiredArgsConstructor
public class FormalCustomization {
    private final JdbcTemplate jdbc;
    private final CustomDesignSnapshotDao designs;
    private final CustomQuoteService estimates;
    private final BusinessOrganization organizations;
    private final com.platform.modules.community.InspirationService inspiration;

    private static final String NEEDS_QUOTE = com.platform.modules.mall.service.StaffReminders.needsQuote("r");
    private static final String REQUEST_SUMMARIES = """
            SELECT r.*,g.name AS goods_name,w.NICKNAME AS customer_name,d.created_at AS submitted_at,
                NULLIF(JSON_UNQUOTE(JSON_EXTRACT(d.configuration_json,'$.designName')), 'null') AS design_name,
                CONCAT(LEFT(c.phone,3),'****',RIGHT(c.phone,4)) AS contact_masked,
                c.contact_source,
                JSON_UNQUOTE(JSON_EXTRACT(d.configuration_json,'$.referenceEstimate')) AS reference_estimate,
                JSON_UNQUOTE(JSON_EXTRACT(d.configuration_json,'$.previewThumbnailPng')) AS thumbnail,
                q.amount AS quote_amount, q.expires_at<=NOW() AS quote_expired,
                intent.status AS intent_status
            FROM CC_CUSTOM_REQUEST r
            JOIN CC_CUSTOM_REQUEST_DESIGN d ON d.request_id=r.id AND d.revision=r.design_revision
            LEFT JOIN mall_goods g ON g.id=r.goods_id AND g.scope_org_no=r.scope_org_no
            LEFT JOIN CC_PURCHASE_INTENT intent ON intent.active_design_id=r.snapshot_id
                AND intent.user_id=r.user_id AND intent.scope_org_no=r.scope_org_no
            LEFT JOIN WX_USER w ON w.ID=r.user_id
            LEFT JOIN CC_CUSTOM_REQUEST_CONTACT c ON c.request_id=r.id AND c.design_revision=r.design_revision
            LEFT JOIN CC_CUSTOM_FORMAL_QUOTE q ON q.request_id=r.id AND q.version=r.quote_version
                AND q.design_revision=r.design_revision
            """;

    /** 列表提供当前版本的时间及估价, 复用原申请字段契约. */
    public record Summary(
            @com.fasterxml.jackson.annotation.JsonUnwrapped Request request,
            String goodsName,
            String customerName,
            java.sql.Timestamp submittedAt,
            BigDecimal referenceEstimate,
            BigDecimal quoteAmount,
            String previewThumbnailPng,
            String contactMasked,
            String contactSource,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            String reminder, boolean quoteExpired, boolean hasIntent) {}

    /** 操作员与顾客共享公开的申请状态, 排除内部账户字段. */
    public record Request(
            long id,
            long snapshotId,
            long userId,
            int goodsId,
            String organization,
            String status,
            int revision,
            int designRevision,
            int quoteVersion,
            Integer orderId) {}

    /** 店铺报价人填写的材料实际单价, 配套费用用十进制金额. */
    public record Item(long optionId, BigDecimal unitPrice) {}

    /** 保存新报价时提交申请版本, 防止同时报价或覆盖他人建议. */
    public record QuoteForm(
            int revision,
            List<Item> items,
            BigDecimal labor,
            BigDecimal extra,
            BigDecimal discount,
            BigDecimal freight,
            int validHours,
            int productionDays,
            String instructions) {}

    /** 顾客确认明确的报价版本, 避免浏览过程中的金额变化. */
    public record Decision(int version, boolean accepted) {}

    /** 顾客明确提交后复制设计, 私人草稿及库存保持原样. */
    @Transactional
    public Request submit(long snapshotId, long userId, Long sourcePostId, Long snapshotVersion,
            boolean assessment) {
        return submit(snapshotId, userId, sourcePostId, snapshotVersion, assessment, null);
    }

    /** 为本次设计修订保存已授权联系号码, 与申请一起提交事务. */
    @Transactional
    public Request submit(long snapshotId, long userId, Long sourcePostId, Long snapshotVersion,
            boolean assessment, ContactPhone contactPhone) {
        lockSnapshot(snapshotId, userId);
        var snapshot = ownSnapshot(snapshotId, userId);
        if (!"DRAFT".equals(snapshot.getStatus())) {
            throw new IllegalArgumentException("请选择新的设计草稿");
        }
        if (snapshotVersion != null && !snapshotVersion.equals(snapshot.getVersion())) {
            throw new IllegalArgumentException("草稿已在其他页面更新，请重新打开后确认提交");
        }
        String org = organizations.defaultOrganization();
        if (org == null
                || jdbc.queryForList(
                                """
                                SELECT g.id FROM mall_goods g JOIN CC_CUSTOM_PRODUCT p ON p.goods_id=g.id
                                WHERE g.id=? AND g.scope_org_no=? AND g.is_delete=0 AND g.is_on_sale=1 AND p.enabled=1
                                """,
                                Integer.class,
                                snapshot.getGoodsId(),
                                org)
                        .isEmpty()) {
            throw new IllegalArgumentException("该款式尚未开放定制申请");
        }
        Request current = bySnapshot(snapshotId, userId, true);
        boolean existing = current != null && List.of("SUBMITTED", "QUOTED", "ACCEPTED").contains(current.status())
                && designVersion(current) == snapshot.getVersion() && org.equals(current.organization());
        if (existing) {
            recordContact(current, contactPhone);
            return current;
        }
        var design = JsonContract.read(snapshot.getConfigurationJson(), CustomQuoteRequest.class);
        var check = estimates.quoteDraft(design);
        if (!Boolean.TRUE.equals(check.get("checkoutReady"))
                && !(assessment && Boolean.TRUE.equals(check.get("evaluationAllowed")))) {
            Object sizing = check.get("sizing");
            throw new IllegalArgumentException(sizing instanceof Map<?, ?> values && values.get("notice") != null
                    ? values.get("notice").toString() : "当前设计尚不能提交，请检查尺寸与工艺");
        }
        design.setAssessment(!Boolean.TRUE.equals(check.get("checkoutReady")));
        if (design.getDesignName() == null || design.getDesignName().isBlank()) {
            design.setDesignName(designTitle(check));
        }
        if (current == null) {
            jdbc.update(
                    """
                    INSERT INTO CC_CUSTOM_REQUEST(snapshot_id,user_id,goods_id,scope_org_no,status,revision,design_revision)
                    VALUES (?,?,?,?,'SUBMITTED',1,1)
                    """,
                    snapshotId,
                    userId,
                    snapshot.getGoodsId(),
                    org);
            current = bySnapshot(snapshotId, userId, true);
        } else {
            if (!org.equals(current.organization()) || "ORDERED".equals(current.status())) {
                throw new IllegalArgumentException("该申请已下单或不属于当前工作室");
            }
            long version = designVersion(current);
            if (List.of("SUBMITTED", "QUOTED", "ACCEPTED").contains(current.status())
                    && version == snapshot.getVersion()) {
                return current;
            }
            requireEditable(current);
            if ("ACCEPTED".equals(current.status()) && !expired(current)) {
                throw new IllegalArgumentException("请先取消已确认报价再提交新的设计");
            }
            if (version == snapshot.getVersion()) {
                throw new IllegalArgumentException("请先修改并保存新的设计版本");
            }
            jdbc.update(
                    """
                    UPDATE CC_CUSTOM_REQUEST SET design_revision=design_revision+1,revision=revision+1,
                      status='SUBMITTED',updated_at=NOW() WHERE id=?
                    """,
                    current.id());
            current = get(current.id(), false);
        }
        jdbc.update(
                """
                INSERT INTO CC_CUSTOM_REQUEST_DESIGN(request_id,revision,snapshot_version,configuration_json)
                VALUES (?,?,?,?)
                """,
                current.id(),
                current.designRevision(),
                snapshot.getVersion(),
                JsonContract.write(design));
        recordContact(current, contactPhone);
        event(current, "SUBMITTED", Boolean.TRUE.equals(design.getAssessment()) ? "申请商家评估工艺" : "");
        if (sourcePostId != null) {
            inspiration.linkRequest(
                    current.id(),
                    inspiration.trustedSource(sourcePostId, userId, snapshot.getGoodsId(), true));
        }
        return current;
    }

    /** 保存一次设计版本的独立授权, 不覆写重试前的号码或历史资料. */
    private void recordContact(Request request, ContactPhone phone) {
        if (phone == null) return;
        jdbc.update("""
                INSERT INTO CC_CUSTOM_REQUEST_CONTACT(request_id, design_revision, phone, contact_source)
                VALUES (?,?,?,?)
                ON DUPLICATE KEY UPDATE authorized_at=authorized_at
                """, request.id(), request.designRevision(), phone.number(), phone.source().name());
    }

    /** 仅复用本人在同一工作室且对应当前已确认报价的设计号码. */
    public ContactPhone purchaseContact(long snapshotId, long userId, int quoteVersion) {
        return jdbc.query("""
                SELECT c.phone,c.contact_source FROM CC_CUSTOM_REQUEST r JOIN CC_CUSTOM_REQUEST_CONTACT c
                    ON c.request_id=r.id AND c.design_revision=r.design_revision
                WHERE r.snapshot_id=? AND r.user_id=? AND r.scope_org_no=?
                    AND r.quote_version=? AND r.status='ACCEPTED'
                """, (row, index) -> {
                    String source = row.getString("contact_source");
                    return new ContactPhone(row.getString("phone"),
                            source == null ? null : ContactPhone.Source.valueOf(source));
                }, snapshotId, userId, organizations.defaultOrganization(), quoteVersion)
                .stream().findFirst().orElse(null);
    }

    /** 按申请编号倒序翻页, 仅查询本人所在工作室. */
    public List<Summary> mine(long userId, long beforeId) {
        if (beforeId < 0) throw new IllegalArgumentException("申请编号无效");
        return jdbc.query(
                REQUEST_SUMMARIES + " WHERE r.user_id=? AND r.scope_org_no=? AND r.id<? ORDER BY r.id DESC LIMIT 50",
                (row, index) -> summary(row, false), userId, organizations.defaultOrganization(),
                beforeId == 0 ? Long.MAX_VALUE : beforeId);
    }

    /** 个人中心只取当前版本待确认的有效报价数, 不传输设计缩略图. */
    public int waitingQuotes(long userId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM CC_CUSTOM_REQUEST r
                JOIN CC_CUSTOM_FORMAL_QUOTE q ON q.request_id=r.id AND q.version=r.quote_version
                    AND q.design_revision=r.design_revision
                WHERE r.user_id=? AND r.scope_org_no=? AND r.status='QUOTED' AND q.expires_at>NOW()
                    AND NOT EXISTS (SELECT 1 FROM CC_PURCHASE_INTENT i WHERE i.user_id=r.user_id
                        AND i.scope_org_no=r.scope_org_no AND i.active_design_id=r.snapshot_id)
                """, Integer.class, userId, organizations.defaultOrganization());
    }

    /** 与提交申请保持相同的加锁顺序, 仅退回修改的申请可原地续编. */
    public void requireDraftChange(long snapshotId, long userId, boolean archive) {
        lockSnapshot(snapshotId, userId);
        Request row = bySnapshot(snapshotId, userId, true);
        if (row == null) return;
        requireOwner(row, userId);
        if (archive) throw new IllegalArgumentException("该设计已关联定制申请，需保留原记录");
        if (!List.of("CHANGES", "DECLINED").contains(row.status())) {
            throw new IllegalArgumentException("原设计已提交，请在我的设计中另存搭配");
        }
        requireEditable(row);
    }

    /** 私人设计列表按本人的已提交版本关联申请, 仅返回当前工作室的链接. */
    public Map<Long, Map<String, Object>> linkedRequests(long userId, List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        var parameters = new ArrayList<Object>();
        parameters.add(userId);
        parameters.add(organizations.defaultOrganization());
        parameters.addAll(ids);
        var marks = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        var results = new java.util.LinkedHashMap<Long, Map<String, Object>>();
        jdbc.query("""
                SELECT r.snapshot_id,r.id,r.status,d.snapshot_version FROM CC_CUSTOM_REQUEST r
                JOIN CC_CUSTOM_REQUEST_DESIGN d ON d.request_id=r.id AND d.revision=r.design_revision
                WHERE r.user_id=? AND r.scope_org_no=? AND r.snapshot_id IN (
                """ + marks + ")", result -> {
            results.put(result.getLong(1), Map.of("id", result.getLong(2), "status", result.getString(3),
                    "snapshotVersion", result.getLong(4)));
        }, parameters.toArray());
        return results;
    }

    /** 工作室队列按授权机构分页及状态筛选. */
    public Map<String, Object> queue(OrgActionScope scope, String state, int page, int size) {
        return queue(scope, state, page, size, null, "ALL", new OrgActionScope(false, List.of()),
                new OrgActionScope(false, List.of()), List.of());
    }

    /** 待办入口只隐藏本员工忽略的当前版本, 普通列表保留原业务记录. */
    public Map<String, Object> queue(OrgActionScope scope, String state, int page, int size,
            String staff, String reminders, OrgActionScope reviewScope, OrgActionScope quoteScope, List<Long> ids) {
        if (!List.of("ALL", "PENDING", "IGNORED").contains(reminders) || page < 1
                || page > 10000
                || size < 1
                || size > 100
                || state != null
                        && !List.of(
                                        "SUBMITTED",
                                        "CHANGES",
                                        "DECLINED",
                                        "QUOTED",
                                        "ACCEPTED",
                                        "ORDERED",
                                        "TO_QUOTE")
                                .contains(state)) {
            throw new IllegalArgumentException("分页或筛选条件无效");
        }
        var args = new ArrayList<Object>();
        String where = " WHERE 1=1" + scope.andWhere("r.scope_org_no", args)
                + com.platform.modules.mall.service.StaffReminders.idFilter("r.id", ids, args);
        if ("TO_QUOTE".equals(state)) {
            where += " AND " + NEEDS_QUOTE;
        } else if (state != null) {
            where += " AND r.status=?";
            args.add(state);
        }
        if (!"ALL".equals(reminders)) {
            where += " AND " + reminderEligibility(reviewScope, quoteScope, args)
                    + ("PENDING".equals(reminders) ? " AND NOT " : " AND ") + ignoredReminder();
            args.add(staff);
        }
        Long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM CC_CUSTOM_REQUEST r" + where,
                        Long.class,
                        args.toArray());
        args.add(size);
        args.add((page - 1) * size);
        String reminderProjection = staff == null ? "0" : ignoredReminder();
        if (staff != null) args.addFirst(staff);
        var records =
                jdbc.query(
                        REQUEST_SUMMARIES.replace("SELECT r.*,", "SELECT r.*," + reminderProjection + " AS reminder_ignored,")
                                + where + " ORDER BY r.id DESC LIMIT ? OFFSET ?",
                        (row, index) -> {
                            String status = row.getString("status");
                            String org = row.getString("scope_org_no");
                            boolean eligible = ("SUBMITTED".equals(status) && reviewScope.permits(org))
                                    || (quoteScope.permits(org) && (List.of("SUBMITTED", "DECLINED").contains(status)
                                            || (List.of("QUOTED", "ACCEPTED").contains(status)
                                                    && row.getBoolean("quote_expired") && row.getString("intent_status") == null)));
                            return summary(row, true, reviewScope.permits(org),
                                    eligible ? (row.getBoolean("reminder_ignored") ? "IGNORED" : "PENDING") : null);
                        },
                        args.toArray());
        return Map.of("records", records, "total", total == null ? 0 : total);
    }

    /** 两种经授权的定制动作共用一次提醒, 历史忽略对同一修订继续有效. */
    private static String ignoredReminder() {
        return "EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=?"
                + " AND m.kind IN ('CUSTOM','CUSTOM_REVIEW') AND m.target_id=r.id AND m.business_revision=r.revision)";
    }

    /** 工作室权限分别与审核和报价状态组合, 参数只由已授权机构生成. */
    private static String reminderEligibility(OrgActionScope review, OrgActionScope quote, List<Object> args) {
        return "((r.status='SUBMITTED'" + review.andWhere("r.scope_org_no", args)
                + ") OR (" + NEEDS_QUOTE + quote.andWhere("r.scope_org_no", args) + "))";
    }

    /** 只更新当前员工已看到的修订, 审核和报价入口共享忽略与恢复. */
    public int changeReminders(String staff, OrgActionScope review, OrgActionScope quote,
            Map<Long, Integer> targets, boolean ignore) {
        int updated = 0;
        for (var target : new java.util.TreeMap<>(targets).entrySet()) {
            var args = new ArrayList<Object>();
            args.add(target.getKey());
            args.add(target.getValue());
            args.add(staff);
            var rows = jdbc.queryForList("SELECT r.id FROM CC_CUSTOM_REQUEST r WHERE r.id=? AND r.revision=?"
                    + (ignore ? " AND NOT " : " AND ") + ignoredReminder()
                    + " AND " + reminderEligibility(review, quote, args) + " FOR UPDATE", Long.class, args.toArray());
            if (rows.isEmpty()) continue;
            if (ignore) {
                jdbc.update("""
                        INSERT INTO CC_STAFF_REMINDER_IGNORE(staff_id,kind,target_id,business_revision) VALUES(?,'CUSTOM',?,?)
                        ON DUPLICATE KEY UPDATE business_revision=?
                        """, staff, target.getKey(), target.getValue(), target.getValue());
            } else {
                jdbc.update("DELETE FROM CC_STAFF_REMINDER_IGNORE WHERE staff_id=? AND kind IN ('CUSTOM','CUSTOM_REVIEW')"
                        + " AND target_id=? AND business_revision=?", staff, target.getKey(), target.getValue());
            }
            updated++;
        }
        return updated;
    }

    /** 只认本人在同一工作室仍有效的需求, 撤销后释放设计占用. */
    private Map<String, Object> activeIntent(Request row) {
        return jdbc.queryForList("""
                SELECT id,status FROM CC_PURCHASE_INTENT
                WHERE user_id=? AND active_design_id=? AND scope_org_no=?
                """, row.userId(), row.snapshotId(), row.organization()).stream().findFirst().orElse(null);
    }

    /** 购买需求处理期间不能覆盖顾客已经确认的设计或报价. */
    private void requireEditable(Request row) {
        if (activeIntent(row) != null) throw new IllegalArgumentException("请先查看已提交的购买需求，处理后再修改报价");
    }

    /** 顾客只能读取自己提交的副本, 包含正式报价的历史版本. */
    public Map<String, Object> customerDetail(long id, long userId) {
        Request row = get(id, false);
        requireOwner(row, userId);
        var result = detail(row);
        result.put("purchaseIntent", activeIntent(row));
        return result;
    }

    /** 仅展示该次修订绑定的正式报价或相同版本快照, 不读取顾客后续私人修改. */
    private Map<String, Object> submittedEstimate(Request row) {
        String json = jdbc.queryForList("""
                SELECT details_json FROM CC_CUSTOM_FORMAL_QUOTE
                WHERE request_id=? AND version=? AND design_revision=?
                """, String.class, row.id(), row.quoteVersion(), row.designRevision())
                .stream().findFirst().orElse(null);
        if (json == null) {
            var snapshot = designs.selectById(row.snapshotId());
            if (snapshot != null && snapshot.getUserId().equals(row.userId())
                    && snapshot.getVersion() == designVersion(row)) {
                json = snapshot.getPriceBreakdownJson();
            }
        }
        var display = new java.util.LinkedHashMap<String, Object>();
        if (json != null && !json.isBlank()) {
            Map<?, ?> saved = JsonContract.read(json, Map.class);
            for (String field : List.of("components", "arrangement", "basePrice", "sizing", "totalPrice")) {
                if (saved.containsKey(field)) display.put(field, saved.get(field));
            }
        }
        display.put("checkoutReady", false);
        return display;
    }

    /** 商家查看已提交副本和当下制作校验, 私人草稿不在此接口读取. */
    public Map<String, Object> staffDetail(
            long id, OrgActionScope scope, OrgActionScope contactScope, OrgActionScope intentScope) {
        Request row = get(id, false);
        requireScope(row, scope);
        var result = new java.util.LinkedHashMap<>(detail(row));
        var configuration = configuration(row);
        var intent = activeIntent(row);
        Map<String, Object> estimate;
        try {
            if (intent != null || row.orderId() != null) {
                estimate = submittedEstimate(row);
                result.put("historical", true);
            } else {
                estimate = estimates.quoteDraft(configuration);
            }
        } catch (IllegalArgumentException unavailable) {
            estimate = submittedEstimate(row);
            result.put("historical", true);
            result.put("estimateNotice", "当前材料或款式无法重新估价，请和顾客确认后调整设计。");
        }
        result.put("estimate", estimate);
        result.put("goodsName", configuration.getDesignName() == null || configuration.getDesignName().isBlank()
                ? designTitle(estimate) : configuration.getDesignName());
        result.put("hasIntent", intent != null);
        if (intentScope.permits(row.organization())) {
            if (intent != null) {
                result.put("purchaseIntentId", intent.get("id"));
                result.put("purchaseStatus", intent.get("status"));
            }
            if (row.orderId() != null || intent != null) {
                result.put("shipping", shippingForRequest(row, intent));
            }
        }
        result.put("customerName", jdbc.queryForList("SELECT NICKNAME FROM WX_USER WHERE ID=?",
                row.userId()).stream().findFirst().map(record -> record.get("NICKNAME")).orElse(""));
        if (contactScope.permits(row.organization())) {
            var contact = jdbc.queryForList("""
                    SELECT CONCAT(LEFT(phone,3),'****',RIGHT(phone,4)) AS masked,contact_source
                      FROM CC_CUSTOM_REQUEST_CONTACT WHERE request_id=? AND design_revision=?
                    """, row.id(), row.designRevision()).stream().findFirst().orElse(null);
            result.put("canViewContact", true);
            if (contact != null) {
                result.put("contactMasked", contact.get("masked"));
                result.put("contactSource", contact.get("contact_source"));
            }
        }
        return result;
    }

    /** 只读取同工作室、同顾客本次交易的收货快照, 不从地址簿推断历史收件人. */
    private Map<String, Object> shippingForRequest(Request row, Map<String, Object> intent) {
        if (row.orderId() != null) {
            return jdbc.queryForList("""
                    SELECT consignee AS name, mobile AS phone,
                           CONCAT_WS('',province,city,district) AS region, address AS detail, order_sn AS orderNumber
                    FROM mall_order WHERE id=? AND user_id=? AND scope_org_no=?
                    """, row.orderId(), row.userId(), row.organization()).stream()
                    .findFirst().orElseGet(Map::of);
        }
        return jdbc.queryForList("""
                SELECT JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.shippingAddress.name')) AS name,
                       JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.shippingAddress.phone')) AS phone,
                       JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.shippingAddress.region')) AS region,
                       JSON_UNQUOTE(JSON_EXTRACT(snapshot_json,'$.shippingAddress.detail')) AS detail
                FROM CC_PURCHASE_INTENT
                WHERE id=? AND user_id=? AND active_design_id=? AND scope_org_no=?
                  AND JSON_TYPE(JSON_EXTRACT(snapshot_json,'$.shippingAddress'))='OBJECT'
                """, intent.get("id"), row.userId(), row.snapshotId(), row.organization()).stream()
                .findFirst().orElseGet(Map::of);
    }

    /** 只有处理定制的岗位可查看完整号码, 调用方须以相同权限审计. */
    public String staffContact(long id, OrgActionScope scope) {
        Request row = get(id, false);
        requireScope(row, scope);
        return jdbc.queryForList("""
                SELECT phone FROM CC_CUSTOM_REQUEST_CONTACT WHERE request_id=? AND design_revision=?
                """, String.class, row.id(), row.designRevision()).stream().findFirst().orElse("");
    }

    /** 商家建议修改后允许顾客按新设计版本再提交. */
    @Transactional
    public void advise(long id, int revision, String note, OrgActionScope scope) {
        Request row = get(id, true);
        requireScope(row, scope);
        checkRevision(row, revision, "SUBMITTED", "DECLINED", "QUOTED");
        if (note == null || note.isBlank() || note.length() > 500) {
            throw new IllegalArgumentException("请填写 1 至 500 字修改建议");
        }
        transition(row, "CHANGES", note.trim());
    }

    /** 正式报价冻结实测工艺和材料用量, 支持实际单价和独立费用. */
    @Transactional
    public int publish(long id, QuoteForm form, OrgActionScope scope) {
        Request row = get(id, true);
        requireScope(row, scope);
        requireEditable(row);
        if ("ACCEPTED".equals(row.status()) && expired(row)) {
            checkRevision(row, form.revision(), "ACCEPTED");
        } else {
            checkRevision(row, form.revision(), "SUBMITTED", "DECLINED", "QUOTED");
        }
        if (form.items() == null
                || form.validHours() < 1
                || form.validHours() > 720
                || form.productionDays() < 1
                || form.productionDays() > 365
                || form.instructions() == null
                || form.instructions().length() > 500) {
            throw new IllegalArgumentException("请核对报价明细、有效期及制作周期");
        }
        ObjectNode body = productionQuote(row);
        var components = body.path("components");
        if (form.items().size() != components.size()) {
            throw new IllegalArgumentException("正式报价须列出全部实际用料");
        }
        var rates = new java.util.HashMap<Long, BigDecimal>();
        for (Item item : form.items()) {
            if (item == null || !validMaterialRate(item.unitPrice())
                    || rates.put(item.optionId(), item.unitPrice()) != null) {
                throw new IllegalArgumentException("报价材料不能重复");
            }
        }
        BigDecimal subtotal = BigDecimal.ZERO;
        boolean materialsAdjusted = false;
        for (JsonNode item : components) {
            var line = (ObjectNode) item;
            BigDecimal rate = rates.get(item.path("optionId").asLong());
            if (rate == null) {
                throw new IllegalArgumentException("报价材料与提交的定制设计不一致");
            }
            if (!"mm".equals(item.path("unit").asText())) amount(rate);
            BigDecimal price = rate.multiply(BigDecimal.valueOf(item.path("quantity").asInt()))
                    .setScale(2, java.math.RoundingMode.HALF_UP);
            materialsAdjusted |= price.compareTo(item.path("linePrice").decimalValue()) != 0;
            line.put("unitPrice", rate);
            line.put("linePrice", price);
            subtotal = subtotal.add(price);
        }
        BigDecimal labor = amount(form.labor());
        if ((materialsAdjusted || labor.compareTo(body.path("basePrice").decimalValue()) != 0)
                && form.instructions().isBlank()) {
            throw new IllegalArgumentException("调整参考加工费或材料费用时，请说明调整原因");
        }
        BigDecimal extra = amount(form.extra());
        BigDecimal discount = amount(form.discount());
        BigDecimal freight = amount(form.freight());
        BigDecimal total = subtotal.add(labor).add(extra).add(freight).subtract(discount);
        if (amount(total).compareTo(new BigDecimal("0.01")) < 0) {
            throw new IllegalArgumentException("正式报价总额至少为 0.01 元");
        }
        body.put("formalQuoteVersion", row.quoteVersion() + 1);
        body.put("totalPrice", total);
        body.put("materialSubtotal", subtotal);
        body.put("labor", labor);
        body.put("extra", extra);
        body.put("discount", discount);
        body.put("freight", freight);
        body.put("productionDays", form.productionDays());
        body.put("instructions", form.instructions().trim());
        int version = row.quoteVersion() + 1;
        jdbc.update(
                """
                INSERT INTO CC_CUSTOM_FORMAL_QUOTE(request_id,version,design_revision,details_json,amount,expires_at)
                VALUES (?,?,?,?,?,DATE_ADD(NOW(),INTERVAL ? HOUR))
                """,
                id,
                version,
                row.designRevision(),
                body.toString(),
                total,
                form.validHours());
        jdbc.update("UPDATE CC_CUSTOM_REQUEST SET quote_version=? WHERE id=?", version, id);
        transition(row, "QUOTED", "");
        return version;
    }

    /** 确认使用工作室已发布且未过期的精确报价版本. */
    @Transactional
    public void decide(long id, long userId, Decision decision) {
        Request before = get(id, false);
        requireOwner(before, userId);
        lockSnapshot(before.snapshotId(), userId);
        Request row = get(id, true);
        requireOwner(row, userId);
        if ("ACCEPTED".equals(row.status())
                && decision.accepted()
                && row.quoteVersion() == decision.version()) {
            return;
        }
        requireEditable(row);
        if (!"QUOTED".equals(row.status())
                        && !("ACCEPTED".equals(row.status()) && !decision.accepted())
                || decision.version() != row.quoteVersion()) {
            throw new IllegalArgumentException("报价已变更, 请刷新后重新确认");
        }
        if (decision.accepted()) {
            var snapshot = ownSnapshot(row.snapshotId(), userId);
            if (!"DRAFT".equals(snapshot.getStatus())
                    || snapshot.getVersion() != designVersion(row)) {
                throw new IllegalArgumentException("设计已修改, 请先重新提交申请");
            }
            quoted(row);
        }
        transition(row, decision.accepted() ? "ACCEPTED" : "DECLINED", "");
    }

    /** 读取或锁定本人的当前有效报价, 建单时复核实测参数及库存后仍使用确认金额. */
    public ObjectNode forCheckout(long snapshotId, long userId, boolean lock) {
        if (lock) {
            lockSnapshot(snapshotId, userId);
        }
        Request row = bySnapshot(snapshotId, userId, lock);
        if (row == null || !"ACCEPTED".equals(row.status())) {
            throw new IllegalArgumentException("请先提交定制申请并确认商家正式报价");
        }
        requireOwner(row, userId);
        var snapshot = ownSnapshot(snapshotId, userId);
        if (!"DRAFT".equals(snapshot.getStatus()) || snapshot.getVersion() != designVersion(row)) {
            throw new IllegalArgumentException("当前设计已修改, 请重新提交报价申请");
        }
        ObjectNode approved = quoted(row);
        if (!lock) {
            approved.put("goodsName", goodsName(row));
            approved.put("previewPng", configuration(row).getPreviewPng());
        } else {
            ObjectNode current = productionQuote(row);
            if (!geometry(approved).equals(FormalCustomization::compareGeometryValue, geometry(current))) {
                throw new IllegalArgumentException("材料或工艺已变更, 请联系商家重新报价");
            }
        }
        return approved;
    }

    /** 联系确认也核对已同意报价、当前工艺及库存, 保留冻结设计图. */
    public ObjectNode contactQuote(long snapshotId, long userId) {
        var quote = forCheckout(snapshotId, userId, true);
        var row = bySnapshot(snapshotId, userId, true);
        quote.put("previewPng", configuration(row).getPreviewPng());
        return quote;
    }

    /** 已有订单绑定在同一个事务内标记消费, 失败会一起回滚. */
    public void orderCreated(long snapshotId, long userId, int orderId) {
        Request row = bySnapshot(snapshotId, userId, true);
        if (row == null || !"ACCEPTED".equals(row.status())) {
            throw new IllegalStateException("缺少当前订单的已确认报价");
        }
        jdbc.update("UPDATE CC_CUSTOM_REQUEST SET order_id=? WHERE id=?", orderId, row.id());
        transition(row, "ORDERED", "");
        inspiration.inheritRequest(row.id(), orderId);
    }

    /** 有 DIY 模板的商品全部走正式报价, 防止绕过设计直接按普通SKU下单. */
    public boolean isTemplate(Integer goodsId) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM CC_CUSTOM_PRODUCT WHERE goods_id=?)",
                        Boolean.class,
                        goodsId));
    }

    /** 构建同一申请中的设计、报价版本与实际处理时间线. */
    private Map<String, Object> detail(Request row) {
        var quotations =
                jdbc.query(
                        """
                        SELECT version,design_revision,details_json,expires_at,
                          expires_at<=NOW() AS expired,created_at
                        FROM CC_CUSTOM_FORMAL_QUOTE WHERE request_id=? ORDER BY version DESC LIMIT 50
                        """,
                        (record, index) ->
                                Map.of(
                                        "version",
                                        record.getInt(1),
                                        "designRevision",
                                        record.getInt(2),
                                        "details",
                                        JsonContract.object(record.getString(3)),
                                        "expiresAt",
                                        record.getTimestamp(4),
                                        "expired",
                                        record.getBoolean(5),
                                        "createdAt",
                                        record.getTimestamp(6)),
                        row.id());
        var result =
                new java.util.LinkedHashMap<String, Object>(
                        Map.of(
                                "request",
                                row,
                                "design",
                                configuration(row),
                                "goodsName",
                                goodsName(row),
                                "quotes",
                                quotations,
                                "designVersions",
                                jdbc.queryForList(
                                        """
                                        SELECT revision,snapshot_version AS snapshotVersion,created_at AS submittedAt
                                        FROM CC_CUSTOM_REQUEST_DESIGN WHERE request_id=? ORDER BY revision DESC LIMIT 50
                                        """,
                                        row.id()),
                                "events",
                                jdbc.queryForList(
                                        """
                                        SELECT action,note,created_at AS time FROM CC_CUSTOM_REQUEST_EVENT
                                        WHERE request_id=? AND customer_visible=1 ORDER BY revision DESC LIMIT 100
                                        """,
                                        row.id())));

        result.put(
                "primaryProductId",
                jdbc
                        .queryForList(
                                "SELECT primary_product_id FROM mall_goods WHERE id=? AND scope_org_no=? AND"
                                        + " is_delete=0 AND is_on_sale=1 AND primary_product_id>0",
                                Integer.class,
                                row.goodsId(), row.organization())
                        .stream()
                        .filter(java.util.Objects::nonNull)
                        .findFirst()
                        .orElse(null));
        return result;
    }

    /** 款式名称按原申请工作室读取, 商品已移除时仍可识别申请. */
    private String goodsName(Request row) {
        return jdbc.queryForList("SELECT name FROM mall_goods WHERE id=? AND scope_org_no=?",
                String.class, row.goodsId(), row.organization())
                .stream().filter(java.util.Objects::nonNull).findFirst().orElse("定制项链");
    }

    /** 只在商家有申请访问权时返回昵称, 不选择手机号及个人资料. */
    private static Summary summary(java.sql.ResultSet row, boolean staff) throws java.sql.SQLException {
        return summary(row, staff, false);
    }

    /** 商家列表仅为处理岗位返回掩码, 商品模板名称不替代自由搭配. */
    private static Summary summary(java.sql.ResultSet row, boolean staff, boolean listContacts) throws java.sql.SQLException {
        return summary(row, staff, listContacts, null);
    }

    /** 仅商家列表按岗位计算当前修订的员工提醒. */
    private static Summary summary(java.sql.ResultSet row, boolean staff, boolean listContacts, String reminder)
            throws java.sql.SQLException {
        String estimate = row.getString("reference_estimate");
        String thumbnail = row.getString("thumbnail");
        String name = row.getString("design_name");
        return new Summary(request(row), name == null || name.isBlank()
                        ? (staff ? "定制项链" : row.getString("goods_name")) : name,
                staff ? row.getString("customer_name") : null, row.getTimestamp("submitted_at"),
                estimate == null || "null".equals(estimate) ? null : new BigDecimal(estimate),
                row.getBigDecimal("quote_amount"),
                thumbnail != null && thumbnail.length() <= 174764 && !"null".equals(thumbnail) ? thumbnail : null,
                listContacts ? row.getString("contact_masked") : null,
                listContacts ? row.getString("contact_source") : null, reminder,
                row.getBoolean("quote_expired"), row.getString("intent_status") != null);
    }

    /** 根据当前实际珍珠搭配命名默认作品, 不采信模板题名. */
    private static String designTitle(Map<String, Object> quote) {
        if (quote.get("components") instanceof List<?> rows) {
            var pearls = rows.stream().filter(item -> item instanceof Map<?, ?> part
                    && "pearl".equals(part.get("componentType"))).toList();
            if (pearls.size() == 1 && pearls.getFirst() instanceof Map<?, ?> pearl
                    && pearl.get("name") instanceof String name && !name.isBlank() && name.length() <= 66) {
                return name + (Integer.valueOf(1).equals(pearl.get("instances")) ? "单珠项链" : "项链");
            }
            if (pearls.size() > 1) return "珍珠混搭项链";
        }
        return "定制项链";
    }

    /** 真实估价输出必须可制作, 冻结设计的原材料规则也一并保存. */
    private ObjectNode productionQuote(Request row) {
        var estimate = estimates.quote(configuration(row));
        if (!Boolean.TRUE.equals(estimate.get("checkoutReady"))) {
            throw new IllegalArgumentException("当前设计尚未通过可制作校验");
        }
        return (ObjectNode) JsonContract.object(JsonContract.write(estimate));
    }

    /** 从冻结报价中抽取材料尺寸及库存用量, 当前改价不会改变已确认价格. */
    private ArrayNode geometry(ObjectNode quote) {
        var result = JsonNodeFactory.instance.arrayNode();
        for (JsonNode material : quote.path("components")) {
            ObjectNode row = material.deepCopy();
            row.remove(List.of("unitPrice", "linePrice", "assetUrl", "name", "zIndex"));
            result.add(row);
        }
        result.add(quote.path("sizing"));
        return result;
    }

    /** MySQL JSON 与 Java 可能使用不同的数值节点类型, 仍按精确十进制值比较. */
    private static int compareGeometryValue(JsonNode approved, JsonNode current) {
        if (approved.isNumber() && current.isNumber()) {
            return approved.decimalValue().compareTo(current.decimalValue());
        }
        return approved.equals(current) ? 0 : 1;
    }

    /** 从不可变设计版本读取客户提交的配置. */
    private CustomQuoteRequest configuration(Request row) {
        return JsonContract.read(
                jdbc.queryForObject(
                        "SELECT configuration_json FROM CC_CUSTOM_REQUEST_DESIGN WHERE request_id=?"
                                + " AND revision=?",
                        String.class,
                        row.id(),
                        row.designRevision()),
                CustomQuoteRequest.class);
    }

    /** 读取已提交快照修订用于防止提交后静默编辑. */
    private long designVersion(Request row) {
        return jdbc.queryForObject(
                "SELECT snapshot_version FROM CC_CUSTOM_REQUEST_DESIGN WHERE request_id=? AND"
                        + " revision=?",
                Long.class,
                row.id(),
                row.designRevision());
    }

    /** 读取当前有效报价内容, 已过期时拒绝确认或下单. */
    private ObjectNode quoted(Request row) {
        return jdbc
                .queryForList(
                        """
                        SELECT details_json FROM CC_CUSTOM_FORMAL_QUOTE
                        WHERE request_id=? AND version=? AND design_revision=? AND expires_at>NOW()
                        """,
                        String.class,
                        row.id(),
                        row.quoteVersion(),
                        row.designRevision())
                .stream()
                .findFirst()
                .map(json -> (ObjectNode) JsonContract.object(json))
                .orElseThrow(() -> new IllegalArgumentException("报价已过期, 请联系商家重新报价"));
    }

    /** 只有已确认报价到期后, 商家才可在相同申请发布新版本. */
    private boolean expired(Request row) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS(SELECT 1 FROM CC_CUSTOM_FORMAL_QUOTE
                          WHERE request_id=? AND version=? AND expires_at<=NOW())
                        """,
                        Boolean.class,
                        row.id(),
                        row.quoteVersion()));
    }

    /** 只读取本人的单个草稿, 商家详情使用已提交的版本副本. */
    private CustomDesignSnapshotEntity ownSnapshot(long snapshotId, long userId) {
        var snapshot = designs.selectById(snapshotId);
        if (snapshot == null || !Long.valueOf(userId).equals(snapshot.getUserId())) {
            throw new IllegalArgumentException("设计不存在或无权使用");
        }
        return snapshot;
    }

    /** 定制草稿锁与申请锁按固定顺序取得. */
    private void lockSnapshot(long snapshotId, long userId) {
        if (jdbc.queryForList(
                        "SELECT id FROM CC_DESIGN_SNAPSHOT WHERE id=? AND user_id=? FOR UPDATE",
                        Long.class,
                        snapshotId,
                        userId)
                .isEmpty()) {
            throw new IllegalArgumentException("设计不存在或无权使用");
        }
    }

    /** 仅通过可信顾客编号定位申请. */
    private Request bySnapshot(long snapshotId, long userId, boolean lock) {
        return jdbc
                .query(
                        "SELECT * FROM CC_CUSTOM_REQUEST WHERE snapshot_id=? AND user_id=?"
                                + (lock ? " FOR UPDATE" : ""),
                        (row, index) -> request(row),
                        snapshotId,
                        userId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    /** 当前动作使用申请 ID 读取, 写路径持行锁. */
    private Request get(long id, boolean lock) {
        return jdbc
                .query(
                        "SELECT * FROM CC_CUSTOM_REQUEST WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                        (row, index) -> request(row),
                        id)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("定制申请不存在"));
    }

    /** 映射用于权限检查及业务状态的明确字段. */
    private static Request request(java.sql.ResultSet row) throws java.sql.SQLException {
        return new Request(
                row.getLong("id"),
                row.getLong("snapshot_id"),
                row.getLong("user_id"),
                row.getInt("goods_id"),
                row.getString("scope_org_no"),
                row.getString("status"),
                row.getInt("revision"),
                row.getInt("design_revision"),
                row.getInt("quote_version"),
                row.getObject("order_id", Integer.class));
    }

    /** 版本比较和状态约束同时成立才执行变更. */
    private static void checkRevision(Request row, int revision, String... statuses) {
        if (row.revision() != revision || !Set.of(statuses).contains(row.status())) {
            throw new IllegalArgumentException("定制申请状态已变更, 请刷新后操作");
        }
    }

    /** 用户归属从登录后实际用户编号判断. */
    private void requireOwner(Request row, long userId) {
        if (row.userId() != userId
                || !row.organization().equals(organizations.defaultOrganization())) {
            throw new IllegalArgumentException("定制申请不存在");
        }
    }

    /** 申请归属在任何商家查询或写操作之前校验. */
    private static void requireScope(Request row, OrgActionScope scope) {
        if (!scope.permits(row.organization())) {
            throw new IllegalArgumentException("申请不在可办理的工作室范围内");
        }
    }

    /** 保持状态与顾客可见时间线在同一事务提交. */
    private void transition(Request row, String state, String note) {
        jdbc.update(
                "UPDATE CC_CUSTOM_REQUEST SET status=?,revision=revision+1,updated_at=NOW() WHERE"
                        + " id=?",
                state,
                row.id());
        jdbc.update(
                "INSERT INTO CC_CUSTOM_REQUEST_EVENT(request_id,revision,action,note) VALUES"
                        + " (?,?,?,?)",
                row.id(),
                row.revision() + 1,
                state,
                note);
    }

    /** 保存当前提交版本的事件. */
    private void event(Request row, String state, String note) {
        jdbc.update(
                "INSERT INTO CC_CUSTOM_REQUEST_EVENT(request_id,revision,action,note) VALUES"
                        + " (?,?,?,?)",
                row.id(),
                row.revision(),
                state,
                note);
    }

    /** 限定人民币金额精度和存储范围, 不用浮点计算. */
    private static BigDecimal amount(BigDecimal value) {
        if (value == null
                || value.signum() < 0
                || value.scale() > 2
                || value.compareTo(new BigDecimal("99999999.99")) > 0) {
            throw new IllegalArgumentException("金额须为非负且最多两位小数");
        }
        return value;
    }

    /** 毫米库存的每毫米单价支持元/米的两位小数, 结算金额仍按分. */
    private static boolean validMaterialRate(BigDecimal value) {
        return value != null && value.signum() >= 0 && value.stripTrailingZeros().scale() <= 5
                && value.compareTo(new BigDecimal("99999999.99")) <= 0;
    }
}
