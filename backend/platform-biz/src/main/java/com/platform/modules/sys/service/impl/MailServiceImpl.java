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
package com.platform.modules.sys.service.impl;

import com.platform.common.utils.Constant;
import com.platform.modules.sys.service.MailService;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import com.platform.modules.sys.service.ServiceSettings;
import org.springframework.stereotype.Service;

import java.io.File;

/**
 * @author hehailong
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailServiceImpl implements MailService {
    private final JavaMailSender mailSender;
    private final ServiceSettings channels;

    @Value("${spring.mail.username}")
    private String from;

    @Override
    public boolean sendMail(String to, String subject, String content) {
        boolean result = false;
        try {
            var binding = delivery();
            MimeMessage message = binding.sender().createMimeMessage();
            // true表示需要创建一个multipart message
            MimeMessageHelper helper = new MimeMessageHelper(message, true);
            helper.setFrom(binding.from());
            helper.setTo(to.split(","));
            helper.setSubject(subject);
            helper.setText(content + Constant.SIGNATURE_STR, true);

            binding.sender().send(message);
            log.info("邮件发送成功");

            result = true;
        } catch (MessagingException | RuntimeException error) {
            log.warn("邮件发送失败, type={}", error.getClass().getSimpleName());
        }
        return result;
    }

    @Override
    public boolean sendAttachmentsMail(String to, String subject, String content, String filePath) {
        boolean result = false;
        try {
            var binding = delivery();
            MimeMessage message = binding.sender().createMimeMessage();

            MimeMessageHelper helper = new MimeMessageHelper(message, true);
            helper.setFrom(binding.from());
            helper.setTo(to.split(","));
            helper.setSubject(subject);
            helper.setText(content + Constant.SIGNATURE_STR, true);

            FileSystemResource file = new FileSystemResource(new File(filePath));
            String fileName =
                    filePath.substring(filePath.lastIndexOf(File.separator))
                            .replace(File.separator, "");
            helper.addAttachment(fileName, file);

            binding.sender().send(message);
            log.info("附件邮件发送成功");

            result = true;
        } catch (MessagingException | RuntimeException error) {
            log.warn("附件邮件发送失败, type={}", error.getClass().getSimpleName());
        }
        return result;
    }

    @Override
    public boolean sendInlineResourceMail(
            String to, String subject, String content, String rscPath, String rscId) {
        boolean result = false;
        try {
            var binding = delivery();
            MimeMessage message = binding.sender().createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true);
            helper.setFrom(binding.from());
            helper.setTo(to.split(","));
            helper.setSubject(subject);
            helper.setText(content + Constant.SIGNATURE_STR, true);

            FileSystemResource res = new FileSystemResource(new File(rscPath));
            helper.addInline(rscId, res);

            binding.sender().send(message);
            log.info("嵌入静态资源的邮件已经发送。");

            result = true;
        } catch (MessagingException | RuntimeException error) {
            log.warn("内嵌资源邮件发送失败, type={}", error.getClass().getSimpleName());
        }
        return result;
    }
    /** 为已生效 SMTP 版本提供受控的 TLS 发送器. */
    private Delivery delivery() {
        var active = channels.active(ServiceSettings.MAIL);
        if (active.revision() == 0) return new Delivery(mailSender, from);
        if (!Boolean.parseBoolean(active.get("enabled"))) throw new IllegalStateException("邮件服务未启用");
        var sender = new JavaMailSenderImpl();
        sender.setHost(active.get("host"));
        sender.setPort(Integer.parseInt(active.get("port")));
        sender.setUsername(active.get("username"));
        sender.setPassword(active.get("password"));
        sender.setDefaultEncoding("UTF-8");
        var properties = sender.getJavaMailProperties();
        properties.setProperty("mail.smtp.auth", "true");
        properties.setProperty("mail.smtp.starttls.enable", "true");
        properties.setProperty("mail.smtp.starttls.required", "true");
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        for (String timeout : java.util.List.of("connectiontimeout", "timeout", "writetimeout")) {
            properties.setProperty("mail.smtp." + timeout, "5000");
        }
        return new Delivery(sender, active.get("username"));
    }

    private record Delivery(JavaMailSender sender, String from) {}
}
