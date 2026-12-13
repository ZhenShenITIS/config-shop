package tg.configshop.web.registration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tg.configshop.model.EmailConfirmation;
import tg.configshop.model.WebUser;
import tg.configshop.repositories.EmailConfirmationRepository;
import tg.configshop.repositories.RemnawaveSubscriptionRepository;
import tg.configshop.repositories.WebUserRepository;
import tg.configshop.services.AccountService;
import tg.configshop.services.TrialRegistrationService;
import tg.configshop.web.WebTokens;
import tg.configshop.web.dto.ConfirmEmailResponse;
import tg.configshop.web.dto.RegisterRequest;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class WebRegistrationService {
    private static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);
    private final WebUserRepository users;
    private final EmailConfirmationRepository confirmations;
    private final RemnawaveSubscriptionRepository subscriptions;
    private final AccountService accounts;
    private final TrialRegistrationService trials;
    private final PasswordEncoder passwordEncoder;
    private final WebAuthMailService mail;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public void register(RegisterRequest request) {
        String passwordHash = encodePassword(request.password());
        Delivery delivery;
        try {
            delivery = transactions.execute(status -> {
                checkEmailAvailable(request.email());
                var user = users.saveAndFlush(WebUser.builder().accountId(accounts.createAccount())
                        .email(request.email()).passwordHash(passwordHash).createdAt(clock.instant())
                        .updatedAt(clock.instant()).build());
                return issueConfirmation(user, clock.instant());
            });
        } catch (DataIntegrityViolationException e) {
            checkEmailAvailable(request.email());
            throw e;
        }
        sendConfirmation(delivery, request.referralCode());
    }

    private void checkEmailAvailable(String email) {
        users.findByEmailIgnoreCase(email).ifPresent(user -> {
            if (user.getEmailVerifiedAt() != null) throw WebAuthException.emailTaken();
            throw WebAuthException.emailNotConfirmed().retryAfter(remainingCooldown(user.getId(), clock.instant()));
        });
    }

    private long remainingCooldown(UUID userId, Instant now) {
        return confirmations.findFirstByWebUserIdOrderByCreatedAtDescIdDesc(userId)
                .map(last -> remainingSeconds(last.getCreatedAt(), now)).orElse(0L);
    }

    private long remainingSeconds(Instant createdAt, Instant now) {
        long elapsedSeconds = Duration.between(createdAt, now).toSeconds();
        return Math.max(0, RESEND_COOLDOWN.toSeconds() - elapsedSeconds);
    }

    private void sendConfirmation(Delivery delivery, String referralCode) {
        try {
            mail.send(delivery.webUserId(), delivery.email(), delivery.token(), referralCode);
        } catch (WebAuthException failure) {
            throw failure.retryAfter(remainingSeconds(delivery.createdAt(), clock.instant()));
        }
    }

    public void resend(String email, String referralCode) {
        Delivery delivery = transactions.execute(status -> {
            var found = users.findByEmailWithLock(email);
            if (found.isEmpty()) return null;
            var user = found.get();
            if (user.getEmailVerifiedAt() != null) return null;
            Instant now = clock.instant();
            long wait = remainingCooldown(user.getId(), now);
            if (wait > 0) throw WebAuthException.confirmationCooldown().retryAfter(wait);
            return issueConfirmation(user, now);
        });
        if (delivery == null) return;
        sendConfirmation(delivery, referralCode);
        // A previous link can be confirmed while SMTP is in progress. Keep that confirmation idempotent.
        transactions.executeWithoutResult(status -> users.findByIdWithLock(delivery.webUserId())
                .filter(user -> user.getEmailVerifiedAt() == null)
                .ifPresent(user -> confirmations.deleteOlderForUser(user.getId(), delivery.createdAt())));
    }

    public ConfirmEmailResponse confirm(String token, String referralCode) {
        String tokenHash = WebTokens.hash(token);
        UUID userId = confirmations.findWebUserIdByTokenHash(tokenHash)
                .orElseThrow(WebAuthException::invalidConfirmationToken);
        Confirmation result = transactions.execute(status -> {
            var user = users.findByIdWithLock(userId).orElseThrow(WebAuthException::invalidConfirmationToken);
            // Resend may have replaced this token while the request waited for the user lock.
            var confirmation = confirmations.findByTokenHash(tokenHash)
                    .orElseThrow(WebAuthException::invalidConfirmationToken);
            Instant now = clock.instant();
            if (!confirmation.getExpiresAt().isAfter(now)) throw WebAuthException.invalidConfirmationToken();
            if (user.getEmailVerifiedAt() != null) {
                return new Confirmation(user.getId(), user.getAccountId(), false);
            }
            if (confirmation.getUsedAt() != null) throw WebAuthException.invalidConfirmationToken();
            user.setEmailVerifiedAt(now);
            user.setUpdatedAt(now);
            confirmation.setUsedAt(now);
            return new Confirmation(user.getId(), user.getAccountId(), true);
        });

        boolean trialCreated;
        String promoMessage = null;
        if (result.firstConfirmation()) {
            try {
                promoMessage = switch (trials.start(result.accountId(), referralCode)) {
                    case NONE -> null;
                    case APPLIED -> "Реферальный промокод применён. Добавлено 15 дней.";
                    case PENDING -> "Реферальный промокод принят. К подписке добавим 15 дней.";
                    case MANUAL_REVIEW -> "Продление требует проверки. Обратитесь в поддержку.";
                    case REJECTED -> "Не удалось применить код. Проверьте его и введите в личном кабинете.";
                };
                trialCreated = true;
            } catch (RuntimeException e) {
                log.error("Trial subscription creation failed for account {}, web user {}",
                        result.accountId(), result.webUserId(), e);
                trialCreated = false;
                if (referralCode != null && !referralCode.isBlank()) {
                    promoMessage = "Код не использован. Введите его в кабинете после получения доступа.";
                }
            }
        } else {
            trialCreated = subscriptions.existsByAccount_Id(result.accountId());
        }
        return new ConfirmEmailResponse(true, trialCreated, result.accountId(), trialCreated
                ? "Почта подтверждена. Пробный доступ уже в личном кабинете."
                : "Почта подтверждена. Пробный доступ пока недоступен. Вы можете купить доступ в личном кабинете.", promoMessage);
    }

    private Delivery issueConfirmation(WebUser user, Instant now) {
        String token = WebTokens.generate();
        confirmations.saveAndFlush(EmailConfirmation.builder().webUserId(user.getId()).tokenHash(WebTokens.hash(token))
                .createdAt(now).expiresAt(now.plus(Duration.ofHours(24))).build());
        return new Delivery(user.getId(), user.getEmail(), token, now);
    }

    private String encodePassword(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_request",
                    "Пароль должен занимать не более 72 байт UTF-8.");
        }
        return passwordEncoder.encode(password);
    }

    private record Delivery(UUID webUserId, String email, String token, Instant createdAt) { }
    private record Confirmation(UUID webUserId, UUID accountId, boolean firstConfirmation) { }
}
