package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.common.utils.ShiroUtils;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.sys.service.OrgActionScope;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.springframework.jdbc.core.JdbcTemplate;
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

    private enum Task {
        CUSTOM("CC_CUSTOM_REQUEST", "revision", "status IN ('SUBMITTED','DECLINED')",
                "custom:request:list", "custom:request:quote"),
        COMMUNITY("CC_COMMUNITY_POST", "version", "status='PENDING'",
                "community:post:list", "community:post:moderate"),
        CONTACT("CC_PURCHASE_INTENT", "revision", "status='PENDING'",
                "mall:order:list", "mall:order:info", "mall:order:save"),
        CARE_PROCESS("CC_AFTER_CARE", "revision", "status IN ('NEW','IN_TRANSIT','INSPECTED')",
                "mall:care:list", "mall:care:process"),
        CARE_DISPATCH("CC_AFTER_CARE", "revision", "status='RETURN_READY'",
                "mall:care:list", "mall:care:ship"),
        STOCK("CC_MATERIAL", "revision", "enabled=1 AND t.stock<=t.warn_at",
                "custom:stock:list", "custom:stock:update");

        final String table, revision, state;
        final String[] permissions;

        /** 登记可忽略的真实待办状态和对应处理权限. */
        Task(String table, String revision, String state, String... permissions) {
            this.table = table;
            this.revision = revision;
            this.state = state;
            this.permissions = permissions;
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
        Task task = Task.valueOf(kind);
        var scope = access(task);
        var args = new ArrayList<Object>();
        args.add(ShiroUtils.getUserEntity().getUserId());
        args.add(task.name());
        String filter = scope.andWhere("t.scope_org_no", args);
        int offset = Math.multiplyExact(Math.max(0, Math.min(10000, page) - 1), 30);
        args.add(offset);
        return RestResponse.ok(jdbc.queryForList(
                "SELECT t.id,t." + task.revision + " AS revision FROM " + task.table + " t LEFT JOIN CC_STAFF_REMINDER_IGNORE m"
                + " ON m.staff_id=? AND m.kind=? AND m.target_id=t.id AND m.business_revision=t." + task.revision
                + " WHERE t." + task.state + " AND m.target_id IS " + (ignored ? "NOT " : "") + "NULL"
                + filter + " ORDER BY t.id DESC LIMIT 30 OFFSET ?", args.toArray()));
    }

    /** 一次操作只修改此员工的提醒行, 重试不会创建重复记录. */
    @PostMapping
    @Transactional
    public RestResponse<?> change(@RequestParam String kind, @RequestBody Change form) {
        Task task = Task.valueOf(kind);
        var scope = access(task);
        if (form.targets() == null || form.targets().isEmpty() || form.targets().size() > 30
                || form.targets().stream().anyMatch(target -> target == null || target.id() < 1 || target.revision() < 1)) {
            throw new IllegalArgumentException("请选择 1 至 30 条提醒");
        }
        String staff = ShiroUtils.getUserEntity().getUserId();
        int changed = 0;
        for (Target target : form.targets().stream().distinct().sorted(java.util.Comparator.comparingLong(Target::id)).toList()) {
            long id = target.id();
            var args = new ArrayList<Object>();
            args.add(id);
            String condition = scope.andWhere("t.scope_org_no", args);
            Long revision = jdbc.queryForList("SELECT t." + task.revision + " FROM " + task.table
                    + " t WHERE t.id=? AND t." + task.state + condition + " FOR UPDATE", Long.class, args.toArray())
                    .stream().findFirst().orElse(null);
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
