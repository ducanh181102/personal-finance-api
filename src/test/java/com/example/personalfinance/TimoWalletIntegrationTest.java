package com.example.personalfinance;

import com.example.personalfinance.model.Account;
import com.example.personalfinance.model.AccountType;
import com.example.personalfinance.model.Category;
import com.example.personalfinance.model.Transaction;
import com.example.personalfinance.model.TransactionSource;
import com.example.personalfinance.model.TransactionType;
import com.example.personalfinance.model.Transfer;
import com.example.personalfinance.model.User;
import com.example.personalfinance.repository.AccountRepository;
import com.example.personalfinance.repository.CategoryRepository;
import com.example.personalfinance.repository.TimoWalletLinkRepository;
import com.example.personalfinance.repository.TransactionRepository;
import com.example.personalfinance.repository.TransferRepository;
import com.example.personalfinance.repository.UserRepository;
import com.example.personalfinance.security.JwtService;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Chạy backend đầy đủ trên H2 trong bộ nhớ với một khóa mã hóa dành riêng cho test.
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:timo-wallet-test",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "CASSO_LINK_ENCRYPTION_KEY=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
        "CASSO_TRANSFER_OWNER_EMAIL=" + TimoWalletIntegrationTest.TRANSFER_OWNER_EMAIL,
        "CASSO_MOMO_PHONE=" + TimoWalletIntegrationTest.MOMO_PHONE,
        "app.password-reset.from=finance-notify@example.invalid"
})
// MockMvc gọi controller qua HTTP giả lập. Mỗi test dùng dữ liệu được hoàn tác sau khi chạy.
@AutoConfigureMockMvc
@Transactional
class TimoWalletIntegrationTest {
    private static final String LINK_API = "/api/users/me/timo-wallet";
    // Số tài khoản giả có số 0 ở đầu để kiểm tra việc giữ nguyên chuỗi.
    private static final String BANK_ACCOUNT = "000123456789";
    private static final String TEST_KEY = "timo-test-signing-key";
    private static final String DEFAULT_NOTE = "chuyen tien qua Timo";
    static final String TRANSFER_OWNER_EMAIL = "momo-test@example.invalid";
    static final String MOMO_PHONE = "0900000000";

    // Dùng HTTP giả lập, kho dữ liệu và công cụ tạo JWT/đọc JSON của ứng dụng.
    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @Autowired private AccountRepository accounts;
    @Autowired private CategoryRepository categories;
    @Autowired private TimoWalletLinkRepository links;
    @Autowired private TransactionRepository transactions;
    @Autowired private TransferRepository transfers;
    @Autowired private JwtService jwtService;
    @Autowired private JsonMapper mapper;
    @MockitoBean private JavaMailSender mail;

    private User alice;
    private User bob;

    @BeforeEach
    void prepareUsers() {
        // Tạo hai người để kiểm tra Finance tách ví của từng chủ sở hữu.
        alice = users.save(new User("Alice", "alice-" + UUID.randomUUID() + "@example.com", "test-password-hash"));
        bob = users.save(new User("Bob", "bob-" + UUID.randomUUID() + "@example.com", "test-password-hash"));
    }

