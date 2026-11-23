package com.example.personalfinance.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import java.util.UUID;

// Entity lưu ánh xạ từ người dùng và UUID webhook tới ví Timo trong Finance.
@Entity
@Table(name = "timo_wallet_links")
public class TimoWalletLink {
    // ID người dùng đồng thời là khóa chính, mỗi người có tối đa một bản ghi liên kết.
    @Id
    private Integer userId;

    // Một liên kết phải trỏ tới một ví Finance. Ràng buộc unique ngăn hai liên kết dùng chung ví.
    @OneToOne(optional = false)
    @JoinColumn(name = "account_id", nullable = false, unique = true)
    private Account account;

    // UUID xuất hiện trong URL của Casso và được giữ nguyên khi cập nhật liên kết.
    @Column(nullable = false, unique = true, updatable = false)
    private UUID webhookId;

    // Lưu chuỗi đã mã hóa chứa số tài khoản ngân hàng và khóa ký của Casso.
    @Column(nullable = false, length = 1024)
    private String encryptedCredentials;

    // JPA dùng constructor rỗng để dựng entity khi đọc từ cơ sở dữ liệu.
    protected TimoWalletLink() {
    }

    public TimoWalletLink(Account account) {
        // Lấy người sở hữu từ chính ví Finance để hai bản ghi luôn cùng chủ.
        this.userId = account.getUser().getId();
        // Giữ tham chiếu tới ví dùng cho các bước xử lý webhook sau này.
        this.account = account;
        // Tạo một định danh riêng để chọn liên kết trước khi kiểm tra chữ ký.
        this.webhookId = UUID.randomUUID();
    }

    // Lấy ví nội bộ của liên kết.
    public Account getAccount() {
        return account;
    }

    // Lấy UUID để dựng đường dẫn webhook hoặc dùng khi mã hóa và giải mã.
    public UUID getWebhookId() {
        return webhookId;
    }

    // Lấy bản mã để service giải mã khi cần đọc thông tin.
    public String getEncryptedCredentials() {
        return encryptedCredentials;
    }

    // Chỉ thay thông tin ngân hàng và khóa ký đã mã hóa, nên ID ví và URL được giữ lại.
    public void updateCredentials(String encryptedCredentials) {
        this.encryptedCredentials = encryptedCredentials;
    }
}
