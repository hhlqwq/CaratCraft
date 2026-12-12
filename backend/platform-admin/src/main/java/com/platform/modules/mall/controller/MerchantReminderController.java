package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.common.utils.ShiroUtils;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.StaffReminders;
import com.platform.modules.mall.service.StaffReminders.Access;
import com.platform.modules.mall.service.StaffReminders.Selection;
import com.platform.modules.mall.service.StaffReminders.Target;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.SecurityUtils;
import org.apache.shiro.authz.UnauthorizedException;
import org.springframework.web.bind.annotation.*;

/** 提醒只使用登录员工和其岗位授权工作室. */
@RestController
@RequestMapping("/mall/dashboard/reminders")
@RequiredArgsConstructor
public class MerchantReminderController {
    private final StaffReminders reminders;
    private final StaffAuthority authority;

    /** 单阶段兼容请求. */
    public record Change(List<Target> targets, boolean ignore) {}
    /** 全部操作与所选操作明确区分. */
    public record QueueChange(boolean ignore, boolean all, List<Selection> targets) {}

    /** 读取业务列表的提醒状态或按提醒分页, 业务详情由原业务接口加载. */
    @GetMapping("/queue/{group}")
    public RestResponse<StaffReminders.Queue> queue(@PathVariable String group, @RequestParam String mode,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String ids) {
        return RestResponse.ok(reminders.queue(groupAccess(group), staff(), mode, page, size, StaffReminders.ids(ids)));
    }

    /** 变更本人指定业务的提醒, 忽略已修订或已离开岗位范围的记录. */
    @PostMapping("/queue/{group}")
    public RestResponse<?> changeQueue(@PathVariable String group, @RequestBody QueueChange body) {
        if (body == null || body.targets() == null || body.all() != body.targets().isEmpty()
                || body.targets().size() > 400 || body.targets().stream().anyMatch(item -> item == null
                        || item.kind() == null || item.id() < 1 || item.revision() < 1)) {
            throw new IllegalArgumentException("请选择当前业务的提醒");
        }
        return RestResponse.ok(Map.of("updated", reminders.changeQueue(groupAccess(group), staff(),
                body.ignore(), body.targets())));
    }

    /** 读取旧入口当前阶段的记录. */
    @GetMapping
    public RestResponse<?> list(@RequestParam String kind, @RequestParam(defaultValue = "false") boolean ignored,
            @RequestParam(defaultValue = "1") int page) {
        return RestResponse.ok(reminders.single(require(kind), staff(), ignored, page));
    }

    /** 旧入口使用相同的授权与修订判断. */
    @PostMapping
    public RestResponse<?> change(@RequestParam String kind, @RequestBody Change form) {
        if (form == null || form.targets() == null || form.targets().isEmpty() || form.targets().size() > 30
                || form.targets().stream().anyMatch(target -> target == null || target.id() < 1 || target.revision() < 1)) {
            throw new IllegalArgumentException("请选择 1 至 30 条提醒");
        }
        Access access = require(kind);
        return RestResponse.ok(Map.of("updated", reminders.changeTargets(kind, access.scope(), staff(),
                form.ignore(), form.targets())));
    }

    /** 每个阶段同时需要查看权限、处理权限以及它们的工作室交集. */
    private Access permitted(String kind) {
        String[] permissions = StaffReminders.task(kind).permissions();
        if (!SecurityUtils.getSubject().isPermittedAll(permissions)) return null;
        var scope = authority.scope(permissions[0]);
        for (String permission : Arrays.copyOfRange(permissions, 1, permissions.length)) {
            scope = scope.intersect(authority.scope(permission));
        }
        return new Access(kind, scope);
    }

    /** 队列仅包含员工有权处理的阶段. */
    private List<Access> groupAccess(String group) {
        var result = StaffReminders.kinds(group).stream().map(this::permitted).filter(java.util.Objects::nonNull).toList();
        if (result.isEmpty()) throw new UnauthorizedException("没有该业务的待办权限");
        return result;
    }

    /** 旧入口无权时明确拒绝. */
    private Access require(String kind) {
        Access result = permitted(kind);
        if (result == null) throw new UnauthorizedException("没有该业务的待办权限");
        return result;
    }

    /** 员工标识只能从会话读取. */
    private String staff() {
        return ShiroUtils.getUserEntity().getUserId();
    }
}
