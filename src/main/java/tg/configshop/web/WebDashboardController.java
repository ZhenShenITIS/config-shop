package tg.configshop.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import tg.configshop.dto.RemnawaveUser;
import tg.configshop.exceptions.subscription.StaleSubscriptionLinkException;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.services.AccountOverviewService;
import tg.configshop.services.ExternalSubscriptionService;
import tg.configshop.web.registration.WebAuthException;
import tg.configshop.web.security.WebPrincipal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/me")
public class WebDashboardController {
    private final AccountOverviewService accounts;
    private final ExternalSubscriptionService externalSubscriptions;
    private final String telegramBotUrl;

    public WebDashboardController(AccountOverviewService accounts, ExternalSubscriptionService externalSubscriptions,
                                  @Value("${TELEGRAM_BOT_USERNAME}") String botUsername) {
        this.accounts = accounts;
        this.externalSubscriptions = externalSubscriptions;
        String username = botUsername.strip().replaceFirst("^@", "");
        this.telegramBotUrl = username.matches("[a-zA-Z0-9_]{1,32}") ? "https://t.me/" + username : null;
    }

    @GetMapping("/dashboard")
    public DashboardResponse dashboard(@AuthenticationPrincipal WebPrincipal user) {
        var accountId = user.accountId();
        // A concurrent account merge can invalidate the account ID from the JWT.
        var snapshot = accounts.load(accountId)
                .orElseThrow(() -> new WebAuthException(HttpStatus.UNAUTHORIZED, "unauthorized", "Обновите сеанс."));
        var summaries = snapshot.subscriptions().stream()
                .map(subscription -> new SubscriptionItem(subscription.id())).toList();
        return new DashboardResponse(accountId, user.email(), snapshot.balance(), snapshot.linkedProfiles(),
                telegramBotUrl, summaries, snapshot.mergeStatus());
    }

    @GetMapping("/subscriptions/{id}")
    public SubscriptionDetailsResponse subscription(@AuthenticationPrincipal WebPrincipal user, @PathVariable UUID id) {
        try {
            return details(id, externalSubscriptions.getExternalUserWithConnection(user.accountId(), id));
        } catch (SubscriptionAccessException exception) {
            throw new WebAuthException(HttpStatus.NOT_FOUND, "subscription_not_found", "Подписка не найдена.");
        } catch (RestClientException | IllegalStateException exception) {
            log.warn("Could not load connection details for subscription {} ({})", id,
                    exception.getClass().getSimpleName());
            throw new WebAuthException(HttpStatus.SERVICE_UNAVAILABLE, "subscription_unavailable",
                    "Не удалось загрузить данные подписки. Попробуйте ещё раз.");
        }
    }

    @PostMapping("/subscriptions/{id}/reissue-link")
    public SubscriptionDetailsResponse reissueLink(@AuthenticationPrincipal WebPrincipal user, @PathVariable UUID id,
                                                   @Valid @RequestBody ReissueLinkRequest request) {
        try {
            return details(id, externalSubscriptions.reissueLink(user.accountId(), id, request.linkVersion()));
        } catch (SubscriptionAccessException e) {
            throw new WebAuthException(HttpStatus.NOT_FOUND, "subscription_not_found", "Подписка не найдена.");
        } catch (StaleSubscriptionLinkException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "link_changed", "Ссылка уже изменилась. Проверьте текущую ссылку.");
        } catch (SubscriptionChangeInProgressException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "subscription_change_in_progress",
                    "Дождитесь завершения операции с подпиской.");
        } catch (RestClientException | IllegalStateException | IllegalArgumentException e) {
            log.warn("Could not confirm link reissue for subscription {} ({})", id, e.getClass().getSimpleName());
            throw new WebAuthException(HttpStatus.SERVICE_UNAVAILABLE, "link_reissue_unavailable",
                    "Не удалось подтвердить перевыпуск. Проверьте текущую ссылку.");
        }
    }

    private static SubscriptionDetailsResponse details(UUID id, RemnawaveUser user) {
        return new SubscriptionDetailsResponse(id, user.expireAt(), user.isActive(),
                user.userTraffic().usedTraffic(), user.trafficLimitGigaBytes(), user.subscriptionUrl(), user.linkVersion());
    }

    public record ReissueLinkRequest(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String linkVersion) { }

    public record DashboardResponse(UUID accountId, String email, long balance, boolean telegramLinked,
                                    String telegramBotUrl, List<SubscriptionItem> subscriptions, String mergeStatus) { }

    public record SubscriptionItem(UUID id) { }

    public record SubscriptionDetailsResponse(UUID id, Instant expiresAt, boolean active, double usedTrafficGb,
                                              double trafficLimitGb, String connectionUrl, String linkVersion) { }
}
