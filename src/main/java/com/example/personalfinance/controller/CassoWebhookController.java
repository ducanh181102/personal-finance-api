package com.example.personalfinance.controller;

import com.example.personalfinance.service.TimoWalletService;
// Tạo phản hồi HTTP gồm mã trạng thái và nội dung nếu có.
import org.springframework.http.ResponseEntity;
// Cung cấp annotation để định tuyến và đọc dữ liệu request.
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

// Dùng Map để nhận JSON và tạo nội dung phản hồi.
import java.util.Map;
import java.util.UUID;

@RestController // Spring dùng lớp này để nhận và trả phản hồi HTTP.
@RequestMapping("/api/webhooks") // Tiền tố chung cho các đường dẫn trong controller.
public class CassoWebhookController {
    // Dùng UUID và chữ ký để tra đúng ví Timo khi nhận webhook riêng.
    private final TimoWalletService timoWalletService;

    public CassoWebhookController(TimoWalletService timoWalletService) {
        this.timoWalletService = timoWalletService;
    }

    // {webhookId} là UUID ở cuối địa chỉ riêng mà Finance cấp cho Casso.
    @PostMapping("/casso/{webhookId}")
    public ResponseEntity<?> receiveTimo(
            @PathVariable UUID webhookId,
            @RequestHeader(value = "X-Casso-Signature", required = false) String signature,
            @RequestBody Map<String, Object> body) {
        try {
            timoWalletService.recordWebhook(webhookId, signature, body);
        } catch (ResponseStatusException exception) {
            // Giữ đúng mã trạng thái khi trả lỗi cho Casso.
            return ResponseEntity.status(exception.getStatusCode()).body(Map.of("success", false));
        }
        // Casso có thể bật Strict mode và yêu cầu success=true để ngừng gửi lại.
        return ResponseEntity.ok(Map.of("success", true));
    }
}
