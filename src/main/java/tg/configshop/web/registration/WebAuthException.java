package tg.configshop.web.registration;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class WebAuthException extends RuntimeException {
    private final HttpStatus status;
    private final String error;
    private Long retryAfterSeconds;

    public WebAuthException(HttpStatus status, String error, String message) {
        super(message);
        this.status = status;
        this.error = error;
    }

    static WebAuthException emailTaken() {
        return new WebAuthException(HttpStatus.CONFLICT, "email_already_registered", "Этот email уже зарегистрирован.");
    }

    WebAuthException retryAfter(long seconds) {
        this.retryAfterSeconds = seconds;
        return this;
    }

    static WebAuthException emailNotConfirmed() {
        return new WebAuthException(HttpStatus.CONFLICT, "email_not_confirmed",
                "Регистрация уже начата. Подтвердите почту по ссылке из письма.");
    }

    static WebAuthException invalidConfirmationToken() {
        return new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_confirmation_token",
                "Ссылка подтверждения недействительна или срок её действия истёк.");
    }

    static WebAuthException confirmationCooldown() {
        return new WebAuthException(HttpStatus.TOO_MANY_REQUESTS, "confirmation_cooldown",
                "Подождите немного перед повторной отправкой письма.");
    }
}
