package com.platform.common.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.platform.common.exception.BusinessExceptionHandler;
import com.platform.common.exception.FilterExceptionController;
import com.platform.common.exception.RestStatusAdvice;
import com.platform.common.utils.RestResponse;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 通过真实MVC适配链验证业务JSON和HTTP状态一致, 不启动网络监听. */
class RestStatusAdviceTest {
    /** 参数错误、状态冲突及成功结果必须产生对应HTTP状态. */
    @Test
    void mvcUsesActualFailureStatus() throws Exception {
        var mvc =
                MockMvcBuilders.standaloneSetup(new Endpoint())
                        .setControllerAdvice(new RestStatusAdvice(), new BusinessExceptionHandler())
                        .build();
        assertEquals(400, mvc.perform(get("/invalid")).andReturn().getResponse().getStatus());
        assertEquals(409, mvc.perform(get("/conflict")).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(get("/forbidden")).andReturn().getResponse().getStatus());
        assertEquals(200, mvc.perform(get("/ok")).andReturn().getResponse().getStatus());
        assertEquals(405, mvc.perform(post("/ok")).andReturn().getResponse().getStatus());
    }

    /** 过滤器异常响应保留真实状态, 不读取或返回容器异常原文. */
    @Test
    void filterFailureDoesNotExposeException() {
        var request = new MockHttpServletRequest();
        request.setAttribute(jakarta.servlet.RequestDispatcher.ERROR_STATUS_CODE, 500);
        request.setAttribute(
                jakarta.servlet.RequestDispatcher.ERROR_EXCEPTION,
                new IllegalStateException("fixture-private-detail"));
        var response = new FilterExceptionController().error(request);
        assertEquals(500, response.getStatusCode().value());
        assertEquals(500, response.getBody().get("code"));
        assertFalse(response.getBody().toString().contains("fixture-private-detail"));
    }

    /** 隔离端点仅用于响应适配验证. */
    @RestController
    static class Endpoint {
        /** 模拟校验失败. */
        @GetMapping("/invalid")
        public Object invalid() {
            throw new IllegalArgumentException("参数错误");
        }

        /** 模拟版本冲突. */
        @GetMapping("/conflict")
        public Object conflict() {
            throw new IllegalStateException("请刷新");
        }

        /** 模拟权限业务结果. */
        @GetMapping("/forbidden")
        public Object forbidden() {
            return RestResponse.fail(403, "无权访问");
        }

        /** 模拟正常业务结果. */
        @GetMapping("/ok")
        public Object ok() {
            return RestResponse.ok();
        }
    }
}
