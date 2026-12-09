# Переключение пополнений на ЮKassa

Сайт и Telegram поддерживают пополнения от 100 до 10 000 ₽ через СБП и карту.

1. Задайте `YOOKASSA_SHOP_ID` и `YOOKASSA_SECRET_KEY`. Первую выкладку сделайте с `PAYMENTS_NEW_PROVIDER=PLATEGA`.
2. В кабинете ЮKassa укажите вебхук `https://crumpapp.xyz/api/webhooks/yookassa` и события `payment.succeeded`, `payment.canceled`, `refund.succeeded`. Проверьте доступность СБП и карт и совместимость настроек чеков с запросом без email и `receipt`.
3. Установите `PAYMENTS_NEW_PROVIDER=YOOKASSA` и пересоздайте контейнер `app`. Проведите по одному платежу на 100 ₽ через СБП и картой. Проверьте возврат на сайт и в Telegram, доставку вебхука, одно зачисление на платёж и результат по чеку.
4. Для отката верните `PAYMENTS_NEW_PROVIDER=PLATEGA` и пересоздайте контейнер `app`. Сохраните ключи и вебхуки обоих провайдеров до сверки открытых платежей. После сверки Platega можно отключить через `PAYMENTS_PLATEGA_ENABLED=false`, если новые платежи уже идут через ЮKassa.

Возвраты ЮKassa сохраняются в `yookassa_refunds` для ручной корректировки баланса и бонусов.
