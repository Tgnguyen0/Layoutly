package com.tgnguyen.layoutlybe.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.List;
import java.util.Map;

@Component
public class MailService {
    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private final WebClient http = WebClient.builder().baseUrl("https://api.resend.com").build();
    private final String apiKey;
    private final String from;
    private final boolean logLinks;

    public MailService(@Value("${layoutly.mail.resend-api-key:}") String apiKey,
            @Value("${layoutly.mail.from:}") String from,
            @Value("${layoutly.mail.log-links:false}") boolean logLinks) {
        this.apiKey = apiKey;
        this.from = from;
        this.logLinks = logLinks;
    }

    public boolean isConfigured() {
        return logLinks || (!apiKey.isBlank() && !from.isBlank());
    }

    public void sendResetLink(String to, String link) {
        if (logLinks) {
            log.info("[DEV] Link đặt lại mật khẩu: {}", link);
            return;
        }
        Map<String, Object> body = Map.of("from", from, "to", List.of(to),
                "subject", "Đặt lại mật khẩu Layoutly",
                "html", "<p>Bạn vừa yêu cầu đặt lại mật khẩu. Liên kết có hiệu lực 30 phút:</p>"
                        + "<p><a href=\"" + link + "\">Đặt mật khẩu mới</a></p>"
                        + "<p>Nếu không phải bạn, hãy bỏ qua email này.</p>");
        http.post().uri("/emails").header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .bodyValue(body).retrieve().toBodilessEntity()
                .subscribe(r -> {
                }, e -> log.warn("Gửi email đặt lại mật khẩu thất bại: {}", e.getMessage()));
    }
}