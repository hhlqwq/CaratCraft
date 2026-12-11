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
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        var read = authority.scope(LIST);
        var review = authority.scope(REVIEW);
        String staff = null;
        if (pending && ("SUBMITTED".equals(status) || "TO_QUOTE".equals(status))) {
            read = read.intersect("TO_QUOTE".equals(status) ? authority.scope(QUOTE) : review);
            staff = ShiroUtils.getUserEntity().getUserId();
        }
        return RestResponse.ok(requests.queue(read, status, page, size, staff, review));
    }

    /** 读取顾客明确提交的设计和正式报价修订. */
    @GetMapping("/{id}")
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> detail(@PathVariable long id) {
        return RestResponse.ok(requests.staffDetail(id, authority.scope(LIST), authority.scope(REVIEW)));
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
