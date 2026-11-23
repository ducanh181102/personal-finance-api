package com.example.personalfinance.service;

// Dữ liệu gửi mail được chụp lại lúc ghi sổ để listener nền có thể dùng sau commit.
public record LinkedWalletMailEvent(String email, String subject, String text) {
}