    @Test
    void createsOneOwnedSystemWalletAndHidesBankCredentials() throws Exception {
        // Khách nhận 401, còn người dùng đã đăng nhập thấy trạng thái chưa liên kết.
        mvc.perform(get(LINK_API)).andExpect(status().isUnauthorized());
        mvc.perform(get(LINK_API).header(HttpHeaders.AUTHORIZATION, token(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.wallet").isEmpty());

        // Lưu hai lần với khóa ký khác nhau vẫn trả cùng ví và địa chỉ webhook.
        JsonNode first = link(alice, TEST_KEY);
        JsonNode second = link(alice, "updated-signing-key");
        assertEquals(first, second);
        int walletId = first.get("accountId").asInt();
        assertEquals(1, accounts.findByUserId(alice.getId()).size());
        // Kiểm tra chuỗi lưu trong cơ sở dữ liệu không hiện nguyên văn hai giá trị bí mật.
        String stored = links.findById(alice.getId()).orElseThrow().getEncryptedCredentials();
        assertFalse(stored.contains(BANK_ACCOUNT));
        assertFalse(stored.contains("updated-signing-key"));

        // Alice mở được ví Timo loại BANK, còn API từ chối xóa ví đang liên kết.
        mvc.perform(get("/api/accounts/" + walletId).header(HttpHeaders.AUTHORIZATION, token(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Timo"))
                .andExpect(jsonPath("$.type").value("BANK"));
        mvc.perform(delete("/api/accounts/" + walletId).header(HttpHeaders.AUTHORIZATION, token(alice)))
                .andExpect(status().isBadRequest());
        // Bob thấy hồ sơ của chính mình và bị chặn khi mở ví của Alice.
        mvc.perform(get(LINK_API).header(HttpHeaders.AUTHORIZATION, token(bob)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.wallet").isEmpty());
        mvc.perform(get("/api/accounts/" + walletId).header(HttpHeaders.AUTHORIZATION, token(bob)))
                .andExpect(status().isForbidden());
    }

    @Test
    void scopesEachWebhookToItsOwnKeyAndBankAccount() throws Exception {
        // Hai người dùng được cấp hai địa chỉ webhook và hai ví Finance riêng.
        JsonNode aliceWallet = link(alice, TEST_KEY);
        JsonNode bobWallet = link(bob, "different-signing-key");
        String aliceWebhook = aliceWallet.get("webhookPath").asString();
        String bobWebhook = bobWallet.get("webhookPath").asString();
        assertNotEquals(aliceWebhook, bobWebhook);
        assertNotEquals(aliceWallet.get("accountId"), bobWallet.get("accountId"));

        // Request thử có chữ ký đúng nhận 200.
        webhook(aliceWebhook, TEST_KEY, BANK_ACCOUNT, 0, 20000)
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        // Đúng định dạng nhưng dùng khóa của liên kết khác sẽ nhận 401.
        webhook(bobWebhook, TEST_KEY, BANK_ACCOUNT, 12, -20000).andExpect(status().isUnauthorized());
        // Chữ ký đúng nhưng giao dịch thuộc số tài khoản khác sẽ nhận 403.
        webhook(aliceWebhook, TEST_KEY, "111111111111", 12, -20000).andExpect(status().isForbidden());
        // Webhook tiền vào hợp lệ ghi một khoản thu vào đúng ví của Alice.
        webhook(aliceWebhook, TEST_KEY, BANK_ACCOUNT, 13, 20000)
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        int walletId = aliceWallet.get("accountId").asInt();
        List<Transaction> posted = transactions.findByAccountId(walletId);
        assertEquals(1, posted.size());
        Transaction income = posted.getFirst();
        assertEquals(TransactionType.INCOME, income.getType());
        assertEquals(TransactionSource.CASSO, income.getSource());
        assertEquals(0, BigDecimal.valueOf(20000).compareTo(income.getAmount()));
        assertEquals("THU QUA TIMO", income.getCategory().getName());
        assertEquals(0, transactions.findByAccountId(bobWallet.get("accountId").asInt()).size());
    }

    @Test
    void recordsExpenseOnceAndUpdatesWalletBalance() throws Exception {
        JsonNode wallet = link(alice, TEST_KEY);
        String path = wallet.get("webhookPath").asString();
        int walletId = wallet.get("accountId").asInt();

        // Payload sai ngày trả 400. Casso vẫn có thể gửi lại cùng ID sau khi sửa.
        webhook(path, TEST_KEY, BANK_ACCOUNT, 12, -20000, "2026-02-30")
                .andExpect(status().isBadRequest());
        assertEquals(0, transactions.findByAccountId(walletId).size());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 12, -20000)
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        webhook(path, TEST_KEY, BANK_ACCOUNT, 12, -20000)
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));

        List<Transaction> posted = transactions.findByAccountId(walletId);
        assertEquals(1, posted.size());
        Transaction expense = posted.getFirst();
        assertEquals(TransactionType.EXPENSE, expense.getType());
        assertEquals(TransactionSource.CASSO, expense.getSource());
        assertEquals(0, BigDecimal.valueOf(20000).compareTo(expense.getAmount()));
        assertEquals(LocalDateTime.of(2026, 11, 20, 15, 30, 10), expense.getTransactionDate());
        assertEquals(DEFAULT_NOTE, expense.getNote());
        assertEquals("CHI QUA TIMO", expense.getCategory().getName());
        assertEquals(alice.getId(), expense.getCategory().getUser().getId());
        mvc.perform(get("/api/accounts/" + walletId + "/balance").header(HttpHeaders.AUTHORIZATION, token(alice)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.currentBalance").value(-20000));
        mvc.perform(delete("/api/transactions/" + expense.getId()).header(HttpHeaders.AUTHORIZATION, token(alice)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void acceptsConcurrentDeliveryWithoutDoublePosting() throws Exception {
        // Các request chạy ở hai transaction thật để kiểm tra khóa của database.
        JsonNode wallet = link(alice, TEST_KEY);
        String path = wallet.get("webhookPath").asString();
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return webhook(path, TEST_KEY, BANK_ACCOUNT, 42, -30000)
                        .andExpect(jsonPath("$.success").value(true)).andReturn().getResponse().getStatus();
            });
            var second = executor.submit(() -> {
                start.await();
                return webhook(path, TEST_KEY, BANK_ACCOUNT, 42, -30000)
                        .andExpect(jsonPath("$.success").value(true)).andReturn().getResponse().getStatus();
            });
            start.countDown();
            assertEquals(200, first.get(10, TimeUnit.SECONDS));
            assertEquals(200, second.get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, transactions.findByAccountId(wallet.get("accountId").asInt()).size());
    }

    @Test
    void keepsOrdinaryNotesInTheLedgerAndRoutesExplicitWalletTransfers() throws Exception {
        User owner = users.save(new User("MoMo test", TRANSFER_OWNER_EMAIL, "test-password-hash"));
        JsonNode wallet = link(owner, TEST_KEY);
        String path = wallet.get("webhookPath").asString();
        int timoId = wallet.get("accountId").asInt();
        Account momo = accounts.save(new Account("Momo", AccountType.E_WALLET.name(), BigDecimal.ZERO, owner));
        Account msb = accounts.save(new Account("Msb", AccountType.BANK.name(), BigDecimal.ZERO, owner));
        String date = "2026-11-20 15:30:10";

        webhook(path, TEST_KEY, BANK_ACCOUNT, 21, -10000, date, MOMO_PHONE + ";NAP;ABC")
                .andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 22, 7000, date, MOMO_PHONE + ";RUT;DEF")
                .andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 22, 7000, date, MOMO_PHONE + ";RUT;DEF")
                .andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 23, -5000, date, "Momo").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 24, 4000, date, "Msb").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 25, -3000, date, "Ghi chu " + MOMO_PHONE)
                .andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 26, -2000, date, "Ghi chu Msb").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 27, 1000, date, MOMO_PHONE + ";NAP;SAI_CHIEU")
                .andExpect(status().isOk());
        // Nếu cách phân loại đổi khi gửi lại, sự kiện vẫn chỉ có một bản ghi.
        webhook(path, TEST_KEY, BANK_ACCOUNT, 25, -3000, date, "Momo").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 21, -10000, date, "Ghi chu thuong").andExpect(status().isOk());

        List<Transfer> posted = transfers.findByFromAccountUserId(owner.getId());
        assertEquals(4, posted.size());
        assertTransfer(posted, timoId, momo.getId(), 10000);
        assertTransfer(posted, momo.getId(), timoId, 7000);
        assertTransfer(posted, timoId, momo.getId(), 5000);
        assertTransfer(posted, msb.getId(), timoId, 4000);
        assertEquals(3, transactions.findByAccountId(timoId).size());
    }

