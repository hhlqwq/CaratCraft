package com.platform.modules.custom.controller;

import com.platform.common.utils.RestResponse;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.custom.service.MaterialLibrary;
import com.platform.modules.custom.service.NecklaceTemplates;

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

/** 商家用可视化材料选择器管理本工作室的搭配模板. */
@RestController
@RequestMapping("/custom/templates")
@RequiredArgsConstructor
public class NecklaceTemplateController {
    private static final String LIST = "custom:config:list";
    private static final String EDIT = "custom:config:update";
    private final StaffAuthority authority;
    private final NecklaceTemplates templates;
    private final MaterialLibrary materials;

    /** 读取有权操作的模板和已保存工艺. */
    @GetMapping
    @RequiresPermissions(LIST)
    public RestResponse<Object> list() {
        return RestResponse.ok(templates.list(authority.scope(LIST)));
    }

    /** 搜索模板可选的同工作室材料, 操作员必须拥有模板编辑授权. */
    @GetMapping("/materials")
    @RequiresPermissions(EDIT)
    public RestResponse<Object> choices(@RequestParam(required = false) String search) {
        return RestResponse.ok(materials.list(authority.scope(EDIT), null, search, false, 1, 40));
    }

    /** 创建实际使用的可编辑搭配模板. */
    @PostMapping
    @RequiresPermissions(EDIT)
    @Transactional
    public RestResponse<Integer> create(@RequestBody NecklaceTemplates.Form form) {
        int id = templates.create(form, authority.scope(EDIT));
        authority.audit("新增搭配模板", Integer.toString(id), "已建立定制模板及材料引用");
        return RestResponse.ok(id);
    }

    /** 编辑模板, 当前下单仍由服务端按冻结版本处理. */
    @PostMapping("/{id}")
    @RequiresPermissions(EDIT)
    @Transactional
    public RestResponse<Void> edit(@PathVariable int id, @RequestBody NecklaceTemplates.Form form) {
        templates.edit(id, form, authority.scope(EDIT));
        authority.audit("修改搭配模板", Integer.toString(id), "已核对工作室和可用材料");
        return RestResponse.ok();
    }
}
