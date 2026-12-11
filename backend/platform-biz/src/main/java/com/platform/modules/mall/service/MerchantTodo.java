package com.platform.modules.mall.service;

import java.util.Arrays;

/** 工单、发货、退款及反馈的单一待办条件, 供角标、提醒与业务队列共用. */
public enum MerchantTodo {
    WORK_REVIEW("workReview", "PENDING_REVIEW", Area.WORK, "w.status='PENDING_REVIEW'",
            "custom:work-order:list", "custom:work-order:update"),
    WORK_MAKING("workMaking", "MAKING", Area.WORK, "w.status IN ('REVIEWED','PRODUCING')",
            "custom:work-order:list", "custom:work-order:update"),
    WORK_QUALITY("workQuality", "QUALITY_CHECK", Area.WORK, "w.status='QUALITY_CHECK'",
            "custom:work-order:list", "custom:work-order:quality"),
    SHIPMENT("toShip", "toShip", Area.SHIP, """
            o.order_status=201 AND o.pay_status=2 AND o.shipping_status=0
            AND (NOT EXISTS (SELECT 1 FROM CC_ORDER_CUSTOMIZATION c WHERE c.order_id=o.id)
            OR EXISTS (SELECT 1 FROM CC_PRODUCTION_WORK_ORDER w WHERE w.order_id=o.id AND w.status='COMPLETED'))
            """.strip(),
            "mall:order:list", "mall:order:ship"),
    REFUND_REVIEW("refundReview", "refundReview", Area.REFUND,
            "r.status='PENDING_REVIEW' AND r.review_result IS NULL", "mall:refund:list", "mall:refund:review"),
    REFUND_EXECUTE("refundExecute", "refundExecute", Area.REFUND,
            "r.status='PENDING_REVIEW' AND r.review_result IS NOT NULL", "mall:refund:list", "mall:refund:execute"),
    REFUND_RETRY("refundRetry", "refundRetry", Area.REFUND,
            "r.status='RETRY' AND (r.next_check_time IS NULL OR r.next_check_time<=NOW())",
            "mall:refund:list", "mall:refund:retry"),
    REFUND_ATTENTION("refundAttention", "refundAttention", Area.REFUND,
            "r.status IN ('PROCESSING','RETRY','MANUAL_REVIEW') AND (r.next_check_time IS NULL OR r.next_check_time<=NOW())",
            "mall:refund:list", "mall:refund:reconcile"),
    REFUND_SUPPORT("supportPending", "supportPending", Area.REFUND,
            "r.status='PENDING_REVIEW' AND r.support_handled_at IS NULL", "mall:aftersale:list", "mall:aftersale:handle"),
    FEEDBACK("feedbackPending", "feedbackPending", Area.FEEDBACK, "f.status=0",
            "mall:feedback:list", "mall:feedback:update");

    /** 关联订单的事项以订单归属为准, 版本仅跟随业务进展. */
    private enum Area {
        WORK("CC_PRODUCTION_WORK_ORDER w JOIN mall_order o ON o.id=w.order_id", "w.id", "o.scope_org_no",
                "w.work_order_no", fingerprint("""
                        w.status,
                        (SELECT MAX(l.id) FROM CC_WORK_ORDER_LOG l WHERE l.work_order_id=w.id),
                        (SELECT e.revision FROM CC_WORK_ORDER_EXECUTION e WHERE e.work_order_id=w.id)
                        """)),
        SHIP("mall_order o", "o.id", "o.scope_org_no", "o.order_sn", fingerprint("""
                o.pay_time,
                (SELECT MAX(l.id) FROM CC_WORK_ORDER_LOG l
                    JOIN CC_PRODUCTION_WORK_ORDER w ON w.id=l.work_order_id WHERE w.order_id=o.id),
                (SELECT JSON_ARRAY(r.refund_no,r.status,r.update_time) FROM CC_REFUND r WHERE r.order_id=o.id)
                """)),
        REFUND("CC_REFUND r JOIN mall_order o ON o.id=r.order_id", "r.order_id", "o.scope_org_no", "o.order_sn",
                fingerprint("""
                        r.refund_no,r.status,r.review_result,r.review_note,r.reviewed_at,
                        r.support_handled_at,r.provider_status,IF(r.status='RETRY',r.attempts,NULL)
                        """)),
        FEEDBACK("mall_feedback f", "f.msg_id", "f.scope_org_no", "NULL", "1");

