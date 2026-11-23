package com.example.personalfinance.repository;

import com.example.personalfinance.model.Transfer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface TransferRepository extends JpaRepository<Transfer, Integer> {
    List<Transfer> findByFromAccountUserId(int id);
    List<Transfer> findByFromAccountIdAndFromAccountUserId(int fromAccountId, int userId);
    List<Transfer> findByToAccountIdAndToAccountUserId(int fromAccountId, int userId);
    boolean existsByFromAccountIdOrToAccountId(int fromAccountId, int toAccountId);

    @Query("""
            select case when count(t) > 0 then true else false end
            from Transfer t
            where t.cassoTransferId = :cassoId
              and (t.fromAccount.id = :accountId or t.toAccount.id = :accountId)
            """)
    boolean existsByTimoAccountAndCassoId(int accountId, long cassoId);
}
