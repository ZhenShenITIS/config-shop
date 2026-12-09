package tg.configshop.services;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tg.configshop.dto.OperationView;
import tg.configshop.repositories.PurchaseRepository;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OperationsService {
    private final PurchaseRepository purchaseRepository;
    private final AccountService accounts;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<OperationView> getOperations(UUID accountId, int pageNumber, int pageSize) {
        accounts.requireAccount(accountId);
        if (pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("Invalid page size");
        Pageable pageable = PageRequest.of(pageNumber, pageSize);

        return purchaseRepository.findOperationsByAccountId(accountId, pageable);
    }
}
