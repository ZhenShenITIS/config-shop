package tg.configshop.web;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tg.configshop.constants.BalanceLogType;
import tg.configshop.constants.WithdrawalStatus;
import tg.configshop.dto.OperationView;
import tg.configshop.exceptions.AccountNotFoundException;
import tg.configshop.services.OperationsService;
import tg.configshop.web.registration.WebAuthException;
import tg.configshop.web.security.WebPrincipal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/me/operations")
@RequiredArgsConstructor
public class WebOperationsController {
    private static final int PAGE_SIZE = 10;
    private static final int MAX_PAGE = Integer.MAX_VALUE / PAGE_SIZE;

    private final OperationsService operations;

    @GetMapping
    public HistoryPage history(@AuthenticationPrincipal WebPrincipal user,
                               @RequestParam(name = "page", defaultValue = "0") int page) {
        if (page < 0 || page > MAX_PAGE) {
            throw new WebAuthException(HttpStatus.BAD_REQUEST, "invalid_request", "Проверьте номер страницы.");
        }
        try {
            var result = operations.getOperations(user.accountId(), page, PAGE_SIZE);
            return new HistoryPage(result.stream().map(HistoryItem::from).toList(),
                    result.getNumber(), result.getTotalPages());
        } catch (AccountNotFoundException exception) {
            throw new WebAuthException(HttpStatus.UNAUTHORIZED, "unauthorized", "Обновите сеанс.");
        }
    }

    public record HistoryPage(List<HistoryItem> items, int page, int totalPages) { }

    public record HistoryItem(UUID id, BalanceLogType type, long amount, Instant createdAt, Integer durationDays,
                              Integer trafficGb, Integer deviceCount, WithdrawalStatus withdrawalStatus) {
        private static HistoryItem from(OperationView operation) {
            return new HistoryItem(operation.getId(), operation.getLedgerType(), operation.getAmount(),
                    operation.getDate(), operation.getDurationDays(), operation.getTrafficGb(),
                    operation.getDeviceCount(), operation.getWithdrawalStatus());
        }
    }
}
