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
package com.platform.modules.job.task;

import org.springframework.stereotype.Component;

/**
 * 定时任务 testTask为spring bean的名称
 *
 * @author hehailong
 */
@Component("testTask")
public class TestTask {

    /** 兼容已有示例任务配置, 不生成周期性运行日志. */
    @SuppressWarnings(value = "unused")
    public void test() {
        // 保留旧任务引用, 实际订单超时由独立业务任务处理.
    }
}
