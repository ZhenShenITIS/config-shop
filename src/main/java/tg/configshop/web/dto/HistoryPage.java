package tg.configshop.web.dto;

import org.springframework.data.domain.Page;
import tg.configshop.constants.BalanceLogType;
import tg.configshop.constants.WithdrawalStatus;
import tg.configshop.dto.OperationView;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record HistoryPage(List<HistoryItem> items, int page, int totalPages) {
    public static HistoryPage from(Page<OperationView> result) {
        return new HistoryPage(result.stream().map(HistoryItem::from).toList(), result.getNumber(), result.getTotalPages());
    }

    public record HistoryItem(UUID id, BalanceLogType type, long amount, Instant createdAt, Integer durationDays,
                              Integer trafficGb, Integer deviceCount, WithdrawalStatus withdrawalStatus, UUID withdrawalId) {
        private static HistoryItem from(OperationView operation) {
            return new HistoryItem(operation.getId(), operation.getLedgerType(), operation.getAmount(),
                    operation.getDate(), operation.getDurationDays(), operation.getTrafficGb(),
                    operation.getDeviceCount(), operation.getWithdrawalStatus(), operation.getWithdrawalId());
        }
    }
}
