package com.platform.modules.mall.controller;

import com.platform.common.utils.RestResponse;
import com.platform.common.utils.SafeImageUpload;
import com.platform.common.utils.ShiroUtils;
import com.platform.datascope.StaffAuthority;
import com.platform.modules.mall.service.AfterCareMaterials;
import com.platform.modules.mall.service.AfterCareService;
import com.platform.modules.sys.service.BusinessOrganization;

import lombok.RequiredArgsConstructor;

import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 商家维修、改款及保修策略分别校验动作权限. */
@RestController
@RequestMapping("/mall/care")
@RequiredArgsConstructor
public class MallAfterCareController {
    private static final String LIST = "mall:care:list";
    private static final String PROCESS = "mall:care:process";
    private static final String SHIP = "mall:care:ship";
    private static final String QUOTE = "mall:care:quote";
    private static final String QUALITY = "mall:care:quality";
    private static final String POLICY = "mall:care:policy";

    private final AfterCareService care;
    private final StaffAuthority authority;
    private final BusinessOrganization shop;

    /** 查看当前工作室的维修或改款队列. */
    @GetMapping
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> list(
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String reminderIds,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(required = false) String todo) {
        var scope = authority.scope(LIST);
        if ("process".equals(todo) || "dispatch".equals(todo)) {
            scope = scope.intersect(authority.scope("dispatch".equals(todo) ? SHIP : PROCESS));
        }
        return RestResponse.ok(care.list(scope, null, kind, page, todo,
                com.platform.common.utils.ShiroUtils.getUserEntity().getUserId(), com.platform.modules.mall.service.StaffReminders.ids(reminderIds)));
    }

    /** 读取单据的实际处理、公开报价和支付状态. */
    @GetMapping("/{id}")
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> detail(@PathVariable long id) {
        return RestResponse.ok(care.detail(id, authority.scope(LIST), null));
    }

    /** 人工登记本店或非本店首饰的服务需求. */
    @PostMapping
    @RequiresPermissions(PROCESS)
    @Transactional
    public RestResponse<Long> open(@RequestBody AfterCareService.Intake input) {
        long id = care.openStaff(input, shop.defaultOrganization(), authority.scope(PROCESS));
        authority.audit("登记维修改款", Long.toString(id), "登记售后请求");
        return RestResponse.ok(id);
    }

    /** 记录客服、制作或物流环节, 不允许通过参数确认实付或执行退款. */
    @PostMapping("/{id}/process")
    @RequiresPermissions(PROCESS)
    @Transactional
    public RestResponse<Void> process(
            @PathVariable long id, @RequestBody AfterCareService.Action input) {
        care.staffAction(
                id,
                input,
                authority.scope(PROCESS),
                false,
                ShiroUtils.getUserEntity().getUserName());
        authority.audit("处理维修改款", Long.toString(id), input.step());
        return RestResponse.ok();
    }

    /** 单独授权售后发货及尚未寄出的换货库存回退. */
    @PostMapping("/{id}/dispatch")
    @RequiresPermissions(SHIP)
    @Transactional
    public RestResponse<Void> dispatch(
            @PathVariable long id, @RequestBody AfterCareService.Action input) {
        if ("CANCEL_EXCHANGE".equals(input.step())) {
            care.cancelExchange(id, input, authority.scope(SHIP));
            authority.audit("取消尚未寄出的换货", Long.toString(id), "回补同款换货库存");
        } else {
            care.dispatch(id, input, authority.scope(SHIP));
            authority.audit("登记售后发货", Long.toString(id), "记录实际寄出物流");
        }
        return RestResponse.ok();
    }

    /** 质检结论只能由专门岗位提交. */
    @PostMapping("/{id}/quality")
    @RequiresPermissions(QUALITY)
    @Transactional
    public RestResponse<Void> quality(
            @PathVariable long id, @RequestBody AfterCareService.Action input) {
        care.staffAction(
                id,
                input,
                authority.scope(QUALITY),
                true,
                ShiroUtils.getUserEntity().getUserName());
        authority.audit("验收维修改款", Long.toString(id), input.step());
        return RestResponse.ok();
    }

    /** 报价人仅能搜索该售后单所属工作室的材料. */
    @GetMapping("/{id}/materials")
    @RequiresPermissions(QUOTE)
    public RestResponse<List<AfterCareMaterials.Choice>> materials(
            @PathVariable long id, @RequestParam(defaultValue = "") String search) {
        return RestResponse.ok(care.materialChoices(id, search, authority.scope(QUOTE)));
    }

    /** 正式费用及处理方案送顾客确认. */
    @PostMapping("/{id}/quote")
    @RequiresPermissions(QUOTE)
    @Transactional
    public RestResponse<Void> quote(
            @PathVariable long id, @RequestBody AfterCareService.Offer input) {
        care.quote(id, input, authority.scope(QUOTE));
        authority.audit("发布维修改款报价", Long.toString(id), "已向顾客发布方案");
        return RestResponse.ok();
    }

    /** 将未关联的人工服务登记交给实际顾客. */
    public record CustomerLink(long customerId, int revision) {}

    /** 已绑定的顾客和已存在的原订单禁止替换. */
    @PostMapping("/{id}/customer")
    @RequiresPermissions(PROCESS)
    @Transactional
    public RestResponse<Void> link(@PathVariable long id, @RequestBody CustomerLink body) {
        care.linkCustomer(id, body.customerId(), body.revision(), authority.scope(PROCESS));
        authority.audit("关联维修改款顾客", Long.toString(id), "已校验历史工作室客户");
        return RestResponse.ok();
    }

    /** 可访问服务单时才允许解码原始文件, 下载始终禁止缓存. */
    @GetMapping("/{id}/photo/{image}")
    @RequiresPermissions(LIST)
    public ResponseEntity<byte[]> photo(@PathVariable long id, @PathVariable long image) {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore())
                .body(care.photo(id, image, authority.scope(LIST), null));
    }

    /** 追加员工实拍过程照片, 去除图像元数据. */
    @PostMapping("/{id}/photo")
    @RequiresPermissions(PROCESS)
    public RestResponse<Void> addPhoto(@PathVariable long id, @RequestParam MultipartFile file)
            throws IOException {
        var scope = authority.scope(PROCESS);
        care.detail(id, scope, null);
        care.addPhoto(id, scope, SafeImageUpload.readPng(file));
        return RestResponse.ok();
    }

    /** 管理员或已授权员工可查看当前保修策略. */
    @GetMapping("/policy")
    @RequiresPermissions(POLICY)
    public RestResponse<AfterCareService.Policy> policy() {
        return RestResponse.ok(
                care.readPolicy(shop.defaultOrganization(), authority.scope(POLICY)));
    }

    /** 配置变更记录审计, 不重新判定已确认报价. */
    @PostMapping("/policy")
    @RequiresPermissions(POLICY)
    @Transactional
    public RestResponse<Void> updatePolicy(@RequestBody AfterCareService.Policy input) {
        care.savePolicy(shop.defaultOrganization(), authority.scope(POLICY), input);
        authority.audit("修改保修规则", "售后服务", shop.defaultOrganization(), "保存保修期限及起算方式");
        return RestResponse.ok();
    }
}
