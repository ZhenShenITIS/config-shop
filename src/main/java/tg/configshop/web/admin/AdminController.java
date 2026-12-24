package tg.configshop.web.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tg.configshop.dto.AdvertisingCode;
import tg.configshop.exceptions.AccountNotFoundException;
import tg.configshop.exceptions.promocode.InvalidSymbolsPromoException;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyExistException;
import tg.configshop.exceptions.promocode.PromoCodeNotFoundException;
import tg.configshop.services.AdminAccountService;
import tg.configshop.services.AdminAccountService.AccountDetails;
import tg.configshop.services.AdminAccountService.BalanceChangedException;
import tg.configshop.services.AdminPromoCodeService;
import tg.configshop.services.AdminPromoCodeService.Promo;
import tg.configshop.services.AdminPromoCodeService.Use;
import tg.configshop.services.OperationsService;
import tg.configshop.web.WebAuthExceptionHandler.ErrorResponse;
import tg.configshop.web.dto.HistoryPage;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {
    private final AdminAccountService accounts;
    private final AdminPromoCodeService promos;
    private final OperationsService operations;

    @GetMapping("/accounts")
    public AccountDetails findAccount(@RequestParam String query) {
        if (query.isBlank() || query.length() > 320) throw new IllegalArgumentException("Invalid search");
        return accounts.find(query);
    }

    @GetMapping("/accounts/{id}/operations")
    public HistoryPage operations(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        validatePage(page);
        return HistoryPage.from(operations.getOperations(id, page, 10));
    }

    @PostMapping("/accounts/{id}/balance-adjustments")
    public AccountDetails adjustBalance(@PathVariable UUID id, @Valid @RequestBody BalanceRequest request) {
        return accounts.adjustBalance(id, request.amount().longValueExact(), request.expectedBalance().longValueExact());
    }

    @PutMapping("/accounts/{id}/discounts")
    public AccountDetails discounts(@PathVariable UUID id, @Valid @RequestBody DiscountsRequest request) {
        return accounts.setDiscounts(id, request.accessDiscount(), request.trafficDiscount());
    }

    @GetMapping("/promos")
    public ResultPage<Promo> promos(@RequestParam(defaultValue = "0") int page) {
        validatePage(page);
        return ResultPage.from(promos.list(page));
    }

    @PostMapping("/promos")
    @ResponseStatus(HttpStatus.CREATED)
    public Promo createPromo(@Valid @RequestBody PromoRequest request) {
        return promos.create(request.code(), request.amount() == null ? null : request.amount().longValueExact(),
                request.days() == null ? null : request.days().intValueExact(),
                request.maxUses() == null ? null : request.maxUses().intValueExact(), request.expiresAt());
    }

    @PatchMapping("/promos/{id}")
    public Promo updatePromo(@PathVariable UUID id, @Valid @RequestBody PromoStatusRequest request) {
        return promos.setEnabled(id, request.enabled());
    }

    @GetMapping("/promos/{id}/uses")
    public ResultPage<Use> uses(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        validatePage(page);
        return ResultPage.from(promos.uses(id, page));
    }

    @GetMapping("/advertising")
    public ResultPage<AdvertisingCode> advertising(@RequestParam(defaultValue = "0") int page) {
        validatePage(page);
        return ResultPage.from(promos.advertisingCodes(page));
    }

    @PostMapping("/advertising")
    @ResponseStatus(HttpStatus.CREATED)
    public AdvertisingCode createAdvertisingCode(@Valid @RequestBody AdvertisingRequest request) {
        return promos.createAdvertisingCode(request.code(), request.description());
    }

    @PatchMapping("/advertising/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateAdvertisingCode(@PathVariable UUID id, @Valid @RequestBody PromoStatusRequest request) {
        promos.setAdvertisingEnabled(id, request.enabled());
    }

    private static void validatePage(int page) {
        if (page < 0 || page > Integer.MAX_VALUE / 20) throw new IllegalArgumentException("Invalid page");
    }

    @ExceptionHandler(AccountNotFoundException.class)
    ResponseEntity<ErrorResponse> accountNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorResponse("account_not_found", "Аккаунт не найден."));
    }

    @ExceptionHandler(PromoCodeNotFoundException.class)
    ResponseEntity<ErrorResponse> promoNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorResponse("promo_not_found", "Промокод не найден."));
    }

    @ExceptionHandler(BalanceChangedException.class)
    ResponseEntity<ErrorResponse> balanceChanged() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("balance_changed", "Баланс изменился. Проверьте сумму ещё раз."));
    }

    @ExceptionHandler(PromoCodeAlreadyExistException.class)
    ResponseEntity<ErrorResponse> duplicatePromo() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse("promo_exists", "Такой промокод уже существует."));
    }

    @ExceptionHandler({IllegalArgumentException.class, ArithmeticException.class, InvalidSymbolsPromoException.class})
    ResponseEntity<ErrorResponse> invalidInput() {
        return ResponseEntity.badRequest().body(new ErrorResponse("invalid_request", "Проверьте данные запроса."));
    }

    public record BalanceRequest(@NotNull BigDecimal amount, @NotNull BigDecimal expectedBalance) { }
    public record DiscountsRequest(@NotNull BigDecimal accessDiscount, @NotNull BigDecimal trafficDiscount) { }
    public record PromoRequest(@NotBlank @Size(max = 20) String code, BigDecimal amount, BigDecimal days, BigDecimal maxUses,
                               Instant expiresAt) { }
    public record AdvertisingRequest(@NotBlank @Size(max = 20) String code, @Size(max = 255) String description) { }
    public record PromoStatusRequest(@NotNull Boolean enabled) { }

    public record ResultPage<T>(List<T> items, int page, int totalPages) {
        static <T> ResultPage<T> from(Page<T> result) {
            return new ResultPage<>(result.getContent(), result.getNumber(), result.getTotalPages());
        }
    }
}
