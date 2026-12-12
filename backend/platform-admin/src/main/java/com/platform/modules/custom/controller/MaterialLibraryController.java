package com.platform.modules.custom.controller;

import com.platform.common.utils.RestResponse;
import com.platform.common.utils.ShiroUtils;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.custom.service.MaterialLibrary;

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

/** 独立材料目录沿用现有材料配置和库存动作授权. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/custom/materials")
public class MaterialLibraryController {
    private static final String READ = "custom:stock:list";
    private static final String STOCK = "custom:stock:update";
    private static final String EDIT = "custom:config:update";

    private final StaffAuthority authority;
    private final MaterialLibrary materials;

    /** 分页读取材料, 缺货待办与库存维护范围取交集. */
    @GetMapping
    @RequiresPermissions(READ)
    public RestResponse<Object> list(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "false") boolean low,
            @RequestParam(required = false) Long materialId,
            @RequestParam(defaultValue = "false") boolean pendingOnly,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) String reminderIds,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        var scope = authority.scope(READ);
        if (low) scope = scope.intersect(authority.scope(STOCK));
        return RestResponse.ok(materials.list(scope, type, search, low, page, size, materialId,
                pendingOnly ? ShiroUtils.getUserEntity().getUserId() : null, enabled, com.platform.modules.mall.service.StaffReminders.ids(reminderIds)));
    }

    /** 新增材料由服务端指定工作室、生成编号并记录审计. */
    @PostMapping
    @RequiresPermissions(EDIT)
    @Transactional
    public RestResponse<Long> create(@RequestBody MaterialLibrary.Form form) {
        long id = materials.create(form, authority.scope(EDIT));
        authority.audit("新增独立材料", Long.toString(id), "已生成材料编号");
        return RestResponse.ok(id);
    }

    /** 编辑材料资料时保持原有库存及计量单位. */
    @PostMapping("/{id}")
    @RequiresPermissions(EDIT)
    @Transactional
    public RestResponse<Void> edit(@PathVariable long id, @RequestBody MaterialLibrary.Form form) {
        materials.edit(id, form, authority.scope(EDIT));
        authority.audit("编辑独立材料", Long.toString(id), "已核对材料范围及版本");
        return RestResponse.ok();
    }

    /** 批量更新状态时同时校验材料查看和配置权限, 保留审计. */
    @PostMapping("/status")
    @RequiresPermissions({READ, EDIT})
    @Transactional
    public RestResponse<Integer> status(@RequestBody MaterialLibrary.StatusBatch input) {
        int updated = materials.changeStatus(input, authority.scope(READ).intersect(authority.scope(EDIT)));
        authority.audit(input.enabled() ? "批量启用材料" : "批量停用材料",
                "材料库", "修改 " + updated + " 项，已复核材料归属及修订");
        return RestResponse.ok(updated);
    }

    /** 库存变动与原有日志流水同事务写入. */
    @PostMapping("/{id}/stock")
    @RequiresPermissions(STOCK)
    @Transactional
    public RestResponse<Void> adjust(
            @PathVariable long id, @RequestBody MaterialLibrary.Adjustment form) {
        materials.adjust(
                id, form, authority.scope(STOCK), ShiroUtils.getUserEntity().getUserName());
        authority.audit("调整独立材料库存", Long.toString(id), "已记录库存流水");
        return RestResponse.ok();
    }

    /** 检查当前材料归属后读取该材料最近流水. */
    @GetMapping("/{id}/history")
    @RequiresPermissions(READ)
    public RestResponse<Object> history(@PathVariable long id) {
        return RestResponse.ok(materials.history(id, authority.scope(READ)));
    }
}