        final String from;
        final String id;
        final String organization;
        final String label;
        final String revision;

        /** 声明业务表、归属与有意义的版本来源. */
        Area(String from, String id, String organization, String label, String revision) {
            this.from = from;
            this.id = id;
            this.organization = organization;
            this.label = label;
            this.revision = revision;
        }
    }

    private final String summaryKey;
    private final String filter;
    private final Area area;
    private final String condition;
    private final String listPermission;
    private final String actionPermission;

    /** 将待办阶段与页面入口、权限绑定. */
    MerchantTodo(String summaryKey, String filter, Area area, String condition,
            String listPermission, String actionPermission) {
        this.summaryKey = summaryKey;
        this.filter = filter;
        this.area = area;
        this.condition = condition;
        this.listPermission = listPermission;
        this.actionPermission = actionPermission;
    }

    /** 从业务页的固定筛选值定位定义, 普通历史列表仍按原业务权限处理. */
    public static MerchantTodo forFilter(String filter, String listPermission) {
        return Arrays.stream(values())
                .filter(task -> task.filter.equals(filter) && task.listPermission.equals(listPermission))
                .findFirst()
                .orElse(null);
    }

    /** 返回工作台统计键. */
    public String summaryKey() { return summaryKey; }
    /** 返回当前列表读取权限. */
    public String listPermission() { return listPermission; }
    /** 返回当前阶段处理权限. */
    public String actionPermission() { return actionPermission; }
    /** 反馈的处理入口先读取反馈详情, 与提醒一起校验. */
    public String[] permissions() {
        return this == FEEDBACK
                ? new String[] {listPermission, actionPermission, "mall:feedback:info"}
                : new String[] {listPermission, actionPermission};
    }
    /** 返回固定查询表和关联. */
    public String from() { return area.from; }
    /** 返回用于定位业务记录的列. */
    public String id() { return area.id; }
    /** 返回业务归属列. */
    public String organization() { return area.organization; }
    /** 返回可展示的工单或订单编号. */
    public String label() { return area.label; }
    /** 返回当前待办的业务修订表达式. */
    public String revision() { return area.revision; }
    /** 返回该阶段的待处理条件. */
    public String condition() { return condition; }

    /** 以员工、当前阶段和当前修订匹配忽略记录. 员工值只通过调用方参数绑定. */
    public String ignoredBy(String staffPlaceholder) {
        return "EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE reminder WHERE reminder.staff_id="
                + staffPlaceholder + " AND reminder.kind='" + name() + "' AND reminder.target_id=" + area.id
                + " AND reminder.business_revision=" + area.revision + ")";
    }

    /** 用同一条件生成业务页关联 ID 查询. */
    public String pendingIds(String staffPlaceholder) {
        return "SELECT " + area.id + " FROM " + area.from + " WHERE " + condition + " AND NOT "
                + ignoredBy(staffPlaceholder);
    }

    /** MyBatis 只注入此固定 SQL 模板, 员工标识随后由映射器绑定. */
    public static String shippingQueueSql() {
        return SHIPMENT.pendingIds("#{params.reminderStaff}");
    }

    /** 反馈从提交到处理仅有一个待回复阶段, 新反馈使用新 ID. */
    public static String feedbackQueueSql() {
        return FEEDBACK.pendingIds("#{params.reminderStaff}");
    }

    /** 从有业务意义的字段取稳定指纹, 不因自动查单租约或页面刷新而改变. */
    private static String fingerprint(String fields) {
        return "CAST(CONV(LEFT(SHA2(JSON_ARRAY(" + fields + "),256),15),16,10) AS UNSIGNED)+1";
    }
}
