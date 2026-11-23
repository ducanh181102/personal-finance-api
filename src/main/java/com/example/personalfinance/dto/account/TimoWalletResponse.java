package com.example.personalfinance.dto.account;

// accountId dùng mở ví Finance, accountLastFour dùng hiển thị số tài khoản đã che.
// webhookPath là đường dẫn mà frontend ghép với tên miền của Finance.
public record TimoWalletResponse(int accountId, String accountLastFour, String webhookPath) {
}
