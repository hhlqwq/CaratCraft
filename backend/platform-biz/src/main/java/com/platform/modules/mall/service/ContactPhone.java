package com.platform.modules.mall.service;

import com.platform.modules.wx.entity.WxUserEntity;

/** 本次交易的联系方式及其实际来源, 历史记录的来源可为空. */
public record ContactPhone(String number, Source source) {
    public enum Source {
        WECHAT, MANUAL, ACCOUNT, ADDRESS
    }

    /** 两种来源共用同一号码格式校验. */
    public ContactPhone {
        if (number == null || !number.matches("1[3-9][0-9]{9}")) {
            throw new IllegalArgumentException("请输入有效的中国大陆手机号");
        }
    }

    /** 账号资料优先使用顾客保存的联系号码, 保留原验证号码的用途. */
    public static ContactPhone fromAccount(WxUserEntity user) {
        if (user == null) return null;
        String manual = user.getProfileContactPhone();
        if (manual != null && manual.matches("1[3-9][0-9]{9}")) return new ContactPhone(manual, Source.MANUAL);
        String verified = user.getPhone();
        return verified != null && verified.matches("1[3-9][0-9]{9}")
                ? new ContactPhone(verified, Source.ACCOUNT) : null;
    }
}
