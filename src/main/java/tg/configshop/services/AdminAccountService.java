package tg.configshop.services;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.exceptions.AccountNotFoundException;
import tg.configshop.model.Account;
import tg.configshop.repositories.AccountRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AdminAccountService {
    private final AccountRepository accounts;
    private final BalanceService balances;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AccountDetails find(String query) {
        String value = query.trim();
        if (value.contains("@")) {
            return details(accounts.findIdByEmail(value).orElseThrow(AccountNotFoundException::new));
        }
        try {
            if (value.matches("[0-9]+")) {
                return details(accounts.findIdByTelegramId(Long.parseLong(value)).orElseThrow(AccountNotFoundException::new));
            }
            return details(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            throw new AccountNotFoundException();
        }
    }

    @Transactional
    public AccountDetails adjustBalance(UUID id, long amount, long expectedBalance) {
        if (amount == 0) throw new IllegalArgumentException("Zero adjustment");
        lock(id);
        if (balances.balance(id) != expectedBalance) throw new BalanceChangedException();
        Math.addExact(expectedBalance, amount);
        balances.adjustAsAdmin(id, amount);
        return details(id);
    }

    @Transactional
    public AccountDetails setDiscounts(UUID id, BigDecimal access, BigDecimal traffic) {
        var account = lock(id);
        account.setSubscriptionPriceRate(discountRate(access));
        account.setTrafficPackageRate(discountRate(traffic));
        return details(id);
    }

    private static BigDecimal discountRate(BigDecimal percent) {
        if (percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(100)) >= 0 || percent.scale() > 4) {
            throw new IllegalArgumentException("Invalid discount");
        }
        return BigDecimal.ONE.subtract(percent.movePointLeft(2));
    }

    private Account lock(UUID id) {
        return accounts.findByIdWithLock(id).orElseThrow(AccountNotFoundException::new);
    }

    private AccountDetails details(UUID id) {
        var account = accounts.findById(id).orElseThrow(AccountNotFoundException::new);
        var email = accounts.findEmailByAccountId(id).orElse(null);
        var telegramIds = accounts.findTelegramIdsByAccountId(id).stream().map(String::valueOf).toList();
        return new AccountDetails(id, email, telegramIds, balances.balance(id),
                BigDecimal.ONE.subtract(account.getSubscriptionPriceRate()).movePointRight(2),
                BigDecimal.ONE.subtract(account.getTrafficPackageRate()).movePointRight(2));
    }

    public record AccountDetails(UUID id, String email, List<String> telegramIds, long balance,
                                 BigDecimal accessDiscount, BigDecimal trafficDiscount) { }

    public static class BalanceChangedException extends RuntimeException { }
}
