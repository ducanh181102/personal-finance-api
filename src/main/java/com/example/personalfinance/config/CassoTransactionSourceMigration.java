package com.example.personalfinance.config;

import com.example.personalfinance.model.TransactionSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

@Component
class CassoTransactionSourceMigration implements ApplicationRunner {
    private final JdbcTemplate database;

    CassoTransactionSourceMigration(JdbcTemplate database) {
        this.database = database;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        // Hibernate thêm cột mới nhưng giữ CHECK của cột source từ database H2 cũ.
        List<String> legacyChecks = database.queryForList("""
                select checks.constraint_name
                from information_schema.table_constraints constraints
                join information_schema.check_constraints checks
                  using (constraint_catalog, constraint_schema, constraint_name)
                where constraints.table_schema = current_schema
                  and constraints.table_name = 'TRANSACTIONS'
                  and checks.check_clause like '"SOURCE" IN(%'
                  and checks.check_clause not like '%''CASSO''%'
                """, String.class);
        if (legacyChecks.isEmpty()) {
            return;
        }

        // Thêm ràng buộc mới trước khi gỡ ràng buộc cũ để giữ kiểm tra dữ liệu trong lúc nâng cấp.
        String allowed = Arrays.stream(TransactionSource.values())
                .map(source -> "'" + source.name() + "'")
                .collect(Collectors.joining(", "));
        database.execute("alter table transactions add constraint if not exists ck_transactions_source_casso "
                + "check (source in (" + allowed + "))");
        for (String check : legacyChecks) {
            database.execute("alter table transactions drop constraint \"" + check.replace("\"", "\"\"") + "\"");
        }
    }
}
