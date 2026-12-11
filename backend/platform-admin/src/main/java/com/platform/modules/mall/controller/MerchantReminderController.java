package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.common.utils.ShiroUtils;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.MerchantTodo;
import com.platform.modules.sys.service.OrgActionScope;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** 每位员工可忽略已有权限的单一业务修订, 业务处理仍由原接口负责. */
@RestController
@RequestMapping("/mall/dashboard/reminders")
public class MerchantReminderController {
    /** 只忽略浏览时所见的业务修订. */
    public record Target(long id, long revision) {}

    /** 对明确选中的提醒实施同一操作. */
    public record Change(List<Target> targets, boolean ignore) {}

    private static final Map<String, Task> EXISTING = Map.of(
            "CUSTOM", Task.original("CC_CUSTOM_REQUEST", "revision", "t.status IN ('SUBMITTED','DECLINED')",
                    "custom:request:list", "custom:request:quote"),
            "CUSTOM_REVIEW", Task.original("CC_CUSTOM_REQUEST", "revision", "t.status='SUBMITTED'",
                    "custom:request:list", "custom:request:review"),
            "COMMUNITY", Task.original("CC_COMMUNITY_POST", "version", "t.status='PENDING'",
                    "community:post:list", "community:post:moderate"),
            "CONTACT", Task.original("CC_PURCHASE_INTENT", "revision", "t.status='PENDING'",
                    "mall:order:list", "mall:order:info", "mall:order:save"),
            "CARE_PROCESS", Task.original("CC_AFTER_CARE", "revision", "t.status IN ('NEW','IN_TRANSIT','INSPECTED')",
                    "mall:care:list", "mall:care:process"),
            "CARE_DISPATCH", Task.original("CC_AFTER_CARE", "revision", "t.status='RETURN_READY'",
                    "mall:care:list", "mall:care:ship"),
            "STOCK", Task.original("CC_MATERIAL", "revision", "t.enabled=1 AND t.stock<=t.warn_at",
                    "custom:stock:list", "custom:stock:update"));

    /** 整理受控查询定义, 不接受客户端 SQL 或归属字段. */
    private record Task(String from, String id, String organization, String revision, String label,
            String condition, String... permissions) {
        /** 原有提醒沿用表的持久修订号及工作室字段. */
        static Task original(String table, String revision, String condition, String... permissions) {
            return new Task(table + " t", "t.id", "t.scope_org_no", "t." + revision, "NULL", condition, permissions);
        }
    }

    /** 只从既有类型或共用待办清单取得 SQL 和权限. */
    private static Task task(String kind) {
        Task existing = EXISTING.get(kind);
        if (existing != null) return existing;
        try {
            MerchantTodo task = MerchantTodo.valueOf(kind);
            return new Task(task.from(), task.id(), task.organization(), task.revision(), task.label(),
                    task.condition(), task.permissions());
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("请选择有效的待办类型");
        }
    }

    private final JdbcTemplate jdbc;
    private final StaffAuthority authority;

    /** 沿用岗位和工作室范围. */
    public MerchantReminderController(JdbcTemplate jdbc, StaffAuthority authority) {
        this.jdbc = jdbc;
        this.authority = authority;
    }

    /** 按当前业务版本展示需要提醒或已忽略记录. */
    @GetMapping
    public RestResponse<?> list(@RequestParam String kind, @RequestParam(defaultValue = "false") boolean ignored,
            @RequestParam(defaultValue = "1") int page) {
        Task task = task(kind);
        var scope = access(task);
        var args = new ArrayList<Object>();
        args.add(ShiroUtils.getUserEntity().getUserId());
        args.add(kind);
        String filter = scope.andWhere(task.organization(), args);
        int offset = Math.multiplyExact(Math.max(0, Math.min(10000, page) - 1), 30);
        args.add(offset);
        String match = "EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=? AND m.kind=?"
                + " AND m.target_id=" + task.id() + " AND m.business_revision=" + task.revision() + ")";
        // 修订可大于 JavaScript 的安全整数范围, 以十进制字符串往返.
        return RestResponse.ok(jdbc.queryForList(
                "SELECT " + task.id() + " AS id,CAST(" + task.revision() + " AS CHAR) AS revision,"
                        + task.label() + " AS label FROM " + task.from()
                        + " WHERE " + (ignored ? "" : "NOT ") + match + " AND (" + task.condition() + ")"
                        + filter + " ORDER BY " + task.id() + " DESC LIMIT 30 OFFSET ?", args.toArray()));
    }

    /** 一次操作只修改此员工的提醒行, 重试不会创建重复记录. */
    @PostMapping
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RestResponse<?> change(@RequestParam String kind, @RequestBody Change form) {
        Task task = task(kind);
        var scope = access(task);
        if (form == null || form.targets() == null || form.targets().isEmpty() || form.targets().size() > 30
                || form.targets().stream().anyMatch(target -> target == null || target.id() < 1 || target.revision() < 1)) {
            throw new IllegalArgumentException("请选择 1 至 30 条提醒");
        }
        String staff = ShiroUtils.getUserEntity().getUserId();
        int changed = 0;
        for (Target target : form.targets().stream().distinct().sorted(java.util.Comparator.comparingLong(Target::id)).toList()) {
            long id = target.id();
            var args = new ArrayList<Object>();
            args.add(id);
            String condition = scope.andWhere(task.organization(), args);
            String source = " FROM " + task.from() + " WHERE " + task.id() + "=? AND ("
                    + task.condition() + ")" + condition;
            // 先锁住当前业务行, 再读取关联日志及退款状态形成的最新修订.
            if (jdbc.queryForList("SELECT " + task.id() + source + " FOR UPDATE",
                    Long.class, args.toArray()).isEmpty()) continue;
            Long revision = jdbc.queryForList("SELECT " + task.revision() + source,
                    Long.class, args.toArray()).stream().findFirst().orElse(null);
            if (revision == null || revision.longValue() != target.revision()) continue;
            if (form.ignore()) {
                jdbc.update("""
                        INSERT INTO CC_STAFF_REMINDER_IGNORE(staff_id,kind,target_id,business_revision) VALUES(?,?,?,?)
                        ON DUPLICATE KEY UPDATE business_revision=?
                        """, staff, kind, id, revision, revision);
            } else {
                jdbc.update("DELETE FROM CC_STAFF_REMINDER_IGNORE WHERE staff_id=? AND kind=? AND target_id=? AND business_revision=?",
                        staff, kind, id, revision);
            }
            changed++;
        }
        return RestResponse.ok(Map.of("updated", changed));
    }

    /** 商家权限和工作室范围同时满足才可读取或变更提醒. */
    private OrgActionScope access(Task task) {
        if (!SecurityUtils.getSubject().isPermittedAll(task.permissions)) {
            throw new UnauthorizedException("没有该业务的待办权限");
        }
        var scope = authority.scope(task.permissions[0]);
        for (int index = 1; index < task.permissions.length; index++) {
            scope = scope.intersect(authority.scope(task.permissions[index]));
        }
        return scope;
    }
}
