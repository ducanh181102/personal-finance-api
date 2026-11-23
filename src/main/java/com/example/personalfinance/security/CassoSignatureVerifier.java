package com.example.personalfinance.security;

// Đăng ký bộ kiểm tra chữ ký để Spring có thể inject.
import org.springframework.stereotype.Component;
// Ghi dữ liệu Java thành JSON theo cấu hình riêng.
import tools.jackson.databind.ObjectWriter;
// Cung cấp tùy chọn sắp xếp key và thụt lề JSON.
import tools.jackson.databind.SerializationFeature;
// Dùng bộ xử lý JSON của Spring Boot.
import tools.jackson.databind.json.JsonMapper;

// Tính chữ ký HMAC.
import javax.crypto.Mac;
// Bọc key dạng byte để truyền cho thuật toán HMAC.
import javax.crypto.spec.SecretKeySpec;
// Chuyển chuỗi sang byte theo bảng mã UTF-8.
import java.nio.charset.StandardCharsets;
// Bắt lỗi khi Java khởi tạo thuật toán hoặc key.
import java.security.GeneralSecurityException;
// So sánh hai chữ ký ở dạng byte.
import java.security.MessageDigest;
// Đổi chữ ký dạng hex sang mảng byte.
import java.util.HexFormat;
// Biểu diễn nội dung JSON theo cặp key và giá trị.
import java.util.Map;
// Kiểm tra định dạng và tách hai phần của header.
import java.util.regex.Pattern;

// Spring tạo đối tượng CassoSignatureVerifier để service xử lý webhook dùng.
@Component
public class CassoSignatureVerifier {
    // Casso dùng HMAC-SHA512 để ký nội dung webhook.
    private static final String ALGORITHM = "HmacSHA512";
    // Nhóm 1 lấy timestamp sau t=. Nhóm 2 lấy đúng 128 ký tự hex sau v1=.
    // Phần \s* cho phép có khoảng trắng sau dấu phẩy.
    private static final Pattern HEADER_FORMAT =
            Pattern.compile("t=([0-9]+),\\s*v1=([0-9a-fA-F]{128})");

    private final ObjectWriter writer; // Cấu hình ghi JSON dành cho dữ liệu đem ký.

    public CassoSignatureVerifier(JsonMapper mapper) {
        this.writer = mapper.writer() // Tạo bộ ghi JSON dùng cho chữ ký.
                .with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS) // Sắp xếp key theo tên.
                .without(SerializationFeature.INDENT_OUTPUT); // Ghi JSON gọn, bỏ thụt lề.
    }

    // Đường dẫn của từng ví truyền khóa đã giải mã của liên kết vào hàm này.
    public boolean isValid(String header, Map<String, Object> body, String secret) {
        // Từ chối khi request thiếu header hoặc backend chưa có key.
        if (header == null || secret.isBlank()) {
            return false;
        }

        // Bỏ khoảng trắng ở hai đầu rồi chuẩn bị đối chiếu header với mẫu.
        var match = HEADER_FORMAT.matcher(header.strip());
        // Kiểm tra toàn bộ header có đúng định dạng t=...,v1=... hay không.
        if (!match.matches()) {
            return false;
        }

        String timestamp = match.group(1); // Lấy giá trị t mà Casso gửi.
        // Đổi chữ ký v1 từ 128 ký tự hex thành 64 byte.
        byte[] receivedSignature = HexFormat.of().parseHex(match.group(2));
        // Ghép t, dấu chấm và toàn bộ body JSON đã sắp xếp key.
        String message = timestamp + "." + writer.writeValueAsString(body);

        try {
            // Tạo bộ tính HMAC riêng cho request này.
            var hmac = Mac.getInstance(ALGORITHM);
            // Chuyển key sang byte UTF-8 rồi đưa vào bộ tính HMAC.
            hmac.init(new SecretKeySpec(
                    secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));

            // Tính chữ ký của message bằng key vừa khởi tạo.
            byte[] computedSignature =
                    hmac.doFinal(message.getBytes(StandardCharsets.UTF_8));

            // Đối chiếu chữ ký Finance tính được với v1 do Casso gửi.
            return MessageDigest.isEqual(computedSignature, receivedSignature);
        } catch (GeneralSecurityException exception) {
            // Báo lỗi nội bộ khi Java không thể khởi tạo bộ tính chữ ký.
            throw new IllegalStateException("Không thể tính chữ ký Casso", exception);
        }
    }
}
