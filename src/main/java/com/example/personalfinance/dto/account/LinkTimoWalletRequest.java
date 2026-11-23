package com.example.personalfinance.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

// Hai trường JSON mà backend nhận từ form liên kết Timo.
public record LinkTimoWalletRequest(
        // Báo lỗi khi thiếu số tài khoản hoặc người dùng để trống.
        @NotBlank(message = "Nhập số tài khoản Timo.")
        // Giới hạn từ 4 đến 34 ký tự và chỉ chấp nhận chữ số ASCII.
        @Pattern(regexp = "[0-9]{4,34}", message = "Số tài khoản Timo phải có từ 4 đến 34 chữ số.")
        // Dùng String để giữ nguyên số 0 ở đầu, ví dụ "000123456789".
        String accountNumber,
        // Khóa ký do Casso cấp là bắt buộc để xác thực webhook.
        @NotBlank(message = "Nhập key bảo mật Webhook V2.")
        // Chặn khóa quá dài trước khi chuyển qua service.
        @Size(max = 256, message = "Key bảo mật tối đa 256 ký tự.")
        // Khóa hợp lệ phải là một chuỗi liền, gồm ít nhất một ký tự.
        @Pattern(regexp = "[^\\s]+", message = "Key bảo mật không được chứa khoảng trắng.")
        String webhookSecret
) {
}
