package com.example.invoice.p0;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

import java.util.Properties;

/**
 * P0阶段 SMTP发信探针（仅 ocr.p0-smtp=true 时注册）
 * 验证邮箱验证码登录的关键路径：SMTP通道连通性与到达率
 * 未配置host/to时打印配置指引跳过 不报错
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "ocr", name = "p0-smtp", havingValue = "true")
public class SmtpP0Probe implements CommandLineRunner {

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
    @Value("${ocr.smtp.to:}")
    private String to;
    @Value("${ocr.smtp.ssl:true}")
    private boolean ssl;

    @Override
    public void run(String... args) {
        log.info("================ P0 SMTP 探针开始 ================");
        if (host.isBlank() || to.isBlank()) {
            log.warn("[跳过] 未配置SMTP参数。验收\"测试邮箱能收码\"需先设置环境变量后重启："
                    + "SMTP_HOST(如smtp.qq.com/smtp.exmail.qq.com) SMTP_PORT(465/587) "
                    + "SMTP_USER SMTP_PASS(授权码非登录密码) SMTP_FROM OCR_MAIL_TO(测试收件邮箱)");
            return;
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setUsername(user);
        sender.setPassword(password);
        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.connectiontimeout", "8000");
        props.put("mail.smtp.timeout", "15000");
        props.put("mail.smtp.writetimeout", "15000");
        if (ssl) {
            props.put("mail.smtp.ssl.enable", "true");
        } else {
            props.put("mail.smtp.starttls.enable", "true");
        }
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(from.isBlank() ? user : from);
            msg.setTo(to);
            msg.setSubject("【P0探针】票据OCR产品 SMTP连通测试");
            msg.setText("这是一封P0阶段SMTP连通性测试邮件。\n\n"
                    + "收到本邮件说明验证码登录的关键路径可用。\n"
                    + "发送时间: " + java.time.LocalDateTime.now() + "\n"
                    + "通道: " + host + ":" + port + (ssl ? " (SSL)" : " (STARTTLS)"));
            long start = System.currentTimeMillis();
            sender.send(msg);
            log.info("[PASS] 测试邮件已发出耗时{}ms 收件={} 请到邮箱确认到达(含垃圾箱) "
                    + "并顺带确认服务商每日发信限额是否满足登录验证码量级",
                    System.currentTimeMillis() - start, to);
        } catch (Exception e) {
            log.error("[FAIL] 发送失败: {} 常见原因: ①密码应为SMTP授权码而非邮箱登录密码 ②端口/SSL模式不匹配 "
                    + "③服务商未开启SMTP服务 ④发件域名SPF/未配置", e.getMessage());
        }
        log.info("================ P0 SMTP 探针结束 ================");
    }
}
