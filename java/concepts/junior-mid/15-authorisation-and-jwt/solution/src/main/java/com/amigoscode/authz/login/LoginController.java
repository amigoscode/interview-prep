package com.amigoscode.authz.login;

import com.amigoscode.authz.login.UserAccounts.UserAccount;
import com.amigoscode.authz.security.TokenService;
import com.amigoscode.authz.security.TokenService.IssuedToken;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /login {"username":"alice","password":"password"} returns a token. The only endpoint that
 * needs no token. In a real system this is the identity provider's login page, not your API.
 */
@RestController
public class LoginController {

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    public record LoginResponse(String token, String tokenType, Instant expiresAt) {
    }

    private final UserAccounts users;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokens;

    public LoginController(UserAccounts users, PasswordEncoder passwordEncoder, TokenService tokens) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        UserAccount user = users.find(request.username())
                .filter(account -> passwordEncoder.matches(request.password(), account.passwordHash()))
                .orElseThrow(BadLoginException::new);
        IssuedToken token = tokens.issue(user.username(), user.merchantId(), user.roles());
        return new LoginResponse(token.value(), "Bearer", token.expiresAt());
    }
}
