package tg.configshop.dto;

import tg.configshop.constants.BalanceLogType;

import tg.configshop.constants.OperationType;
import tg.configshop.constants.PurchaseType;
import tg.configshop.constants.TopUpSource;
import tg.configshop.constants.WithdrawalStatus;
import tg.configshop.constants.WithdrawalType;

import java.time.Instant;
import java.util.UUID;

public interface OperationView {
    UUID getId();
    Long getAmount();
    BalanceLogType getLedgerType();
    Instant getDate();
    OperationType getOperationType();

    TopUpSource getTopUpSource();

    PurchaseType getPurchaseType();
    Integer getDeviceCount();
    Integer getDurationDays();
    Integer getTrafficGb();

    UUID getWithdrawalId();
    WithdrawalStatus getWithdrawalStatus();
    WithdrawalType getWithdrawalType();
}
