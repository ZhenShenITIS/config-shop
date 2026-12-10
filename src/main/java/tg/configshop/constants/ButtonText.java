package tg.configshop.constants;

import lombok.AllArgsConstructor;
import lombok.Getter;

@AllArgsConstructor
@Getter
public enum ButtonText {
    BALANCE("💸 Баланс: %s ₽"),
    PROMO_CODE("\uD83D\uDDDD Промокод"),//🗝️
    REFERRAL("👥 Рефералы"),
    SUPPORT("👨‍🔧 Поддержка"),
    SUBSCRIPTION("\uD83D\uDCC4 Подписка"), // 📄
    CONNECT("🔗 Подключиться"),
    CONNECT_WEBSITE("🔗 Подключить сайт"),
    HISTORY("📜 История операций"),
    TOP_UP("💳 Пополнить"),
    BACK("🔙 Назад"),
    REF_LIST("👥 Список рефералов"),
    REF_ANALYTICS("📈 Аналитика"),
    WITHDRAW("📤 Вывод"),
    BUY_SUB("💳 Продлить / Купить"),
    BUY_SUBSCRIPTION("📄 Продлить / купить доступ"),
    BUY_TRAFFIC("📊 Докупить трафик"),
    CONFIRM_PAYMENT("✅ Оплатить %d ₽"),
    CONFIRM_BUY("✅ Подтвердить"),
    TRAFFIC_PACKAGE("📊 %d ГБ — %d ₽"),
    INFO("ℹ️Инфо"),
    POLICY("Политика"),
    AGREEMENT("Соглашение"),
    BACK_PAGE("⬅️"),
    FORWARD_PAGE("➡️"),
    EMPTY("⠀"),
    ACCEPT_RULES("✅ Принимаю"),
    DECLINE_RULES("❌ Отказаться"),
    PAYMENT_METHOD_SBP("💠 СБП"),
    PAYMENT_METHOD_CARD("💳 Карты МИР"),
    PAYMENT_METHOD_CRYPTO("💎 Криптовалюта"),
    PAY_ACTION("💳 Оплатить"),
    CHECK_PAYMENT("🔄 Проверить оплату"),
    ADD_PROMO("➕ Добавить промокод"),
    ADMIN_APPROVE("✅ Выплачено"),
    ADMIN_REJECT("❌ Отклонить"),
    ADMIN_REFRESH("🔄 Обновить статус"),
    BACK_TO_MENU("🔙 В главное меню");

    private final String text;
}
