package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.common.utils.ShiroUtils;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.PurchaseIntentService;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 订单工作区内处理购买需求, 按岗位区分读取与记录联系结果. */
@RestController
@RequestMapping("/mall/purchase-intent")
@RequiredArgsConstructor
public class MallPurchaseIntentController {
    private final PurchaseIntentService intents;
    private final StaffAuthority authority;

    /** 订单列表岗位可查看待联系队列. */
    @GetMapping
    @RequiresPermissions("mall:order:list")
    public RestResponse<?> list(@RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean pending,
            @RequestParam(defaultValue = "ALL") String reminders,
            @RequestParam(required = false) String reminderIds,
            @RequestParam(defaultValue = "1") int page) {
        var scope = authority.scope("mall:order:list");
        var contacts = scope.intersect(authority.scope("mall:order:info")).intersect(authority.scope("mall:order:save"));
        return RestResponse.ok(intents.list(null, scope, status, page, ShiroUtils.getUserEntity().getUserId(),
                contacts, pending && "PENDING".equals(status) ? "PENDING" : reminders,
                com.platform.modules.mall.service.StaffReminders.ids(reminderIds)));
    }

    /** 具备订单详情授权的岗位可访问顾客主动提供的联系信息. */
    @GetMapping("/{id}")
    @RequiresPermissions({"mall:order:list", "mall:order:info"})
    public RestResponse<?> detail(@PathVariable long id) {
        return RestResponse.ok(intents.detail(id, null,
                authority.scope("mall:order:list").intersect(authority.scope("mall:order:info"))));
    }

    /** 处理需求需要订单录入权限和详情范围, 审计只记录状态. */
    @PostMapping("/{id}")
    @RequiresPermissions({"mall:order:list", "mall:order:info", "mall:order:save"})
    public RestResponse<?> change(@PathVariable long id, @RequestBody PurchaseIntentService.Action action) {
        var scope = authority.scope("mall:order:list").intersect(authority.scope("mall:order:info"))
                .intersect(authority.scope("mall:order:save"));
        intents.change(id, null, scope, action);
        authority.audit("处理购买需求", "订单", Long.toString(id), switch (action.status()) {
            case "CONTACTED" -> "已联系";
            case "CONFIRMED" -> "商家已确认";
            default -> "已取消";
        });
        return RestResponse.ok();
    }
}
