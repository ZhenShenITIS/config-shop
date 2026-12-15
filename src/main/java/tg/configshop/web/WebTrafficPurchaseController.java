package tg.configshop.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tg.configshop.dto.TrafficPurchase;
import tg.configshop.exceptions.AccountNotFoundException;
import tg.configshop.exceptions.subscription.InsufficientBalanceException;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.traffic.TrafficPackageNotFoundException;
import tg.configshop.exceptions.traffic.TrafficPurchaseConflictException;
import tg.configshop.services.TrafficPackageService;
import tg.configshop.web.registration.WebAuthException;
import tg.configshop.web.security.WebPrincipal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/me")
public class WebTrafficPurchaseController {
    private final TrafficPackageService traffic;
    private final String supportUrl;

    public WebTrafficPurchaseController(TrafficPackageService traffic, @Value("${SUPPORT_USERNAME:}") String supportUsername) {
        this.traffic = traffic;
        this.supportUrl = supportUsername.matches("[a-zA-Z0-9_]+") ? "https://t.me/" + supportUsername : null;
    }

    @GetMapping("/traffic-packages")
    public List<PackageResponse> packages(@AuthenticationPrincipal WebPrincipal user) {
        try {
            return traffic.getAvailableTrafficPackages(user.accountId()).stream()
                    .map(pack -> new PackageResponse(pack.getTrafficGb(), pack.getCost()))
                    .toList();
        } catch (AccountNotFoundException e) {
            throw new WebAuthException(HttpStatus.UNAUTHORIZED, "unauthorized", "Обновите сеанс.");
        }
    }

    @PostMapping("/subscriptions/{id}/traffic-purchases")
    public PurchaseResponse purchase(@AuthenticationPrincipal WebPrincipal user, @PathVariable UUID id,
                                     @Valid @RequestBody PurchaseRequest request) {
        try {
            var purchase = traffic.buyTraffic(user.accountId(), id, request.id(),
                    request.trafficGb().intValueExact(), request.price().longValueExact());
            return new PurchaseResponse(purchase.id(), purchase.trafficGb(), purchase.price(), purchase.status(),
                    purchase.status() == TrafficPurchase.Status.MANUAL_REVIEW ? supportUrl : null);
        } catch (SubscriptionAccessException e) {
            throw notFound();
        } catch (InsufficientBalanceException e) {
            throw new WebAuthException(HttpStatus.PAYMENT_REQUIRED, "insufficient_balance",
                    "Недостаточно средств. Пополните баланс и повторите покупку.");
        } catch (tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "subscription_busy",
                    "Подписки объединяются. Попробуйте чуть позже.");
        } catch (TrafficPurchaseConflictException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "traffic_purchase_conflict",
                    "Условия покупки изменились. Проверьте сумму и подтвердите покупку ещё раз.");
        } catch (TrafficPackageNotFoundException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "traffic_package_not_found",
                    "Выберите доступный пакет трафика.");
        } catch (ArithmeticException | IllegalArgumentException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_traffic_purchase",
                    "Проверьте выбранный пакет и сумму покупки.");
        }
    }

    private static WebAuthException notFound() {
        return new WebAuthException(HttpStatus.NOT_FOUND, "subscription_not_found", "Подписка не найдена.");
    }

    public record PackageResponse(int trafficGb, long price) {}

    public record PurchaseRequest(@NotNull UUID id, @NotNull BigDecimal trafficGb,
                                  @NotNull @PositiveOrZero BigDecimal price) {}

    public record PurchaseResponse(UUID id, int trafficGb, long price, TrafficPurchase.Status status,
                                   String supportUrl) {}
}
