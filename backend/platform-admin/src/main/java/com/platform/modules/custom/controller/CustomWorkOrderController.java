package com.platform.modules.custom.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.platform.common.utils.RestResponse;
import com.platform.common.utils.SafeImageUpload;
import com.platform.datascope.StaffAuthority;
import com.platform.datascope.StaffAuthority.Resource;
import com.platform.modules.custom.dao.ProductionWorkOrderDao;
import com.platform.modules.custom.dao.WorkOrderLogDao;
import com.platform.modules.custom.entity.ProductionWorkOrderEntity;
import com.platform.modules.custom.entity.WorkOrderLogEntity;
import com.platform.modules.custom.service.ProductionExecution;
import com.platform.modules.sys.controller.AbstractController;
import com.platform.modules.mall.service.MerchantTodo;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import lombok.RequiredArgsConstructor;

import org.apache.commons.lang.math.NumberUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/** 定制生产工单管理 / Custom production work order administration. */
@RestController
@RequiredArgsConstructor
@RequestMapping("custom/work-order")
@Tag(name = "CustomWorkOrderController|定制生产工单")
public class CustomWorkOrderController extends AbstractController {
    private static final String LIST = "custom:work-order:list";
    private static final String MATERIALS = "custom:work-order:materials";
    private static final String QUALITY = "custom:work-order:quality";

    private final StaffAuthority authority;
    private final ProductionWorkOrderDao workOrderDao;
    private final WorkOrderLogDao workOrderLogDao;
    private final com.platform.modules.custom.service.ProductionWorkflowService workflowService;
    private final ProductionExecution execution;

