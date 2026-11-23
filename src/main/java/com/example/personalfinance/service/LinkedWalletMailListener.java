package com.example.personalfinance.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class LinkedWalletMailListener {
    private static final Logger log =
            LoggerFactory.getLogger(LinkedWalletMailListener.class);

    private final ObjectProvider<JavaMailSender> mailSender;
    private final String from;

    public LinkedWalletMailListener(
            ObjectProvider<JavaMailSender> mailSender,
            @Value("${app.password-reset.from:}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void send(LinkedWalletMailEvent event) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null || from.isBlank()) {
            log.warn("Thiếu cấu hình gửi email thông báo ví liên kết.");
            return;
        }

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(event.email());
        message.setSubject(event.subject());
        message.setText(event.text());

        try {
            sender.send(message);
        } catch (MailException exception) {
            log.warn("Gửi email thông báo ví liên kết thất bại.");
        }
    }
}