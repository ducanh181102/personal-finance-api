package com.example.personalfinance.repository;

import com.example.personalfinance.model.TimoWalletLink;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;
import java.util.UUID;

// Spring Data cung cấp save và findById cho entity có khóa chính là Integer userId.
public interface TimoWalletLinkRepository extends JpaRepository<TimoWalletLink, Integer> {
    // Xử lý webhook của cùng một liên kết lần lượt cho đến khi việc ghi giao dịch hoàn tất.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TimoWalletLink> findForUpdateByWebhookId(UUID webhookId);

    // Đi theo liên kết account rồi kiểm tra id của ví trước khi cho xóa.
    boolean existsByAccountId(int accountId);
}
