package com.platform.modules.custom.controller;

import com.platform.common.utils.RestResponse;
import com.platform.common.utils.ShiroUtils;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.custom.service.FormalCustomization;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 已提交定制申请的商家工作台, 每个动作使用独立权限范围. */
@RestController
@RequestMapping("/custom/request")
@RequiredArgsConstructor
public class CustomRequestController {
    private static final String LIST = "custom:request:list";
    private static final String REVIEW = "custom:request:review";
    private static final String QUOTE = "custom:request:quote";

    private final StaffAuthority authority;
    private final FormalCustomization requests;

    /** 列出当前工作室可见的申请, 支持按状态处理队列. */
    @GetMapping
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> list(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean pending,
            @RequestParam(defaultValue = "ALL") String reminders,
            @RequestParam(required = false) String reminderIds,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        var read = authority.scope(LIST);
        var review = read.intersect(authority.scope(REVIEW));
        var quote = read.intersect(authority.scope(QUOTE));
        return RestResponse.ok(requests.queue(read, status, page, size, ShiroUtils.getUserEntity().getUserId(),
                pending ? "PENDING" : reminders, review, quote,
                com.platform.modules.mall.service.StaffReminders.ids(reminderIds)));
    }

    /** 忽略和恢复按申请及看到的修订号提交. */
    public record ReminderChange(Map<Long, Integer> targets, boolean ignore) {}

    /** 修改本人待办, 不修改顾客申请、工艺意见或报价. */
    @PostMapping("/reminders")
    @RequiresPermissions(LIST)
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public RestResponse<Map<String, Integer>> reminders(@RequestBody ReminderChange form) {
        if (form == null || form.targets() == null || form.targets().isEmpty() || form.targets().size() > 30
                || form.targets().entrySet().stream().anyMatch(entry -> entry.getKey() == null
                        || entry.getKey() <= 0 || entry.getValue() == null || entry.getValue() <= 0)) {
            throw new IllegalArgumentException("请选择当前列表中的申请");
        }
        var read = authority.scope(LIST);
        return RestResponse.ok(Map.of("updated", requests.changeReminders(ShiroUtils.getUserEntity().getUserId(),
                read.intersect(authority.scope(REVIEW)), read.intersect(authority.scope(QUOTE)), form.targets(), form.ignore())));
    }

    /** 读取顾客明确提交的设计和正式报价修订. */
    @GetMapping("/{id}")
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> detail(@PathVariable long id) {
        var intentScope = authority.scope("mall:order:list").intersect(authority.scope("mall:order:info"));
        return RestResponse.ok(requests.staffDetail(id, authority.scope(LIST), authority.scope(REVIEW), intentScope));
    }

    /** 仅处理人员可以主动查看已授权号码, 审计不保存号码. */
    @GetMapping("/{id}/contact")
    @RequiresPermissions(REVIEW)
    public RestResponse<Map<String, String>> contact(@PathVariable long id) {
        String phone = requests.staffContact(id, authority.scope(REVIEW));
        authority.audit("查看定制联系号码", Long.toString(id), "查看当前定制申请已授权号码");
        return RestResponse.ok(Map.of("phone", phone));
    }

    /** 建议修改时提交当前申请版本, 避免其他操作覆盖. */
    public record Advice(int revision, String note) {}

    /** 将具体的制作修改建议返回顾客. */
    @PostMapping("/{id}/advice")
    @RequiresPermissions(REVIEW)
    @Transactional
    public RestResponse<Void> advise(@PathVariable long id, @RequestBody Advice body) {
        requests.advise(id, body.revision(), body.note(), authority.scope(REVIEW));
        authority.audit("提出定制修改建议", Long.toString(id), "已向顾客提交修改建议");
        return RestResponse.ok();
    }

    /** 复核制作可行性并发布具有效期的正式报价. */
    @PostMapping("/{id}/quote")
    @RequiresPermissions(QUOTE)
    @Transactional
    public RestResponse<Integer> publish(
            @PathVariable long id, @RequestBody FormalCustomization.QuoteForm body) {
        int version = requests.publish(id, body, authority.scope(QUOTE));
        authority.audit("发布定制报价", Long.toString(id), "正式报价第 " + version + " 版");
        return RestResponse.ok(version);
    }
}
