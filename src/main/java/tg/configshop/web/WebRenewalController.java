package tg.configshop.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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
import tg.configshop.constants.SubscriptionChangeStatus;
import tg.configshop.dto.RenewalOperation;
import tg.configshop.dto.RenewalOptions;
import tg.configshop.dto.RenewalTerms;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.subscription.SubscriptionChangeConflictException;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.services.SubscriptionChangeService;
import tg.configshop.web.registration.WebAuthException;
import tg.configshop.web.security.WebPrincipal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/me/subscriptions/{id}")
public class WebRenewalController {
    private static final String INITIAL = "initial";
    private final SubscriptionChangeService renewals;
    private final String supportUrl;

    public WebRenewalController(SubscriptionChangeService renewals, @Value("${SUPPORT_USERNAME:}") String supportUsername) {
        this.renewals = renewals;
        this.supportUrl = supportUsername.matches("[a-zA-Z0-9_]+") ? "https://t.me/" + supportUsername : null;
    }

    @GetMapping("/renewal-options")
    public RenewalOptions options(@AuthenticationPrincipal WebPrincipal user, @PathVariable String id) {
        try {
            return INITIAL.equals(id) ? renewals.initialOptions(user.accountId())
                    : renewals.renewalOptions(user.accountId(), subscriptionId(id));
        } catch (SubscriptionAccessException e) {
            throw notFound();
        } catch (SubscriptionChangeConflictException e) {
            throw alreadyHasAccess();
        } catch (RestClientException | IllegalStateException | IllegalArgumentException e) {
            throw new WebAuthException(HttpStatus.SERVICE_UNAVAILABLE, "renewal_options_unavailable",
                    "Условия продления недоступны. Попробуйте ещё раз.");
        }
    }

    @PostMapping("/renewals")
    public OperationResponse confirm(@AuthenticationPrincipal WebPrincipal user, @PathVariable String id,
                                     @Valid @RequestBody ConfirmRequest request) {
        try {
            var terms = new RenewalTerms(request.days().intValueExact(), request.price().longValueExact(),
                    request.currentExpiresAt());
            return response(INITIAL.equals(id) ? renewals.confirmInitialPurchase(request.id(), user.accountId(), terms)
                    : renewals.confirmRenewal(request.id(), user.accountId(), subscriptionId(id), terms));
        } catch (SubscriptionAccessException e) {
            throw notFound();
        } catch (SubscriptionChangeConflictException e) {
            if (INITIAL.equals(id)) throw alreadyHasAccess();
            throw new WebAuthException(HttpStatus.CONFLICT, "renewal_conflict",
                    "Эта попытка уже связана с другими условиями продления.");
        } catch (SubscriptionChangeInProgressException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "subscription_change_in_progress",
                    "Для этой подписки уже есть незавершённая операция.");
        } catch (RestClientException | IllegalStateException e) {
            throw new WebAuthException(HttpStatus.SERVICE_UNAVAILABLE, "purchase_unavailable",
                    "Не удалось подключиться к сервису доступа. Попробуйте подтвердить покупку ещё раз.");
        } catch (ArithmeticException | IllegalArgumentException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_renewal", "Проверьте условия продления.");
        }
    }

    @GetMapping("/renewals/{operationId}")
    public OperationResponse status(@AuthenticationPrincipal WebPrincipal user, @PathVariable String id,
                                    @PathVariable UUID operationId) {
        var operation = INITIAL.equals(id) ? renewals.initialPurchaseStatus(operationId, user.accountId())
                : renewals.renewalStatus(operationId, user.accountId(), subscriptionId(id));
        return operation.map(this::response).orElseThrow(WebRenewalController::notFound);
    }

    private OperationResponse response(RenewalOperation operation) {
        return new OperationResponse(operation.id(), operation.subscriptionId(), operation.price(), operation.status(), operation.charged(),
                operation.expiresAt(), operation.status() == SubscriptionChangeStatus.MANUAL_REVIEW ? supportUrl : null);
    }

    private static UUID subscriptionId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_subscription", "Проверьте идентификатор доступа.");
        }
    }

    private static WebAuthException alreadyHasAccess() {
        return new WebAuthException(HttpStatus.CONFLICT, "initial_purchase_conflict",
                "Условия первой покупки изменились. Обновите кабинет и проверьте доступ.");
    }

    private static WebAuthException notFound() {
        return new WebAuthException(HttpStatus.NOT_FOUND, "renewal_not_found", "Подписка или продление не найдены.");
    }

    public record ConfirmRequest(@NotNull UUID id, @NotNull BigDecimal days, @NotNull BigDecimal price,
                                 Instant currentExpiresAt) {}

    public record OperationResponse(UUID id, UUID subscriptionId, long price, SubscriptionChangeStatus status, boolean charged,
                                    Instant expiresAt, String supportUrl) {}
}
