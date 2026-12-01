package com.platform.modules.community.controller;

import com.platform.common.utils.RestResponse;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.community.InspirationService;
import com.platform.modules.sys.service.BusinessOrganization;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.Logical;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 灵感作品运营与经营统计, 使用实际授权的工作室范围. */
@RestController
@RequestMapping("/community/inspiration")
@RequiredArgsConstructor
public class InspirationController {
    private static final String LIST = "community:inspiration:list";
    private static final String CURATE = "community:inspiration:curate";
    private static final String PUBLISH = "community:inspiration:publish";

    private final InspirationService inspiration;
    private final StaffAuthority authority;
    private final BusinessOrganization shop;

    /** 工作室可读作品和实际转化分页. */
    @GetMapping
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> list(
            @RequestParam(required = false) String filter,
            @RequestParam(defaultValue = "1") int page) {
        return RestResponse.ok(inspiration.list(authority.scope(LIST), page, filter));
    }

    /** 只读取可关联的在售商品基本信息. */
    @GetMapping("/goods")
    @RequiresPermissions(
            value = {CURATE, PUBLISH},
            logical = Logical.OR)
    public RestResponse<List<Map<String, Object>>> goods(
            @RequestParam(required = false) String query,
            @RequestParam(defaultValue = "false") boolean official) {
        return RestResponse.ok(
                inspiration.goods(authority.scope(official ? PUBLISH : CURATE), query));
    }

    /** 新建带实际照片的官方灵感. */
    @PostMapping("/official")
    @RequiresPermissions(PUBLISH)
    @Transactional
    public RestResponse<Long> publish(@RequestBody InspirationService.Official body) {
        long id = inspiration.official(body, shop.defaultOrganization(), authority.scope(PUBLISH));
        authority.audit("发布官方灵感", Long.toString(id), "发布实拍作品");
        return RestResponse.ok(id);
    }

    /** 运营可对已公开的作品设置推荐及同款. */
    @PostMapping("/{id}")
    @RequiresPermissions(CURATE)
    @Transactional
    public RestResponse<Void> feature(
            @PathVariable long id, @RequestBody InspirationService.Feature body) {
        inspiration.feature(id, body, authority.scope(CURATE));
        authority.audit("维护灵感推荐", Long.toString(id), "更新推荐与商品关联");
        return RestResponse.ok();
    }
}
