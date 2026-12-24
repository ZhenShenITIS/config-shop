package tg.configshop.constants;

import java.util.Set;

public enum PromoCodeType {
    REGULAR, REFERRAL, ADVERTISING;

    public static final Set<PromoCodeType> REGISTRATION_CODES = Set.of(REFERRAL, ADVERTISING);
    public static final int REGISTRATION_BONUS_DAYS = 15;
}
