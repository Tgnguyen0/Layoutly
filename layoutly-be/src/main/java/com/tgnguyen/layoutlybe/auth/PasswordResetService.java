package com.tgnguyen.layoutlybe.auth;

import com.tgnguyen.layoutlybe.exception.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

@Service
public class PasswordResetService {
    private static final Duration TTL = Duration.ofMinutes(30);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository users;
    private final PasswordResetTokenRepository tokens;
    private final AuthService auth;
    private final MailService mail;
    private final String baseUrl;

    public PasswordResetService(UserRepository users,
            PasswordResetTokenRepository tokens,
            AuthService auth,
            MailService mail,
            @Value("${layoutly.app.base-url}") String baseUrl) {
        this.users = users;
        this.tokens = tokens;
        this.auth = auth;
        this.mail = mail;
        this.baseUrl = baseUrl;
    }

    @Transactional
    public void request(String email) {
        tokens.deleteExpired(Instant.now());
        users.findByEmail(AuthService.normalizeEmail(email)).ifPresent(user -> {
            tokens.deleteByUserId(user.getId()); // mỗi user chỉ giữ 1 token
            byte[] raw = new byte[32];
            RANDOM.nextBytes(raw);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
            tokens.save(new PasswordResetToken(AuthService.sha256Hex(token), user.getId(), Instant.now().plus(TTL)));
            mail.sendResetLink(user.getEmail(), baseUrl + "/#/reset-password?token=" + token);
        });
    }

    @Transactional
    public void confirm(String token, String newPassword) {
        if (token == null || token.isBlank() || token.length() > 100)
            throw invalid();
        String hash = AuthService.sha256Hex(token);
        if (tokens.markUsed(hash, Instant.now()) != 1)
            throw invalid();
        UUID userId = tokens.findByTokenHash(hash).orElseThrow(this::invalid).getUserId();
        UserAccount user = users.findById(userId).orElseThrow(this::invalid);
        auth.setPassword(user, newPassword); // ném 400 nếu mật khẩu yếu → rollback, token chưa bị đốt
    }

    private ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "Liên kết không hợp lệ hoặc đã hết hạn.");
    }
}