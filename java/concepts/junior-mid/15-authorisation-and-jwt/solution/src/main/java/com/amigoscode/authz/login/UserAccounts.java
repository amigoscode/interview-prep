package com.amigoscode.authz.login;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The app_user table: username, bcrypt hash, merchant, roles. */
@Repository
public class UserAccounts {

    public record UserAccount(String username, String passwordHash, String merchantId, List<String> roles) {
    }

    private final JdbcTemplate jdbc;

    public UserAccounts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserAccount> find(String username) {
        return jdbc.query("select username, password_hash, merchant_id, roles from app_user where username = ?",
                        (row, n) -> new UserAccount(row.getString(1), row.getString(2), row.getString(3),
                                Arrays.stream(row.getString(4).split(",")).map(String::strip).toList()),
                        username)
                .stream().findFirst();
    }
}
