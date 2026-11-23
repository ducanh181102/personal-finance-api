package com.example.personalfinance.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

// Spring cung cấp thành phần mã hóa này cho service liên kết Timo.
@Component
public class TimoCredentialEncryption {
    // AES-GCM dùng nonce 12 byte để mỗi lần mã hóa có đầu vào ngẫu nhiên riêng.
    private static final int NONCE_LENGTH = 12;
    // SecureRandom tạo byte ngẫu nhiên phù hợp cho mục đích bảo mật.
    private final SecureRandom random = new SecureRandom();
    // Khóa AES của backend dùng bảo vệ dữ liệu đã lưu.
    // CassoSignatureVerifier dùng khóa Casso riêng của từng liên kết để xác thực webhook.
    private final SecretKeySpec key;

    // Đọc khóa mã hóa của ứng dụng. Dấu : trong biểu thức đặt mặc định là chuỗi rỗng.
    public TimoCredentialEncryption(@Value("${CASSO_LINK_ENCRYPTION_KEY:}") String configuredKey) {
        if (configuredKey.isBlank()) {
            // Backend vẫn khởi động khi chưa cấu hình Timo. Lúc dùng tính năng sẽ báo 503.
            key = null;
            return;
        }
        // Base64 là cách biểu diễn khóa bằng chữ để nhập được qua biến môi trường.
        byte[] decoded = Base64.getDecoder().decode(configuredKey);
        // 32 byte tương ứng khóa AES 256 bit. Phát hiện sai cấu hình lúc khởi động.
        if (decoded.length != 32) {
            throw new IllegalArgumentException("CASSO_LINK_ENCRYPTION_KEY phải là 32 byte mã hoá Base64.");
        }
        // Gói byte khóa cùng tên thuật toán để truyền vào đối tượng Cipher.
        key = new SecretKeySpec(decoded, "AES");
    }

    public String encrypt(UUID webhookId, String value) {
        // Cấp mảng 12 byte rồi điền nonce mới ngay cả khi mã hóa lại cùng dữ liệu.
        byte[] nonce = new byte[NONCE_LENGTH];
        random.nextBytes(nonce);
        // Chuyển chuỗi gốc sang UTF-8 rồi mã hóa, kết quả có kèm thẻ kiểm tra toàn vẹn của GCM.
        byte[] encrypted = transform(Cipher.ENCRYPT_MODE, webhookId, nonce, value.getBytes(StandardCharsets.UTF_8));
        // Lưu dạng Base64 của nonce + bản mã. Giải mã sẽ đọc lại nonce từ phần đầu.
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + encrypted.length)
                .put(nonce).put(encrypted).array());
    }

    public String decrypt(UUID webhookId, String value) {
        // Đổi chuỗi Base64 lưu trong cơ sở dữ liệu về byte để đọc lần lượt.
        ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(value));
        // 12 byte đầu là nonce đã dùng khi mã hóa.
        byte[] nonce = new byte[NONCE_LENGTH];
        buffer.get(nonce);
        // Phần còn lại chứa bản mã cùng thẻ kiểm tra toàn vẹn.
        byte[] encrypted = new byte[buffer.remaining()];
        buffer.get(encrypted);
        // Giải mã và đọc lại chuỗi số tài khoản cùng khóa ký theo đúng bảng mã UTF-8.
        return new String(transform(Cipher.DECRYPT_MODE, webhookId, nonce, encrypted), StandardCharsets.UTF_8);
    }

    // Dùng chung cấu hình AES-GCM cho hai chế độ mã hóa và giải mã.
    private byte[] transform(int mode, UUID webhookId, byte[] nonce, byte[] value) {
        // Từ chối thao tác với HTTP 503 khi khóa mã hóa chưa được thiết lập.
        if (key == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Máy chủ chưa cấu hình liên kết Timo.");
        }
        try {
            // Mỗi thao tác có một Cipher riêng với chế độ, khóa, nonce và thẻ GCM 128 bit.
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            // Gắn dữ liệu mã hoá với đúng liên kết đã tạo ra nó.
            // GCM kiểm tra UUID này khi giải mã, vì thế bản mã của ví khác sẽ bị từ chối.
            cipher.updateAAD(webhookId.toString().getBytes(StandardCharsets.UTF_8));
            // Hoàn tất phép biến đổi. Ở chế độ giải mã, Java kiểm tra thẻ toàn vẹn tại đây.
            return cipher.doFinal(value);
        } catch (GeneralSecurityException exception) {
            // Giữ nguyên nguyên nhân kỹ thuật để chẩn đoán lỗi khóa hoặc dữ liệu lưu trữ.
            throw new IllegalStateException("Không thể xử lý thông tin liên kết Timo.", exception);
        }
    }
}
