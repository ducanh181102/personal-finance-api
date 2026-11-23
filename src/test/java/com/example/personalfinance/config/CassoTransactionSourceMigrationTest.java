package com.example.personalfinance.config;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CassoTransactionSourceMigrationTest {
    @Test
    void extendsTheOldSourceCheckAndKeepsExistingRows() {
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID(), "sa", "", true);
        try {
            JdbcTemplate db = new JdbcTemplate(dataSource);
            // Dùng ràng buộc nguồn do Hibernate sinh trước khi thêm CASSO.
            db.execute("""
                    create table transactions (
                        source varchar(30) not null check (source in ('MANUAL', 'DEBT_PAYMENT',
                            'DEBT_PAYMENT_REVERSAL', 'RECURRING')),
                        amount decimal(19,2) not null check (amount > 0)
                    )
                    """);
            db.update("insert into transactions values ('MANUAL', 100)");
            assertThrows(DataIntegrityViolationException.class,
                    () -> db.update("insert into transactions values ('CASSO', 20)"));

            CassoTransactionSourceMigration migration = new CassoTransactionSourceMigration(db);
            migration.run(null);
            migration.run(null);
            db.update("insert into transactions values ('CASSO', 20)");
            assertEquals(List.of("CASSO", "MANUAL"), db.queryForList(
                    "select source from transactions order by source", String.class));
            assertThrows(DataIntegrityViolationException.class,
                    () -> db.update("insert into transactions values ('UNKNOWN', 20)"));
            assertThrows(DataIntegrityViolationException.class,
                    () -> db.update("insert into transactions values ('CASSO', -20)"));
        } finally {
            dataSource.destroy();
        }
    }
}
