package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.MerchantCustomers;
import com.platform.modules.mall.service.MerchantInsights;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.UnauthorizedException;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** 商家客户档案和经营指标始终使用动作对应的服务端授权范围. */
@RestController
@RequestMapping("/mall")
@RequiredArgsConstructor
public class MerchantCustomerController {
    private static final String LIST = "mall:customer:list";
    private static final String DETAIL = "mall:customer:info";
    private static final String UPDATE = "mall:customer:update";
    private static final String TIERS = "mall:customer-tier:list";
    private static final String SAVE_TIER = "mall:customer-tier:save";
    private static final String METRICS = "mall:dashboard:metrics";
    private static final String MEMBER_COUPON = "mall:customer:coupon:issue";

    private final StaffAuthority authority;
    private final MerchantCustomers customers;
    private final MerchantInsights insights;

    /** 按姓名和已分配会员等级筛选当前工作室客户. */
    @GetMapping("/customers")
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Long tier) {
        return RestResponse.ok(customers.list(page, size, search, tier, authority.scope(LIST)));
    }

    /** 客户页明细保留查询权限交集, 拥有客户详情不意味着可见资金或订单信息. */
    @GetMapping("/customers/{id}")
    @RequiresPermissions(DETAIL)
    public RestResponse<Map<String, Object>> detail(
            @PathVariable long id, @RequestParam String org) {
        var scope = authority.scope(DETAIL);
        if (!scope.permits(org)) {
            throw new UnauthorizedException("客户不在当前工作室范围内");
        }
        return RestResponse.ok(
                customers.detail(
                        id,
                        org,
                        scope,
                        scope.intersect(authority.scope("mall:order:list")),
                        scope.intersect(authority.scope("mall:refund:list")),
                        scope.intersect(authority.scope("custom:request:list")),
                        scope.intersect(authority.scope("mall:care:list"))));
    }

    /** 员工可独立更新标签、备注和会员等级, 原有版本变化时重新读取. */
    @PostMapping("/customers/{id}")
    @RequiresPermissions(UPDATE)
    @Transactional
    public RestResponse<Void> update(
            @PathVariable long id, @RequestBody MerchantCustomers.ProfileForm form) {
        var scope = authority.scope(UPDATE);
        if (!scope.permits(form.organization())) {
            throw new UnauthorizedException("客户不在当前工作室范围内");
        }
        customers.update(id, form, scope);
        authority.audit("编辑客户档案", Long.toString(id), "更新客户标签、备注或等级");
        return RestResponse.ok();
    }

    /** 有客户修改权时只获取可分配等级, 不混入管理停用状态. */
    @GetMapping("/customers/available-tiers")
    @RequiresPermissions(UPDATE)
    public RestResponse<List<Map<String, Object>>> availableTiers() {
        return RestResponse.ok(customers.tiers(authority.scope(UPDATE), true));
    }

    /** 为有权发券的员工展示当前会员可使用的现有优惠券. */
    @GetMapping("/customers/{id}/coupon-choices")
    @RequiresPermissions(MEMBER_COUPON)
    public RestResponse<List<Map<String, Object>>> couponChoices(
            @PathVariable long id, @RequestParam String org) {
        return RestResponse.ok(customers.couponChoices(id, org, authority.scope(MEMBER_COUPON)));
    }

    /** 指定发券对象和已存在的优惠活动. */
    public record CouponForm(String organization, int couponId) {}

    /** 手动发放一次会员券并登记实际结果, 不按等级给历史客户自动发券. */
    @PostMapping("/customers/{id}/coupon")
    @RequiresPermissions(MEMBER_COUPON)
    @Transactional
    public RestResponse<Void> issueCoupon(@PathVariable long id, @RequestBody CouponForm form) {
        customers.issueCoupon(
                id, form.organization(), form.couponId(), authority.scope(MEMBER_COUPON));
        authority.audit("发放会员优惠券", Long.toString(id), "已发放优惠券编号 " + form.couponId());
        return RestResponse.ok();
    }

    /** 列出已配置等级, 只读账号可查看本工作室的权益说明. */
    @GetMapping("/customer-tiers")
    @RequiresPermissions(TIERS)
    public RestResponse<List<Map<String, Object>>> tiers() {
        return RestResponse.ok(customers.tiers(authority.scope(TIERS), false));
    }

    /** 新建等级的机构取服务端已授权工作室, 修改按记录归属校验. */
    @PostMapping("/customer-tiers")
    @RequiresPermissions(SAVE_TIER)
    @Transactional
    public RestResponse<Void> saveTier(@RequestBody MerchantCustomers.TierForm input) {
        var form =
                input.id() == null
                        ? new MerchantCustomers.TierForm(
                                null,
                                authority.organizationForCreation(SAVE_TIER, null),
                                input.name(),
                                input.benefits(),
                                input.enabled(),
                                null)
                        : input;
        customers.saveTier(form, authority.scope(SAVE_TIER));
        authority.audit("维护会员等级", form.id() == null ? "新建" : form.id().toString(), "保存等级配置");
        return RestResponse.ok();
    }

    /** 返回日期范围内的实际经营数据, 权限独立于发货和退款操作. */
    @GetMapping("/dashboard/metrics")
    @RequiresPermissions(METRICS)
    public RestResponse<Map<String, Object>> metrics(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(defaultValue = "false") boolean yesterday,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate through) {
        var scope = authority.scope(METRICS);
        if (scope.organizations().isEmpty()) {
            throw new UnauthorizedException("当前账号没有可统计的工作室");
        }
        return RestResponse.ok(insights.read(days, yesterday, from, through, scope));
    }
}