    /** 查询工单列表 / Lists production work orders. */
    @Operation(summary = "查询定制生产工单")
    @GetMapping("list")
    @RequiresPermissions("custom:work-order:list")
    public RestResponse<Object> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String todo,
            @RequestParam(required = false) Long workId,
            @RequestParam(required = false) String reminderIds,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit) {
        var scope = authority.scope(LIST);
        var task = MerchantTodo.forFilter(todo, LIST);
        if (task != null) scope = scope.intersect(authority.scope(task.actionPermission()));
        LambdaQueryWrapper<ProductionWorkOrderEntity> wrapper =
                new LambdaQueryWrapper<ProductionWorkOrderEntity>()
                        .apply(
                                !scope.emergency(),
                                "order_id IN (SELECT id FROM mall_order WHERE "
                                        + scope.mybatisCondition("scope_org_no")
                                        + ")",
                                scope.organizations().toArray())
                        .eq(
                                task == null && status != null && !status.isBlank(),
                                ProductionWorkOrderEntity::getStatus,
                                status)
                        .eq(workId != null, ProductionWorkOrderEntity::getId, workId)
                        .orderByDesc(ProductionWorkOrderEntity::getCreateTime);
        var ids = com.platform.modules.mall.service.StaffReminders.ids(reminderIds);
        wrapper.in(!ids.isEmpty(), ProductionWorkOrderEntity::getId, ids);
        if (task != null) {
            wrapper.apply("id IN (" + task.pendingIds("{0}") + ")", getUserId());
        }
        if (page < 1 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("分页参数不正确");
        }
        var result =
                workOrderDao.selectPage(
                        new com.baomidou.mybatisplus.extension.plugins.pagination.Page<
                                ProductionWorkOrderEntity>(page, limit),
                        wrapper);
        workflowService.describeAllowedActions(result.getRecords());
        return RestResponse.ok(result);
    }

    /** 查询工单操作日志 / Lists work order operation logs. */
    @Operation(summary = "查询工单操作日志")
    @GetMapping("log/{workOrderId}")
    @RequiresPermissions("custom:work-order:list")
    public RestResponse<Object> log(
            @PathVariable Long workOrderId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        var work = workOrderDao.selectById(workOrderId);
        authority.require(
                "custom:work-order:list", Resource.ORDER, work == null ? null : work.getOrderId());
        LambdaQueryWrapper<WorkOrderLogEntity> wrapper =
                new LambdaQueryWrapper<WorkOrderLogEntity>()
                        .eq(WorkOrderLogEntity::getWorkOrderId, workOrderId)
                        .orderByDesc(WorkOrderLogEntity::getCreateTime)
                        .orderByDesc(WorkOrderLogEntity::getId);
        if (page < 1 || page > 100000 || size < 1 || size > 100) {
            throw new IllegalArgumentException("分页参数不正确");
        }
        var result =
                workOrderLogDao.selectPage(
                        new com.baomidou.mybatisplus.extension.plugins.pagination.Page<
                                WorkOrderLogEntity>(page, size),
                        wrapper);
        return RestResponse.ok(
                java.util.Map.of(
                        "records",
                        result.getRecords(),
                        "total",
                        result.getTotal(),
                        "current",
                        result.getCurrent(),
                        "size",
                        result.getSize()));
    }

    /** 更新工单状态 / Updates a production work order status. */
    @Operation(summary = "更新定制生产工单状态")
    @PostMapping("status")
    @RequiresPermissions("custom:work-order:update")
    public RestResponse<String> updateStatus(Long id, String status, String remark) {
        var work = workOrderDao.selectById(id);
        authority.require(
                "custom:work-order:update",
                Resource.ORDER,
                work == null ? null : work.getOrderId());
        workflowService.transition(
                id, status, remark, NumberUtils.toLong(getUserId()), getUser().getRealName());
        return RestResponse.ok("更新成功");
    }

    /** 读取已冻结用料、实际生产台账及照片编号. */
    @GetMapping("/{id}/execution")
    @RequiresPermissions(LIST)
    public RestResponse<Map<String, Object>> execution(@PathVariable long id) {
        return RestResponse.ok(
                execution.detail(id, authority.scope(LIST), authority.scope(MATERIALS)));
    }

    /** 保存真实制作记录及差额库存流水. */
    @PostMapping("/{id}/execution")
    @RequiresPermissions(MATERIALS)
    public RestResponse<Void> save(
            @PathVariable long id, @RequestBody ProductionExecution.Form form) {
        execution.save(
                id,
                form,
                authority.scope(MATERIALS),
                NumberUtils.toLong(getUserId()),
                getUser().getRealName());
        return RestResponse.ok();
    }

    /** 生产图片仅可通过已授权的私有接口读取. */
    @GetMapping("/{id}/photo/{photoId}")
    @RequiresPermissions(LIST)
    public ResponseEntity<byte[]> photo(@PathVariable long id, @PathVariable long photoId) {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore())
                .body(execution.photo(id, photoId, authority.scope(LIST)));
    }

    /** 复用安全图片解码, 清除相机元数据后才保存. */
    @PostMapping("/{id}/photo")
    @RequiresPermissions(MATERIALS)
    public RestResponse<Void> upload(@PathVariable long id, @RequestParam MultipartFile file)
            throws IOException {
        var work = workOrderDao.selectById(id);
        authority.require(MATERIALS, Resource.ORDER, work == null ? null : work.getOrderId());
        execution.addPhoto(
                id,
                SafeImageUpload.readPng(file),
                authority.scope(MATERIALS),
                NumberUtils.toLong(getUserId()),
                getUser().getRealName());
        return RestResponse.ok();
    }

    /** 质检授权不继承制作或发货权限, 失败进入返工. */
    @PostMapping("/{id}/quality")
    @RequiresPermissions(QUALITY)
    public RestResponse<Void> quality(
            @PathVariable long id, @RequestBody ProductionExecution.Quality form) {
        var work = workOrderDao.selectById(id);
        authority.require(QUALITY, Resource.ORDER, work == null ? null : work.getOrderId());
        workflowService.quality(id, form, NumberUtils.toLong(getUserId()), getUser().getRealName());
        return RestResponse.ok();
    }
}
