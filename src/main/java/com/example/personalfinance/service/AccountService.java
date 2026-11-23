package com.example.personalfinance.service;

import com.example.personalfinance.exception.ForbiddenException;
import com.example.personalfinance.exception.NotFoundException;
import com.example.personalfinance.model.Account;
import com.example.personalfinance.model.AccountStatus;
import com.example.personalfinance.model.AccountType;
import com.example.personalfinance.model.User;
import com.example.personalfinance.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Service
public class AccountService {
    private final CurrentUserService currentUserService;
    // Dùng để kiểm tra ví có đang được liên kết với Timo.
    private final TimoWalletLinkRepository timoWalletLinks;
    private final TransactionRepository transactionRepository;
    private final RecurringTransactionRepository recurringTransactionRepository;
    private final TransferRepository transferRepository;
    private final DebtPaymentRepository debtPaymentRepository;

    public AccountService(AccountRepository accountRepository,
                          TimoWalletLinkRepository timoWalletLinks,
                          CurrentUserService currentUserService,
                          TransactionRepository transactionRepository,
                          RecurringTransactionRepository recurringTransactionRepository, TransferRepository transferRepository, DebtPaymentRepository debtPaymentRepository) {
        this.accountRepository = accountRepository;
        this.timoWalletLinks = timoWalletLinks;
        this.currentUserService = currentUserService;
        this.transactionRepository = transactionRepository;
        this.recurringTransactionRepository = recurringTransactionRepository;
        this.transferRepository = transferRepository;
        this.debtPaymentRepository = debtPaymentRepository;
    }

    private final AccountRepository accountRepository;

    private Account getOwnedAccountById(int id) {
        User currentUser = currentUserService.getCurrentUser();
        Optional<Account> account = accountRepository.findById(id);
        if (account.isEmpty()) throw new NotFoundException(id);
        if (account.get().getUser().getId() != currentUser.getId())
            throw new ForbiddenException("Không có quyền truy cập.");
        return account.get();
    }

    public Account createAccount(String name, AccountType type, BigDecimal openingBalance) {
        User user = currentUserService.getCurrentUser();
        Account account = new Account(name, type.name(), openingBalance, user);
        return accountRepository.save(account);
    }

    @Transactional
    public Account updateAccountById(int id, String name) {
        Account account = getOwnedAccountById(id);
        account.setName(name);
        return accountRepository.save(account);
    }

    @Transactional
    public List<Account> getAllAccounts(boolean includeArchived) {
        User currentUser = currentUserService.getCurrentUser();
        return includeArchived ? accountRepository.findByUserId(currentUser.getId())
                : accountRepository.findByUserIdAndStatus(currentUser.getId(), AccountStatus.ACTIVE);
    }

    public Account getAccountById(int id) {
        return getOwnedAccountById(id);
    }

    public Account getActiveAccountById(int id) {
        Account account = getOwnedAccountById(id);
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new IllegalArgumentException("Không thể thực hiện giao dịch với tài khoản đã lưu trữ.");
        }
        return account;
    }

    @Transactional
    public void deleteAccountById(int id) {
        Account account = getOwnedAccountById(id);
        // Bảo vệ ví mà webhook đang trỏ tới để liên kết vẫn có đích hợp lệ.
        if (timoWalletLinks.existsByAccountId(id)) {
            throw new IllegalArgumentException("Không thể xoá ví Timo đã liên kết.");
        }
        if (transactionRepository.existsByAccountId(id))
            throw new IllegalArgumentException("Không được xóa tài khoản đã có giao dịch.");
        if (recurringTransactionRepository.existsByAccountId(id))
            throw new IllegalArgumentException("Không được xóa tài khoản đang được dùng bởi giao dịch định kỳ.");
        if (transferRepository.existsByFromAccountIdOrToAccountId(id, id))
            throw new IllegalArgumentException("Không được xóa tài khoản đã có giao dịch chuyển tiền.");
        if (debtPaymentRepository.existsByAccountId(id))
            throw new IllegalArgumentException("Không được xóa tài khoản đã có thanh toán nợ.");
        accountRepository.delete(account);
    }

    @Transactional
    public void archiveAccountById(int id) {
        Account account = getAccountById(id);
        account.archive();
        recurringTransactionRepository.findByAccountIdAndActiveTrue(id)
                .forEach(recurringTransaction -> recurringTransaction.setActive(false));
        accountRepository.save(account);
    }

    @Transactional
    public void activateAccountById(int id) {
        Account account = getAccountById(id);
        account.activate();
        accountRepository.save(account);
    }


    // Đình chỉ
//    @Transactional
//    private List<Account> getAccountsByUserId(int userId) {
//        userService.getUserById(userId);
//        return accountRepository.findByUserId(userId);
//    }
}
