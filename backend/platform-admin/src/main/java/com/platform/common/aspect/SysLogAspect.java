/*
 *
 *      Copyright (c) 2018-2099, hehailong All rights reserved.
 *
 *  Redistribution and use in source and binary forms, with or without
 *  modification, are permitted provided that the following conditions are met:
 *
 * Redistributions of source code must retain the above copyright notice,
 *  this list of conditions and the following disclaimer.
 *  Redistributions in binary form must reproduce the above copyright
 *  notice, this list of conditions and the following disclaimer in the
 *  documentation and/or other materials provided with the distribution.
 *  Neither the name of the openwtai.com developer nor the names of its
 *  contributors may be used to endorse or promote products derived from
 *  this software without specific prior written permission.
 *  Author: hehailong(845367567@qq.com)
 *
 */
package com.platform.common.aspect;

import com.platform.common.annotation.SysLog;
import com.platform.common.utils.HttpContextUtils;
import com.platform.common.utils.RestResponse;
import com.platform.modules.sys.controller.PlatformServiceSettingsController;
import com.platform.modules.sys.form.SysLoginForm;
import com.platform.modules.sys.service.OperationAudit;
import com.platform.modules.sys.service.ServiceSettings;

import java.util.Map;

import lombok.RequiredArgsConstructor;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

/** 按实际返回或异常记录重要操作, 与事务内的手工审计去重. */
@RequiredArgsConstructor
@Aspect
@Component
public class SysLogAspect {
    private final OperationAudit audit;

    /** 正常响应的业务失败与抛出异常均明确记录失败, 不记录请求参数. */
    @Around("@annotation(com.platform.common.annotation.SysLog)")
    public Object around(ProceedingJoinPoint point) throws Throwable {
        long start = System.currentTimeMillis();
        Object response;
        try {
            response = point.proceed();
        } catch (Throwable error) {
            try {
                record(
                        point,
                        start,
                        false,
                        error instanceof org.apache.shiro.authz.UnauthorizedException
                                ? "FORBIDDEN"
                                : "FAILED",
                        null);
            } catch (RuntimeException auditFailure) {
                error.addSuppressed(auditFailure);
            }
            throw error;
        }
        boolean success = !(response instanceof RestResponse<?> value) || value.getCode() == 0;
        try {
            record(
                    point,
                    start,
                    success,
                    response instanceof RestResponse<?> value
                            ? String.valueOf(value.getCode())
                            : null,
                    response);
        } catch (RuntimeException auditFailure) {
            org.slf4j.LoggerFactory.getLogger(SysLogAspect.class).error("操作审计持久化失败, 请检查数据库结构及可写状态");
        }
        return response;
    }

    /** 未被业务审计覆盖的重要系统异常和鉴权失败, 只记录固定摘要. */
    @org.aspectj.lang.annotation.AfterReturning(
            pointcut =
                    "execution(*"
                        + " com.platform.common.exception.BusinessExceptionHandler.handleException(..))"
                        + " || execution(*"
                        + " com.platform.common.exception.BusinessExceptionHandler.handleAuthorizationException(..))",
            returning = "response")
    public void recordSystemFailure(Object response) {
        var request = HttpContextUtils.getHttpServletRequest();
        if (request == null || Boolean.TRUE.equals(request.getAttribute(OperationAudit.RECORDED))) {
            return;
        }
        String code =
                response instanceof RestResponse<?> value ? String.valueOf(value.getCode()) : "500";
        if (!"403".equals(code)) {
            return;
        }
        try {
            audit.write(
                    "权限校验失败",
                    "系统操作",
                    "SECURITY",
                    null,
                    "FAILED",
                    "请求未通过, 请核对账号权限或服务诊断",
                    code,
                    0,
                    null);
            request.setAttribute(OperationAudit.RECORDED, true);
        } catch (RuntimeException error) {
            org.slf4j.LoggerFactory.getLogger(SysLogAspect.class).error("系统异常审计持久化失败, 请检查数据库可写状态");
        }
    }

    /** 除明确的登录账号和配置版本, 不从请求提取其他表单内容. */
    private void record(ProceedingJoinPoint point, long start, boolean success, String code, Object response) {
        var request = HttpContextUtils.getHttpServletRequest();
        if (success
                && request != null
                && Boolean.TRUE.equals(request.getAttribute(OperationAudit.RECORDED))) {
            return;
        }
        var method = ((MethodSignature) point.getSignature()).getMethod();
        String action = method.getAnnotation(SysLog.class).value();
        String attempted = null;
        String module = "系统操作";
        String type = "CHANGE";
        String target = null;
        String summary = success ? "操作完成" : "操作未完成";
        for (Object argument : point.getArgs()) {
            if (argument instanceof SysLoginForm form) {
                attempted = form.getUserName();
                module = "身份认证";
                type = "LOGIN";
            } else if (argument instanceof PlatformServiceSettingsController.Save form) {
                module = "系统配置";
                type = "SERVICE_DRAFT";
                target = ServiceSettings.auditChannel(form.channel());
                summary = configurationVersions(form.revision(), response);
            } else if (argument instanceof PlatformServiceSettingsController.Apply form) {
                module = "系统配置";
                type = form.rollback() ? "SERVICE_ROLLBACK" : "SERVICE_APPLY";
                target = ServiceSettings.auditChannel(form.channel());
                summary = configurationVersions(form.revision(), response);
            }
        }
        if ("清理平台历史资源".equals(action)) {
            module = "系统维护";
            type = "MAINTENANCE";
            if (response instanceof RestResponse<?> result
                    && result.getData() instanceof com.fasterxml.jackson.databind.JsonNode data
                    && data.path("items").isArray()) {
                long completed = java.util.stream.StreamSupport.stream(data.path("items").spliterator(), false)
                        .filter(row -> row.path("success").asBoolean()).count();
                int total = data.path("items").size();
                success = total > 0 && completed == total;
                summary = "清理成功 " + completed + " 项，共 " + total + " 项";
            }
        }
        audit.write(
                action,
                module,
                type,
                target,
                success ? "SUCCESS" : "FAILED",
                summary,
                code,
                System.currentTimeMillis() - start,
                attempted);
        if (request != null) {
            request.setAttribute(OperationAudit.RECORDED, true);
        }
    }

    /** 只读取成功返回的数字版本, 不串接响应中的其他字段. */
    private String configurationVersions(long requested, Object response) {
        if (response instanceof RestResponse<?> result && result.getCode() == 0
                && result.getData() instanceof Map<?, ?> values && values.get("revision") instanceof Long revision) {
            return "请求版本 " + requested + "，结果版本 " + revision;
        }
        return "请求版本 " + requested;
    }
}
