package com.example.personalfinance.controller;

import com.example.personalfinance.dto.account.LinkTimoWalletRequest;
import com.example.personalfinance.dto.account.TimoWalletResponse;
import com.example.personalfinance.service.TimoWalletService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Trả dữ liệu liên kết cho trang Hồ sơ dưới dạng JSON.
@RestController
// Cả GET lẫn PUT đều áp dụng cho người dùng hiện tại thông qua phần /me.
@RequestMapping("/api/users/me/timo-wallet")
public class TimoWalletController {
    // Service thực hiện việc tra cứu, tạo ví và mã hóa thông tin liên kết.
    private final TimoWalletService service;

    // Spring truyền service vào khi tạo controller.
    public TimoWalletController(TimoWalletService service) {
        this.service = service;
    }

    // Trang Hồ sơ gọi GET này để biết người dùng đã có ví liên kết hay chưa.
    @GetMapping
    public ResponseEntity<WalletStatus> getWallet() {
        // no-store yêu cầu trình duyệt và proxy không lưu lại phản hồi có thông tin liên kết.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                // Nếu chưa có liên kết, trả HTTP 200 với {"wallet":null}.
                .body(new WalletStatus(service.getCurrentWallet().orElse(null)));
    }

    // Cùng một PUT dùng để tạo liên kết lần đầu và cập nhật liên kết đã lưu.
    @PutMapping
    // @RequestBody đọc JSON, còn @Valid kiểm tra các ràng buộc trước khi chạy hàm.
    public ResponseEntity<WalletStatus> linkWallet(@Valid @RequestBody LinkTimoWalletRequest request) {
        // Service lấy chủ sở hữu từ phiên đăng nhập và dùng hai giá trị người dùng nhập.
        TimoWalletResponse wallet = service.linkCurrentWallet(request.accountNumber(), request.webhookSecret());
        // Trả thông tin đã che bớt để frontend cập nhật ví ngay sau khi lưu.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new WalletStatus(wallet));
    }

    // Giữ cùng cấu trúc {"wallet":...} cho phản hồi của cả GET và PUT.
    public record WalletStatus(TimoWalletResponse wallet) {
    }
}