    @Test
    void retriesRecognizedTransfersAfterTheOtherWalletIsAdded() throws Exception {
        User owner = users.save(new User("MoMo test", TRANSFER_OWNER_EMAIL, "test-password-hash"));
        JsonNode wallet = link(owner, TEST_KEY);
        String path = wallet.get("webhookPath").asString();
        String date = "2026-11-20 15:30:10";

        webhook(path, TEST_KEY, BANK_ACCOUNT, 31, -10000, date, "Momo").andExpect(status().isConflict());
        assertEquals(0, transactions.findByAccountId(wallet.get("accountId").asInt()).size());

        accounts.save(new Account("Momo", AccountType.E_WALLET.name(), BigDecimal.ZERO, owner));
        webhook(path, TEST_KEY, BANK_ACCOUNT, 31, -10000, date, "Momo").andExpect(status().isOk());
        assertEquals(1, transfers.findByFromAccountUserId(owner.getId()).size());
    }

    @Test
    void reusesTheOldestActiveCategoryAndHandlesMissingNotes() throws Exception {
        User owner = users.save(new User("MoMo test", TRANSFER_OWNER_EMAIL, "test-password-hash"));
        JsonNode wallet = link(owner, TEST_KEY);
        String path = wallet.get("webhookPath").asString();
        String date = "2026-11-20 15:30:10";
        Category archived = new Category("Cafe", TransactionType.EXPENSE, owner);
        archived.archive();
        categories.save(archived);
        Category first = categories.save(new Category("Cafe", TransactionType.EXPENSE, owner));
        categories.save(new Category("Cafe", TransactionType.EXPENSE, owner));

        webhook(path, TEST_KEY, BANK_ACCOUNT, 51, -15000, date, "Cafe").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 52, -20000, date, "Cafe").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 53, 30000, date, null).andExpect(status().isOk());

        List<Transaction> posted = transactions.findByAccountId(wallet.get("accountId").asInt());
        assertEquals(3, posted.size());
        assertEquals(2, posted.stream().filter(transaction -> transaction.getCategory().getId() == first.getId()).count());
        assertEquals("THU QUA TIMO", posted.stream().filter(transaction -> transaction.getNote() == null)
                .findFirst().orElseThrow().getCategory().getName());
        assertEquals(3, categories.findByUserId(owner.getId()).stream().filter(category -> category.getName().equals("Cafe")).count());
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void sendsIncomeExpenseAndTransferEmailsOnceAfterPostingCommits() throws Exception {
        when(mail.createMimeMessage()).thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
        User owner = new User("MoMo test", TRANSFER_OWNER_EMAIL, "test-password-hash");
        owner.markEmailVerified(Instant.now());
        users.save(owner);
        accounts.save(new Account("Momo", AccountType.E_WALLET.name(), BigDecimal.ZERO, owner));
        JsonNode wallet = link(owner, TEST_KEY);
        String path = wallet.get("webhookPath").asString();
        Account timo = accounts.findById(wallet.get("accountId").asInt()).orElseThrow();
        timo.setName("Timo & <ví> $");
        String unverifiedPath = link(bob, TEST_KEY).get("webhookPath").asString();
        String date = "2026-11-20 15:30:10";

        webhook(path, TEST_KEY, BANK_ACCOUNT, 61, -20000).andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 61, -20000).andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 62, -50000, date, "Momo").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 62, -50000, date, "Momo").andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 63, 10000).andExpect(status().isOk());
        webhook(path, TEST_KEY, BANK_ACCOUNT, 63, 10000).andExpect(status().isOk());
        webhook(unverifiedPath, TEST_KEY, BANK_ACCOUNT, 64, -20000).andExpect(status().isOk());
        webhook(unverifiedPath, TEST_KEY, BANK_ACCOUNT, 66, 15000).andExpect(status().isOk());
        verifyNoInteractions(mail);

        TestTransaction.flagForCommit();
        TestTransaction.end();

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail, timeout(5000).times(3)).send(sent.capture());
        verify(mail, after(200).times(3)).createMimeMessage();
        var messagesBySubject = new HashMap<String, MimeMessage>();
        for (MimeMessage message : sent.getAllValues()) {
            message.saveChanges();
            assertEquals(1, message.getAllRecipients().length);
            assertEquals(TRANSFER_OWNER_EMAIL, message.getAllRecipients()[0].toString());
            assertEquals("finance-notify@example.invalid", message.getFrom()[0].toString());
            messagesBySubject.put(message.getSubject(), message);
        }
        MimeMessage income = messagesBySubject.get("Thông báo khoản thu | Finance");
        MimeMessage expense = messagesBySubject.get("Thông báo thanh toán | Finance");
        MimeMessage transfer = messagesBySubject.get("Thông báo chuyển tiền | Finance");
        assertNotNull(income);
        assertNotNull(expense);
        assertNotNull(transfer);
        assertEquals("Ví Timo & <ví> $ vừa ghi nhận khoản thu 10.000 đ.\nThời gian: 15:30 · 20/11/2026",
                findMailBody(income, "text/plain"));
        assertEquals("Ví Timo & <ví> $ vừa ghi nhận khoản chi 20.000 đ.\nThời gian: 15:30 · 20/11/2026",
                findMailBody(expense, "text/plain"));
        assertEquals("Đã chuyển 50.000 đ từ Timo & <ví> $ sang Momo.\nThời gian: 15:30 · 20/11/2026",
                findMailBody(transfer, "text/plain"));
        String incomeHtml = findMailBody(income, "text/html");
        String expenseHtml = findMailBody(expense, "text/html");
        String transferHtml = findMailBody(transfer, "text/html");
        assertNotNull(incomeHtml);
        assertNotNull(expenseHtml);
        assertNotNull(transferHtml);
        assertTrue(incomeHtml.contains("Đã ghi nhận khoản thu"));
        assertTrue(incomeHtml.contains("10.000 đ"));
        assertTrue(incomeHtml.contains("Ví nhận tiền"));
        assertTrue(expenseHtml.contains("Đã ghi nhận khoản chi"));
        assertTrue(expenseHtml.contains("20.000 đ"));
        assertTrue(expenseHtml.contains("Ví thanh toán"));
        assertTrue(transferHtml.contains("Đã ghi nhận chuyển tiền"));
        assertTrue(transferHtml.contains("50.000 đ"));
        assertTrue(transferHtml.contains(">Momo</p>"));
        for (String html : List.of(incomeHtml, expenseHtml, transferHtml)) {
            assertTrue(html.contains("Timo &amp; &lt;ví&gt; $"));
            assertTrue(html.contains("15:30 · 20/11/2026"));
            assertFalse(html.contains("{{"));
        }
        verifyNoMoreInteractions(mail);
    }

    @Test
    void skipsEmailWhenPostingIsRolledBack() throws Exception {
        alice.markEmailVerified(Instant.now());
        String path = link(alice, TEST_KEY).get("webhookPath").asString();
        webhook(path, TEST_KEY, BANK_ACCOUNT, 65, 20000).andExpect(status().isOk());

        TestTransaction.flagForRollback();
        TestTransaction.end();

        verify(mail, after(200).never()).send(any(MimeMessage.class));
    }

    private String findMailBody(Part part, String type) throws Exception {
        if (part.isMimeType(type)) return (String) part.getContent();
        if (part.isMimeType("multipart/*")) {
            Multipart parts = (Multipart) part.getContent();
            for (int i = 0; i < parts.getCount(); i++) {
                String body = findMailBody(parts.getBodyPart(i), type);
                if (body != null) return body;
            }
        }
        return null;
    }

    private void assertTransfer(List<Transfer> posted, int fromId, int toId, long amount) {
        assertEquals(1, posted.stream().filter(transfer -> transfer.getFromAccount().getId() == fromId
                && transfer.getToAccount().getId() == toId
                && transfer.getAmount().compareTo(BigDecimal.valueOf(amount)) == 0).count());
    }

    private JsonNode link(User user, String key) throws Exception {
        // Mô phỏng JSON mà form Hồ sơ gửi khi bấm lưu.
        String body = """
                {"accountNumber":"%s","webhookSecret":"%s"}
                """.formatted(BANK_ACCOUNT, key);
        // Gửi PUT bằng danh tính của người dùng và kiểm tra thông tin trả về đã được che.
        String response = mvc.perform(put(LINK_API).header(HttpHeaders.AUTHORIZATION, token(user))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.wallet.accountLastFour").value("6789"))
                .andExpect(jsonPath("$.wallet.webhookSecret").doesNotExist())
                .andExpect(jsonPath("$.wallet.accountNumber").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        // Lấy riêng object wallet để các test so sánh ID và URL.
        return mapper.readTree(response).get("wallet");
    }

    private ResultActions webhook(String path, String key, String accountNumber, int id, int amount) throws Exception {
        return webhook(path, key, accountNumber, id, amount, "2026-11-20 15:30:10");
    }

    private ResultActions webhook(String path, String key, String accountNumber, int id, int amount, String date) throws Exception {
        return webhook(path, key, accountNumber, id, amount, date, DEFAULT_NOTE);
    }

    private ResultActions webhook(String path, String key, String accountNumber, int id, int amount, String date,
                                  String note) throws Exception {
        // Sắp xếp các key của payload mẫu theo quy ước ký của Casso.
        String body = ("{\"data\":{\"accountNumber\":\"%s\",\"amount\":%d,"
                + "\"description\":%s,\"id\":%d,\"transactionDateTime\":\"%s\"},\"error\":0}")
                .formatted(accountNumber, amount, mapper.writeValueAsString(note), id, date);
        // Dùng timestamp cố định và tính lại chữ ký mẫu trên chuỗi timestamp + "." + body.
        String timestamp = "1727948258788";
        Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
        String signature = HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
        // Giả lập Casso gửi body và header chữ ký vào địa chỉ người dùng đã cấu hình.
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Casso-Signature", "t=" + timestamp + ",v1=" + signature));
    }

    private String token(User user) {
        // Tạo header Authorization cho các request mô phỏng người dùng đã đăng nhập.
        return "Bearer " + jwtService.generateToken(user);
    }
}
