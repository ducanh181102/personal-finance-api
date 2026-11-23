package com.example.personalfinance.service;

import com.example.personalfinance.model.TransactionType;
import jakarta.mail.MessagingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LinkedWalletMailListener {
    private static final Logger log =
            LoggerFactory.getLogger(LinkedWalletMailListener.class);
    private static final Locale VIETNAMESE = Locale.forLanguageTag("vi-VN");
    private static final DateTimeFormatter DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm · dd/MM/yyyy");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-zA-Z]+)\\}\\}");

    private final ObjectProvider<JavaMailSender> mailSender;
    private final String from;
    private final String transactionTemplate;
    private final String transferTemplate;

    public LinkedWalletMailListener(
            ObjectProvider<JavaMailSender> mailSender,
            @Value("${app.password-reset.from:}") String from) throws IOException {
        this.mailSender = mailSender;
        this.from = from;
        this.transactionTemplate = new ClassPathResource("templates/mail/linked-wallet-transaction.html")
                .getContentAsString(StandardCharsets.UTF_8);
        this.transferTemplate = new ClassPathResource("templates/mail/linked-wallet-transfer.html")
                .getContentAsString(StandardCharsets.UTF_8);
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void send(LinkedWalletMailEvent event) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null || from.isBlank()) {
            log.warn("Thiếu cấu hình gửi email thông báo ví liên kết.");
            return;
        }

        try {
            MailContent content = mailContent(event);
            var message = sender.createMimeMessage();
            var helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(event.email());
            helper.setSubject(content.subject());
            helper.setText(content.text(), content.html());
            sender.send(message);
        } catch (MessagingException | MailException exception) {
            log.warn("Gửi email thông báo ví liên kết thất bại.");
        }
    }

    private MailContent mailContent(LinkedWalletMailEvent event) {
        String amount = NumberFormat.getNumberInstance(VIETNAMESE).format(event.amount()) + " đ";
        String occurredAt = DATE_TIME_FORMAT.format(event.occurredAt());
        return switch (event) {
            case LinkedWalletMailEvent.Transaction transaction -> transactionMail(transaction, amount, occurredAt);
            case LinkedWalletMailEvent.Transfer transfer -> new MailContent(
                    "Thông báo chuyển tiền | Finance",
                    "Đã chuyển %s từ %s sang %s.%nThời gian: %s"
                            .formatted(amount, transfer.fromAccountName(), transfer.toAccountName(), occurredAt),
                    fillTemplate(transferTemplate, Map.of(
                            "amount", amount,
                            "fromAccountName", transfer.fromAccountName(),
                            "toAccountName", transfer.toAccountName(),
                            "occurredAt", occurredAt)));
        };
    }

    private MailContent transactionMail(LinkedWalletMailEvent.Transaction transaction, String amount, String occurredAt) {
        boolean income = transaction.type() == TransactionType.INCOME;
        String direction = income ? "thu" : "chi";
        String subject = income ? "Thông báo khoản thu" : "Thông báo thanh toán";
        String text = "Ví %s vừa ghi nhận khoản %s %s.%nThời gian: %s"
                .formatted(transaction.accountName(), direction, amount, occurredAt);
        String html = fillTemplate(transactionTemplate, Map.of(
                "subject", subject,
                "direction", direction,
                "walletLabel", income ? "Ví nhận tiền" : "Ví thanh toán",
                "accountName", transaction.accountName(),
                "amount", amount,
                "occurredAt", occurredAt));
        return new MailContent(subject + " | Finance", text, html);
    }

    // Thay mỗi biến một lần để tên ví được hiển thị nguyên văn, kể cả khi có ký tự đặc biệt.
    private String fillTemplate(String template, Map<String, String> values) {
        return PLACEHOLDER.matcher(template).replaceAll(match -> {
            String value = values.get(match.group(1));
            return Matcher.quoteReplacement(HtmlUtils.htmlEscape(value, StandardCharsets.UTF_8.name()));
        });
    }

    private record MailContent(String subject, String text, String html) {
    }
}
