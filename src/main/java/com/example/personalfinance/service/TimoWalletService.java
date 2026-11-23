package com.example.personalfinance.service;

import com.example.personalfinance.dto.account.TimoWalletResponse;
import com.example.personalfinance.exception.InvalidCredentialsException;
import com.example.personalfinance.model.*;
import com.example.personalfinance.repository.AccountRepository;
import com.example.personalfinance.repository.TimoWalletLinkRepository;
import com.example.personalfinance.repository.UserRepository;
import com.example.personalfinance.security.CassoSignatureVerifier;
import com.example.personalfinance.security.TimoCredentialEncryption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

// Điều phối liên kết từ Hồ sơ và ghi sổ ví khi Casso gửi webhook.
@Service
public class TimoWalletService {
    // Nối tiền tố này với UUID của liên kết để tạo đường dẫn riêng.
    public static final String WEBHOOK_PATH = "/api/webhooks/casso";

    // Đọc danh tính người dùng từ phiên đăng nhập của Finance.
    private final CurrentUserService currentUserService;
    // Khóa bản ghi người dùng trong lúc tạo hoặc cập nhật liên kết.
    private final UserRepository users;
    // Tạo bản ghi ví thuộc danh sách tài khoản của Finance.
    private final AccountRepository accounts;
    // Đọc và lưu mối liên hệ giữa người dùng, ví Finance và UUID webhook.
    private final TimoWalletLinkRepository links;
    // Mã hóa hoặc giải mã thông tin lưu ở cơ sở dữ liệu.
    private final TimoCredentialEncryption encryption;
    // Tính lại và đối chiếu chữ ký do Casso gửi.
    private final CassoSignatureVerifier verifier;
    private final TransactionService transactions;
    private final String devEmail;
    private final String devMomoPhone;
    private final TransferService transferService;
    private final ApplicationEventPublisher eventPublisher;

    // Spring truyền các thành phần trên vào khi khởi tạo service.
    public TimoWalletService(CurrentUserService currentUserService, UserRepository users,
                             AccountRepository accounts, TimoWalletLinkRepository links,
                             TimoCredentialEncryption encryption, CassoSignatureVerifier verifier,
                             TransactionService transactions, @Value("${CASSO_TRANSFER_OWNER_EMAIL:}") String devEmail,
                             @Value("${CASSO_MOMO_PHONE:}") String devMomoPhone, TransferService transferService,
                             ApplicationEventPublisher eventPublisher) {
        this.currentUserService = currentUserService;
        this.users = users;
        this.accounts = accounts;
        this.links = links;
        this.encryption = encryption;
        this.verifier = verifier;
        this.transactions = transactions;
        this.transferService = transferService;
        this.eventPublisher = eventPublisher;
        this.devEmail = devEmail;
        this.devMomoPhone = devMomoPhone;
    }

    // Đọc liên kết và dữ liệu ví trong cùng một giao dịch chỉ đọc.
    @Transactional(readOnly = true)
    public Optional<TimoWalletResponse> getCurrentWallet() {
        // Tra theo ID của phiên hiện tại. Nếu tìm thấy, chuyển sang dữ liệu hiển thị cho hồ sơ.
        return links.findById(currentUserService.getCurrentUser().getId()).map(this::toResponse);
    }

    // Lưu ví và liên kết cùng một giao dịch để cả hai được ghi hoặc hoàn tác cùng nhau.
    @Transactional
    public TimoWalletResponse linkCurrentWallet(String accountNumber, String webhookSecret) {
        // Lấy danh tính đã xác thực ở đầu request, gồm ID và phiên bản phiên đăng nhập.
        User principal = currentUserService.getCurrentUser();
        // Khoá người dùng để hai lần bấm liên kết đồng thời chỉ tạo một ví.
        User owner = users.lockById(principal.getId())
                // Đọc lại sau khi khóa để kiểm tra tài khoản còn hoạt động và phiên còn hiệu lực.
                .filter(user -> user.isActive() && Objects.equals(user.getSessionVersion(), principal.getSessionVersion()))
                // Dừng trước khi ghi dữ liệu nếu không tìm thấy người dùng hợp lệ.
                .orElseThrow(() -> new InvalidCredentialsException("Không thể xác thực người dùng."));
        // Dùng liên kết cũ nếu có. orElseGet chỉ tạo ví ngân hàng số dư 0 ở lần liên kết đầu.
        TimoWalletLink link = links.findById(owner.getId()).orElseGet(() -> new TimoWalletLink(
                accounts.save(new Account("Timo", AccountType.BANK.name(), BigDecimal.ZERO, owner))));

        // Ghép số tài khoản và khóa ký bằng ký tự xuống dòng rồi mã hóa trước khi lưu.
        link.updateCredentials(encryption.encrypt(link.getWebhookId(), accountNumber + "\n" + webhookSecret));
        // Lưu liên kết với thông tin mới rồi trả lại phần dữ liệu an toàn cho trang Hồ sơ.
        return toResponse(links.save(link));
    }

