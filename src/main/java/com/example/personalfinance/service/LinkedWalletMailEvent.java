package com.example.personalfinance.service;

import com.example.personalfinance.model.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDateTime;

// Dữ liệu gửi mail được chụp lại lúc ghi sổ để listener nền có thể dùng sau commit.
public sealed interface LinkedWalletMailEvent {
    String email();

    BigDecimal amount();

    LocalDateTime occurredAt();

    record Transaction(String email, String accountName, TransactionType type,
                       BigDecimal amount, LocalDateTime occurredAt) implements LinkedWalletMailEvent {
    }

    record Transfer(String email, String fromAccountName, String toAccountName,
                    BigDecimal amount, LocalDateTime occurredAt) implements LinkedWalletMailEvent {
    }
}
