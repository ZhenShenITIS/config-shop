package tg.configshop.web.registration;

import lombok.RequiredArgsConstructor;
import tg.configshop.services.AttemptLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class RegistrationRateLimiter {
    private final AttemptLimiter attempts;

    public void register(String address) {
        consume("register:" + address, 5, Duration.ofHours(1));
    }

    public void resend(String address) {
        consume("resend:" + address, 10, Duration.ofHours(1));
    }

    public void confirm(String address) {
        consume("confirm:" + address, 30, Duration.ofMinutes(1));
    }

    public void login(String address) {
        consume("login:" + address, 30, Duration.ofMinutes(1));
    }

    public void forgotPassword(String address) {
        consume("forgot-password:" + address, 10, Duration.ofHours(1));
    }

    public void resetPassword(String address) {
        consume("reset-password:" + address, 30, Duration.ofMinutes(1));
    }

    public void issueTelegramCode(UUID webUserId) {
        consume("issue-telegram-code:" + webUserId, 10, Duration.ofMinutes(1));
    }

    private void consume(String key, int capacity, Duration period) {
        if (attempts.exceeded(key, capacity, period)) {
            throw new WebAuthException(HttpStatus.TOO_MANY_REQUESTS, "rate_limit_exceeded",
                    "Слишком много запросов. Попробуйте позже.");
        }
    }
}
