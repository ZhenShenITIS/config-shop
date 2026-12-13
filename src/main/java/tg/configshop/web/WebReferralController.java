package tg.configshop.web;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tg.configshop.constants.WithdrawalStatus;
import tg.configshop.constants.WithdrawalType;
import tg.configshop.dto.ReferralOverview;
import tg.configshop.dto.WithdrawalDetails;
import tg.configshop.dto.WithdrawalRequest;
import tg.configshop.exceptions.promocode.InvalidSymbolsPromoException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyExistException;
import tg.configshop.exceptions.promocode.TooManyReferralPromoException;
import tg.configshop.services.ReferralService;
import tg.configshop.services.WithdrawalService;
import tg.configshop.web.registration.WebAuthException;
import tg.configshop.web.security.WebPrincipal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/me")
@RequiredArgsConstructor
public class WebReferralController {
    private final ReferralService referrals;
    private final WithdrawalService withdrawals;

    @GetMapping("/referrals")
    public Overview overview(@AuthenticationPrincipal WebPrincipal user) {
        var summary = referrals.getOverview(user.accountId());
        return new Overview(summary.levels(), summary.codes(), summary.availableAmount(), withdrawals.minimumAmount());
    }

    @PostMapping("/referrals/codes")
    @ResponseStatus(HttpStatus.CREATED)
    public ReferralOverview.Code createCode(@AuthenticationPrincipal WebPrincipal user, @Valid @RequestBody NewCode body) {
        try {
            return new ReferralOverview.Code(referrals.createReferralCode(user.accountId(), body.code()), 0);
        } catch (InvalidSymbolsPromoException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_code", "Проверьте формат промокода.");
        } catch (TooManyReferralPromoException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "code_limit", "Можно создать не более 10 промокодов.");
        } catch (PromoCodeAlreadyExistException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "code_taken", "Этот промокод уже занят.");
        }
    }

    @GetMapping(value = "/withdrawals", params = "status=IN_PROGRESS")
    public List<Application> pending(@AuthenticationPrincipal WebPrincipal user) {
        return withdrawals.pending(user.accountId()).stream().map(Application::from).toList();
    }

    @PostMapping("/withdrawals")
    public Application withdraw(@AuthenticationPrincipal WebPrincipal user, @Valid @RequestBody NewWithdrawal body) {
        try {
            return Application.from(withdrawals.createWithdrawal(user.accountId(),
                    new WithdrawalRequest(WithdrawalType.CRYPTO, body.amount().longValueExact(), body.wallet()), body.requestId()));
        } catch (ArithmeticException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_amount", "Укажите целую сумму в рублях.");
        } catch (IllegalArgumentException e) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_wallet", "Проверьте адрес кошелька USDT TRC20.");
        } catch (IllegalStateException e) {
            throw new WebAuthException(HttpStatus.CONFLICT, "withdrawal_conflict", e.getMessage());
        }
    }

    public record Overview(List<ReferralOverview.Level> levels, List<ReferralOverview.Code> codes,
                           long availableAmount, long minimumAmount) {}
    public record NewCode(@NotBlank @Size(max = 20) String code) {}
    public record NewWithdrawal(@NotNull UUID requestId, @NotNull BigDecimal amount, @NotBlank @Size(max = 64) String wallet) {}
    public record Application(UUID id, long amount, Instant createdAt, WithdrawalStatus status) {
        static Application from(WithdrawalDetails item) {
            return new Application(item.id(), item.amount(), item.createdAt(), item.status());
        }
    }
}
