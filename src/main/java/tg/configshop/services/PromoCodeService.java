package tg.configshop.services;

import tg.configshop.dto.PromoActivation;
import tg.configshop.exceptions.promocode.PromoCodeAlreadyExistException;
import tg.configshop.model.PromoCode;

import java.util.Optional;
import java.util.UUID;

public interface PromoCodeService {
    PromoActivation activatePromoCode(String code, UUID accountId);
    PromoActivation activatePromoCode(String code, UUID accountId, UUID subscriptionId);
    PromoActivation.AccessDays activateRegistrationPromo(String code, UUID accountId, UUID subscriptionId);
    Optional<PromoActivation.AccessDays> activationStatus(UUID operationId, UUID accountId);
    void createPromoCode (PromoCode promoCode) throws PromoCodeAlreadyExistException;

}
