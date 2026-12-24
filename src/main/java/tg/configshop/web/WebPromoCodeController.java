package tg.configshop.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tg.configshop.dto.PromoActivation;
import tg.configshop.exceptions.promocode.CyclicReferralException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyUsedException;
import tg.configshop.exceptions.promocode.PromoCodeEndedException;
import tg.configshop.exceptions.promocode.PromoCodeNotFoundException;
import tg.configshop.exceptions.promocode.PromoSubscriptionRequiredException;
import tg.configshop.exceptions.promocode.ReferralPromoCodeAlreadyUsedException;
import tg.configshop.exceptions.promocode.SelfReferralException;
import tg.configshop.exceptions.subscription.SubscriptionAccessException;
import tg.configshop.exceptions.subscription.SubscriptionChangeInProgressException;
import tg.configshop.services.PromoCodeService;
import tg.configshop.web.registration.WebAuthException;
import tg.configshop.web.security.WebPrincipal;

import java.util.UUID;

@RestController
@RequestMapping("/api/me/promo-activations")
@RequiredArgsConstructor
public class WebPromoCodeController {
    private final PromoCodeService promoCodes;

    @PostMapping
    public ActivationResponse activate(@AuthenticationPrincipal WebPrincipal user, @Valid @RequestBody ActivateRequest request) {
        try {
            return switch (promoCodes.activatePromoCode(request.code(), user.accountId(), request.subscriptionId())) {
                case PromoActivation.Balance result ->
                        new ActivationResponse(Reward.BALANCE, PromoActivation.AccessDays.Status.APPLIED,
                                result.amount(), null, null, null, false);
                case PromoActivation.AccessDays result -> response(result);
            };
        } catch (SelfReferralException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "self_referral", "Нельзя использовать собственный код.");
        } catch (CyclicReferralException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "cyclic_referral", "Этот код создаёт цикл приглашений.");
        } catch (ReferralPromoCodeAlreadyUsedException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "already_referred", "Рекламный или реферальный код можно применить только один раз.");
        } catch (PromoCodeNotFoundException e) {
            throw new WebAuthException(HttpStatus.NOT_FOUND, "promo_not_found", "Промокод не найден.");
        } catch (PromoSubscriptionRequiredException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "promo_subscription_required",
                    "Для этого промокода нужна подписка.");
        } catch (PromoCodeAlreadyUsedException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "promo_already_used", "Вы уже использовали этот промокод.");
        } catch (PromoCodeEndedException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "promo_ended", "Промокод недоступен или исчерпан лимит активаций.");
        } catch (SubscriptionAccessException e) {
            throw new WebAuthException(HttpStatus.NOT_FOUND, "subscription_not_found", "Подписка не найдена.");
        } catch (SubscriptionChangeInProgressException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "subscription_change_in_progress",
                    "Для этой подписки уже есть незавершённая операция.");
        } catch (IllegalArgumentException e) {
            throw new WebAuthException(HttpStatus.SERVICE_UNAVAILABLE, "promo_unavailable",
                    "Сейчас не удалось применить промокод. Попробуйте позже.");
        }
    }

    @GetMapping("/{operationId}")
    public ActivationResponse status(@AuthenticationPrincipal WebPrincipal user, @PathVariable UUID operationId) {
        return promoCodes.activationStatus(operationId, user.accountId())
                .map(WebPromoCodeController::response)
                .orElseThrow(() -> new WebAuthException(HttpStatus.NOT_FOUND, "promo_activation_not_found",
                        "Активация промокода не найдена."));
    }

    private static ActivationResponse response(PromoActivation.AccessDays result) {
        return new ActivationResponse(Reward.ACCESS_DAYS, result.status(), null, result.days(), result.operationId(),
                result.subscriptionId(), result.referral());
    }

    public record ActivateRequest(@NotBlank @Size(max = 255) String code, UUID subscriptionId) {}

    public enum Reward { BALANCE, ACCESS_DAYS }

    public record ActivationResponse(Reward reward, PromoActivation.AccessDays.Status status, Long amount, Integer days,
                                     UUID operationId, UUID subscriptionId, boolean referral) {}
}
