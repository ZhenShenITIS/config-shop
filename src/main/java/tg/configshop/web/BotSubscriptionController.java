package tg.configshop.web;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import tg.configshop.services.AccountService;
import tg.configshop.services.ExternalSubscriptionService;
import tg.configshop.web.security.BotApiKeys;

import java.util.concurrent.TimeUnit;

@Slf4j
@RestController
@RequiredArgsConstructor
public class BotSubscriptionController {
    private final AccountService accounts;
    private final ExternalSubscriptionService subscriptions;

    @GetMapping("/internal/v1/subscription/{telegramId}")
    public ResponseEntity<Status> status(@PathVariable long telegramId,
                                        @RequestAttribute(BotApiKeys.BOT_NAME) String bot) {
        if (telegramId <= 0) return ResponseEntity.badRequest().build();
        long start = System.nanoTime();
        try {
            boolean active = accounts.findIdByTelegramId(telegramId)
                    .map(subscriptions::hasActiveSubscription).orElse(false);
            log.info("Subscription check bot={} active={} durationMs={}", bot, active, elapsed(start));
            return ResponseEntity.ok(new Status(active));
        } catch (RestClientException | IllegalStateException e) {
            log.warn("Subscription check bot={} unavailable={} durationMs={}", bot, e.getClass().getSimpleName(), elapsed(start));
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
    }

    private static long elapsed(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    public record Status(boolean active) {}
}