    // Giữ khóa liên kết đến khi ghi sổ xong để hai lần gửi cùng ID không bị tính hai lần.
    @Transactional
    public void recordWebhook(UUID webhookId, String signature, Map<String, Object> body) {
        // UUID trong URL xác định bản ghi liên kết và khóa Casso cần dùng.
        TimoWalletLink link = links.findForUpdateByWebhookId(webhookId)
                // Trả 401 khi địa chỉ webhook không thuộc một liên kết đã lưu.
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        // Giải mã để lấy khóa ký của riêng liên kết này.
        Credentials credentials = readCredentials(link);
        // Đối chiếu chữ ký nhận được với chữ ký Finance tính từ body và khóa vừa đọc.
        if (!verifier.isValid(signature, body, credentials.signingKey())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        // Sau khi xác thực chữ ký mới lấy ví và kiểm tra trạng thái người sở hữu.
        Account account = link.getAccount();
        // Dừng bằng 403 nếu ví đã lưu trữ hoặc chủ ví đã ngừng hoạt động.
        if (account.getStatus() != AccountStatus.ACTIVE || !account.getUser().isActive()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        if (!Integer.valueOf(0).equals(body.get("error"))
                || !(body.get("data") instanceof Map<?, ?> data)
                || !(data.get("id") instanceof Number rawId)
                || !(data.get("amount") instanceof Number rawAmount)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dữ liệu giao dịch Casso không hợp lệ.");
        }

        long cassoId;
        BigDecimal signedAmount;
        try {
            // ID phải là số nguyên và số tiền phải biểu diễn được bằng BigDecimal.
            cassoId = new BigDecimal(rawId.toString()).longValueExact();
            signedAmount = new BigDecimal(rawAmount.toString());
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID hoặc số tiền Casso không hợp lệ.", exception);
        }
        if (cassoId < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID giao dịch Casso không hợp lệ.");
        }
        // ID 0 là nút Gọi thử của Casso. Xác nhận đã nhận được mà không ghi sổ.
        if (cassoId == 0) {
            return;
        }
        if (!credentials.accountNumber().equals(data.get("accountNumber"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Giao dịch không thuộc tài khoản Timo đã liên kết.");
        }
        int sign = signedAmount.signum();
        if (sign == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số tiền Casso phải khác 0.");
        }
        TransactionType type = sign < 0 ? TransactionType.EXPENSE : TransactionType.INCOME;
        BigDecimal amount = signedAmount.abs().stripTrailingZeros();
        // Cột số tiền có 17 chữ số phần nguyên và tối đa 2 chữ số phần thập phân.
        if (amount.scale() > 2 || (long) amount.precision() - amount.scale() > 17) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số tiền Casso vượt giới hạn của sổ giao dịch.");
        }
        String note = transactionNote(data.get("description"));
        LocalDateTime dateTime = transactionDate(data.get("transactionDateTime"));

        // Cùng ID Casso chỉ ghi một lần, kể cả khi quy tắc phân loại đã thay đổi.
        if (transactions.hasRecordedTimoTransaction(account.getId(), cassoId)
                || transferService.hasRecordedTimoTransfer(account.getId(), cassoId)) {
            return;
        }

        String walletName = devEmail.equals(account.getUser().getEmail()) ? transferWalletName(note, type) : null;
        if (walletName == null) {
            transactions.recordTimoTransaction(account, cassoId, amount, type, note, dateTime);
            // Phát sự kiện sau khi ghi khoản chi. Listener sẽ đợi database commit.
            if (type == TransactionType.EXPENSE) {
                publishMail(
                        account.getUser(),
                        "Thông báo thanh toán | Finance",
                        "Ví " + account.getName() + " vừa ghi nhận khoản chi "
                                + formatAmount(amount) + ".");
            }
            return;
        }

        List<Account> matchingWallets = accounts.findByUserIdAndStatusAndName(
                account.getUser().getId(), AccountStatus.ACTIVE, walletName);
        // Trả 409 để Casso có thể gửi lại sau khi có đúng một ví đối ứng đang hoạt động.
        if (matchingWallets.size() != 1 || matchingWallets.getFirst().getId().equals(account.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Không xác định được ví chuyển tiền " + walletName + ".");
        }
        Account otherWallet = matchingWallets.getFirst();
        Account fromAccount = sign < 0 ? account : otherWallet;
        Account toAccount = sign < 0 ? otherWallet : account;
        transferService.recordTimoTransfer(fromAccount, toAccount, amount, dateTime, note, cassoId);
        publishMail(account.getUser(), "Thông báo chuyển tiền | Finance",
                "Đã chuyển " + formatAmount(amount) + " từ "
                        + fromAccount.getName() + " sang " + toAccount.getName() + ".");
    }

    private void publishMail(User owner, String subject, String text) {
        if (owner.getEmailVerifiedAt() != null) {
            eventPublisher.publishEvent(new LinkedWalletMailEvent(owner.getEmail(), subject, text));
        }
    }

    private String formatAmount(BigDecimal amount) {
        return NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(amount) + " đ";
    }

    private String transferWalletName(String note, TransactionType type) {
        if (note == null) {
            return null;
        }
        if ("Msb".equals(note)) {
            return "Msb";
        }
        // Mẫu MoMo cần số ví và mã đúng chiều tiền. Tên ví đứng riêng là nhãn chuyển tiền đã quy ước.
        String marker = type == TransactionType.EXPENSE ? ";NAP;" : ";RUT;";
        boolean matchesMomoDescription = !devMomoPhone.isBlank()
                && note.contains(devMomoPhone) && note.contains(marker);
        return "Momo".equals(note) || matchesMomoDescription ? "Momo" : null;
    }

    private LocalDateTime transactionDate(Object value) {
        if (value instanceof String date) {
            try {
                // Casso gửi giờ địa phương hoặc chỉ gửi ngày tùy dữ liệu ngân hàng cung cấp.
                return date.length() == 10 ? LocalDate.parse(date).atStartOfDay()
                        : LocalDateTime.parse(date.replace(' ', 'T'));
            } catch (DateTimeParseException exception) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ngày giao dịch Casso không hợp lệ.", exception);
            }
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thiếu ngày giao dịch Casso.");
    }

    private String transactionNote(Object value) {
        if (!(value instanceof String note) || note.isBlank()) {
            return null;
        }
        // Giới hạn theo cột ghi chú và giữ nguyên ký tự Unicode tại điểm cắt.
        if (note.length() > 255) {
            int end = Character.isHighSurrogate(note.charAt(254)) ? 254 : 255;
            return note.substring(0, end);
        }
        return note;
    }

    // Chuyển entity lưu trữ thành dữ liệu mà frontend được phép hiển thị.
    private TimoWalletResponse toResponse(TimoWalletLink link) {
        Account account = link.getAccount();
        String accountNumber = readCredentials(link).accountNumber();
        // Ví dụ 000123456789 chỉ xuất hiện trên Hồ sơ dưới dạng bốn số cuối 6789.
        return new TimoWalletResponse(account.getId(),
                accountNumber.substring(accountNumber.length() - 4), WEBHOOK_PATH + "/" + link.getWebhookId());
    }

    private Credentials readCredentials(TimoWalletLink link) {
        // Giải mã bằng đúng UUID đã dùng khi lưu và tách hai giá trị tại ký tự xuống dòng đầu tiên.
        String[] parts = encryption.decrypt(link.getWebhookId(), link.getEncryptedCredentials()).split("\n", 2);
        // Phần đầu là số tài khoản, phần sau là khóa ký.
        return new Credentials(parts[0], parts[1]);
    }

    // Gom hai giá trị đã giải mã để service sử dụng trong bộ nhớ.
    private record Credentials(String accountNumber, String signingKey) {
    }
}
