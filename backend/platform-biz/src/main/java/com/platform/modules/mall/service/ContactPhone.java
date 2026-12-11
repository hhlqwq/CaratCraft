package com.platform.modules.mall.service;

/** 本次交易的联系方式及其实际来源, 历史记录的来源可为空. */
public record ContactPhone(String number, Source source) {
    public enum Source {
        WECHAT, MANUAL
    }

    /** 两种来源共用同一号码格式校验. */
    public ContactPhone {
        if (number == null || !number.matches("1[3-9][0-9]{9}")) {
            throw new IllegalArgumentException("请输入有效的中国大陆手机号");
        }
    }
}
