package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.MerchantTodo;
import com.platform.common.utils.ShiroUtils;
import com.platform.modules.sys.service.ServiceSettings;

import org.apache.shiro.SecurityUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** 商家工作台只显示有权查看的真实业务统计, 与服务器监控分离. */
@RestController
@RequestMapping("/mall/dashboard")
public class MerchantDashboardController {
    private final JdbcTemplate jdbc;
    private final StaffAuthority authority;
    private final ServiceSettings settings;

    /** 注入授权范围及真实统计所需连接. */
    public MerchantDashboardController(JdbcTemplate jdbc, StaffAuthority authority, ServiceSettings settings) {
        this.jdbc = jdbc;
        this.authority = authority;
        this.settings = settings;
    }

    /** 默认空工作台, 各卡片独立检查入口和动作权限再查询数量. */
    @GetMapping("summary")
    public RestResponse<Object> summary() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("commerceMode", settings.contactCommerce() ? "CONTACT" : "ONLINE");
        shortcut(data, "goods", "mall:goods:list", true);
        shortcut(data, "diy", "custom:config:list", true);
        shortcut(data, "employees", "sys:user:list", true);
        shortcut(data, "roles", "sys:role:list", true);
        shortcut(data, "permissions", "sys:menu:list", false);
        shortcut(data, "audit", "sys:log:list", true);
        shortcut(data, "customers", "mall:customer:list", true);
        shortcut(data, "metrics", "mall:dashboard:metrics", true);
        var subject = SecurityUtils.getSubject();
        if (subject.isPermittedAll("mall:order:list", "mall:order:info", "mall:order:save")) {
            var scope = authority.scope("mall:order:list").intersect(authority.scope("mall:order:info"))
                    .intersect(authority.scope("mall:order:save"));
            if (scope.emergency() || !scope.organizations().isEmpty()) {
                var args = new ArrayList<Object>();
                String filter = scope.andWhere("scope_org_no", args);
                String staff = ShiroUtils.getUserEntity().getUserId();
                var reminderArgs = new ArrayList<>(args);
                reminderArgs.add(staff);
                data.put("contactPending", jdbc.queryForObject(
                        "SELECT COUNT(*) FROM CC_PURCHASE_INTENT i WHERE status='PENDING'" + filter
                        + " AND NOT EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=?"
                        + " AND m.kind='CONTACT' AND m.target_id=i.id AND m.business_revision=i.revision)",
                        Long.class, reminderArgs.toArray()));
                data.put("contactInProgress", jdbc.queryForObject(
                        "SELECT COUNT(*) FROM CC_PURCHASE_INTENT WHERE status='CONTACTED'" + filter,
                        Long.class, args.toArray()));
                data.put("contactConfirmed", jdbc.queryForObject(
                        "SELECT COUNT(*) FROM CC_PURCHASE_INTENT WHERE status='CONFIRMED'" + filter,
                        Long.class, args.toArray()));
            }
        }
        for (var task : MerchantTodo.values()) {
            countTodo(data, task.summaryKey(), task);
        }
        count(
                data,
                "customReview",
                "custom:request:list",
                "custom:request:review",
                "r.scope_org_no",
                "CC_CUSTOM_REQUEST r WHERE r.status='SUBMITTED'");
        count(
                data,
                "customQuote",
                "custom:request:list",
                "custom:request:quote",
                "r.scope_org_no",
                "CC_CUSTOM_REQUEST r WHERE r.status IN ('SUBMITTED','DECLINED')");
        count(
                data,
                "careReview",
                "mall:care:list",
                "mall:care:process",
                "a.scope_org_no",
                "CC_AFTER_CARE a WHERE a.status IN ('NEW','IN_TRANSIT','INSPECTED')");
        count(
                data,
                "careShipping",
                "mall:care:list",
                "mall:care:ship",
                "a.scope_org_no",
                "CC_AFTER_CARE a WHERE a.status='RETURN_READY'");
        shortcut(data, "feedback", "mall:feedback:list", true);
        count(
                data,
                "communityReview",
                "community:post:list",
                "community:post:moderate",
                "p.scope_org_no",
                "CC_COMMUNITY_POST p WHERE p.status='PENDING'");
        count(
                data,
                "stockOut",
                "custom:stock:list",
                "custom:stock:update",
                "m.scope_org_no",
                "CC_MATERIAL m WHERE m.enabled=1 AND m.stock<=m.warn_at");
        if (hasCounts(data, "customReview", "customQuote")) {
            count(data, "customOverlap", "custom:request:list", "custom:request:review",
                    "r.scope_org_no", "CC_CUSTOM_REQUEST r WHERE r.status='SUBMITTED'",
                    "custom:request:quote");
        }
        if (hasCounts(data, "refundRetry", "refundAttention")) {
            countTodo(data, "refundOverlap", MerchantTodo.REFUND_RETRY, MerchantTodo.REFUND_ATTENTION);
        }
        if (hasCounts(data, "supportPending", "refundReview")) {
            countTodo(data, "supportReviewOverlap", MerchantTodo.REFUND_SUPPORT, MerchantTodo.REFUND_REVIEW);
        }
        if (hasCounts(data, "supportPending", "refundExecute")) {
            countTodo(data, "supportExecuteOverlap", MerchantTodo.REFUND_SUPPORT, MerchantTodo.REFUND_EXECUTE);
        }
        return RestResponse.ok(data);
    }

    /** 正常统计和交集扣重仅计当前员工未忽略, 且同时有权限处理的事项. */
    private void countTodo(Map<String, Object> result, String key, MerchantTodo first, MerchantTodo... overlap) {
        var tasks = new ArrayList<MerchantTodo>();
        tasks.add(first);
        tasks.addAll(java.util.List.of(overlap));
        var scope = authority.scope(first.listPermission());
        var args = new ArrayList<Object>();
        var query = new StringBuilder("SELECT COUNT(*) FROM ").append(first.from()).append(" WHERE 1=1");
        var subject = SecurityUtils.getSubject();
        String staff = ShiroUtils.getUserEntity().getUserId();
        for (var task : tasks) {
            var permissions = task.permissions();
            if (!subject.isPermittedAll(permissions)) return;
            for (var permission : permissions) {
                scope = scope.intersect(authority.scope(permission));
            }
            query.append(" AND (").append(task.condition()).append(") AND NOT ").append(task.ignoredBy("?"));
            args.add(staff);
        }
        if (!scope.emergency() && scope.organizations().isEmpty()) return;
        query.append(scope.andWhere(first.organization(), args));
        Long total = jdbc.queryForObject(query.toString(), Long.class, args.toArray());
        result.put(key, total == null ? 0L : total);
    }

    /** 两类待办都存在时才查询它们的交集. */
    private boolean hasCounts(Map<String, Object> summary, String first, String second) {
        return ((Number) summary.getOrDefault(first, 0)).longValue() > 0
                && ((Number) summary.getOrDefault(second, 0)).longValue() > 0;
    }

    /** 只有可进入的页面才提供工作台快捷入口. */
    private void shortcut(
            Map<String, Object> result, String key, String permission, boolean scoped) {
        if (SecurityUtils.getSubject().isPermitted(permission)
                && (!scoped
                        || authority.emergency()
                        || !authority.scope(permission).organizations().isEmpty())) {
            result.put(key, true);
        }
    }

    /** 只统计同时可浏览及可办理的业务记录, 对未知范围不执行SQL. */
    private void count(
            Map<String, Object> result,
            String key,
            String permission,
            String action,
            String organization,
            String query,
            String... extraPermissions) {
        var subject = SecurityUtils.getSubject();
        if (!subject.isPermittedAll(permission, action)
                || (extraPermissions.length > 0 && !subject.isPermittedAll(extraPermissions))) {
            return;
        }
        var scope = authority.scope(permission).intersect(authority.scope(action));
        for (String extra : extraPermissions) {
            scope = scope.intersect(authority.scope(extra));
        }
        if (!scope.emergency() && scope.organizations().isEmpty()) {
            return;
        }
        var arguments = new ArrayList<Object>();
        String filter = scope.andWhere(organization, arguments);
        String criteria = switch (key) {
            case "customReview" -> "reminder.kind='CUSTOM_REVIEW' AND reminder.target_id=r.id AND reminder.business_revision=r.revision";
            case "customQuote" -> "reminder.kind='CUSTOM' AND reminder.target_id=r.id AND reminder.business_revision=r.revision";
            case "customOverlap" -> "reminder.kind IN ('CUSTOM','CUSTOM_REVIEW') AND reminder.target_id=r.id AND reminder.business_revision=r.revision";
            case "communityReview" -> "reminder.kind='COMMUNITY' AND reminder.target_id=p.id AND reminder.business_revision=p.version";
            case "careReview" -> "reminder.kind='CARE_PROCESS' AND reminder.target_id=a.id AND reminder.business_revision=a.revision";
            case "careShipping" -> "reminder.kind='CARE_DISPATCH' AND reminder.target_id=a.id AND reminder.business_revision=a.revision";
            case "stockOut" -> "reminder.kind='STOCK' AND reminder.target_id=m.id AND reminder.business_revision=m.revision";
            default -> "";
        };
        if (!criteria.isEmpty()) {
            filter += " AND NOT EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE reminder WHERE reminder.staff_id=? AND "
                    + criteria + ")";
            arguments.add(ShiroUtils.getUserEntity().getUserId());
        }
        Long count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM " + query + filter, Long.class, arguments.toArray());
        result.put(key, count == null ? 0L : count);
    }
}
