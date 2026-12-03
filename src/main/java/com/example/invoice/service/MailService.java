package com.example.invoice.service;

import com.example.invoice.common.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Service;

import java.util.Properties;

/**
 * 邮件发送服务 登录验证码的SMTP通道（P0已实测连通）
 */
@Slf4j
@Service
public class MailService {

    @Value("${ocr.smtp.host:}")
    private String host;
    @Value("${ocr.smtp.port:465}")
    private int port;
    @Value("${ocr.smtp.user:}")
    private String user;
    @Value("${ocr.smtp.password:}")
    private String password;
    @Value("${ocr.smtp.from:}")
    private String from;
    @Value("${ocr.smtp.ssl:true}")
    private boolean ssl;

    private volatile JavaMailSenderImpl cached;

    private JavaMailSenderImpl sender() {
        if (host.isBlank() || user.isBlank() || password.isBlank()) {
            throw new BizException("邮件服务未配置（SMTP_PASS等环境变量），无法发送验证码");
        }
        if (cached == null) {
            synchronized (this) {
                if (cached == null) {
                    JavaMailSenderImpl s = new JavaMailSenderImpl();
                    s.setHost(host);
                    s.setPort(port);
                    s.setUsername(user);
                    s.setPassword(password);
                    Properties p = s.getJavaMailProperties();
                    p.put("mail.smtp.auth", "true");
                    p.put("mail.smtp.connectiontimeout", "8000");
                    p.put("mail.smtp.timeout", "15000");
                    if (ssl) {
                        p.put("mail.smtp.ssl.enable", "true");
                    } else {
                        p.put("mail.smtp.starttls.enable", "true");
                    }
                    cached = s;
                }
            }
        }
        return cached;
    }

    /** 发送登录验证码 失败抛业务异常（前端提示重试） */
    public void sendLoginCode(String to, String code, int ttlMinutes) {
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(from.isBlank() ? user : from);
            msg.setTo(to);
            msg.setSubject("【票据OCR】登录验证码");
            msg.setText("您的登录验证码为：" + code + "\n\n"
                    + ttlMinutes + "分钟内有效。若非本人操作请忽略本邮件。");
            sender().send(msg);
            log.info("登录验证码已发送至 {}", to);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("验证码邮件发送失败 to={}: {}", to, e.getMessage());
            throw new BizException("验证码发送失败，请稍后重试");
        }
    }
}
