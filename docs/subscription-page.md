# Инструкция Crump на домене подписок

Один адрес `https://tw1.crumpapp.xyz/{shortUuid}` обслуживает официальный
[Remnawave Subscription Page 8.0.1](https://github.com/remnawave/subscription-page/tree/8.0.1).
Образ Crump добавляет к нему собственную сборку React в `/opt/app/frontend/`.
Сервер выбирает ответ по User-Agent, проверяет правила панели и подставляет
`panelData` в HTML. VPN-клиенты по-прежнему получают ответ панели.

Браузер берёт публичный домен и префикс из адресной строки, а `shortUuid` и
статистику из ответа Remnawave. Ссылка для импорта, копирования и QR-кода
одинакова. Параметры запроса и фрагмент отбрасываются. Страница работает
без входа в магазин и без запросов к его API. Доступ к управлению подпиской
и поддержке требует входа на `crumpapp.xyz`.

Ссылку и QR-код следует считать секретными. QR-код и ссылка INCY формируются
локально. Не включайте общее кеширование HTML и не публикуйте журналы
запросов nginx или Subscription Page с персональными путями.

## Локальная разработка

В каталоге `frontend/` на Node.js 24 выполните

```bash
npm ci
npm run dev:subscription
```

Демо использует вымышленную подписку на `example.invalid`. Для проверки
сборки выполните `npm run build:subscription && npm run test:subscription`.
Раздача готовой папки `subscription/dist` статическим сервером не подставит
данные. Для интеграционной проверки нужен контейнер Subscription Page.

Список приложений и инструкции хранятся в `frontend/subscription/`.
Изменения текстов и приложений в Subpage Builder не меняют наш интерфейс.
Штатному серверу всё равно нужна валидная конфигурация страницы в панели.

| Устройство | Клиенты |
| --- | --- |
| iPhone и iPad | INCY, Happ, Streisand |
| Android, Windows, macOS | INCY, Happ, FlClashX |
| Linux | INCY, FlClashX, Koala Clash |
| Apple TV | INCY, Happ, Shadowrocket |
| Android TV | INCY, Happ, vpn4tv |

Источники для обновления списка — [дефолтная конфигурация Remnawave](https://github.com/remnawave/backend/blob/3.4.11/src/modules/subscription-page-configs/constants/default-subpage-config.ts),
[загрузки INCY](https://github.com/INCY-DEV/incy-platforms),
[формат импорта](https://docs.incy.cc/deep-links/) и [перенос на ТВ](https://docs.incy.cc/tv-relay/).
Настольные сборки INCY пока помечены разработчиком как pre-alpha.

## Первое подключение к существующему сервису

В Compose панели работают `remnawave`, PostgreSQL и Valkey. Изменения нужны
в отдельном проекте [Subscription Page](https://docs.rw/install/subscription-page/bundled).
Проверьте, какой контейнер обслуживает `tw1`, его версию и каталог проекта.

```bash
docker ps --format '{{.Names}} {{.Image}}' | grep subscription
docker inspect remnawave-subscription-page --format '{{.Config.Image}} {{index .Config.Labels "com.docker.compose.project.working_dir"}}'
```

Дальше предполагаются стандартное имя сервиса `remnawave-subscription-page`,
существующий `docker-compose.yml` и его собственный `.env` в найденном каталоге.
Если версия отличается, сначала проверьте совместимость с 8.0.1 на тестовой
подписке. Оставьте текущие API-токен, адрес панели, порт, сеть и правила nginx.
Убедитесь, что тома не перекрывают `/opt/app/frontend`. Пересоздание контейнера
ненадолго прерывает открытие страницы и обновление подписок.

Из корня репозитория на сервере соберите образ и добавьте override.
Замените путь в примере на найденный каталог. Если override уже существует,
внесите в него поля `image` и `pull_policy` из нашего файла вручную, сохранив
остальные настройки. Для основного файла `compose.yaml` используйте имя
`compose.override.yaml`.

```bash
SUBPAGE_DIR=/opt/remnawave/subscription
docker build -t crump-subpage:local -f frontend/subscription/Dockerfile frontend
cp -n frontend/subscription/docker-compose.override.yml "$SUBPAGE_DIR/docker-compose.override.yml"
cd "$SUBPAGE_DIR"
docker compose config --images remnawave-subscription-page
```

Продолжайте, если команда вывела `crump-subpage:local`.

```bash
docker compose up -d --no-deps --no-build --pull never --wait --wait-timeout 90 remnawave-subscription-page
docker compose ps remnawave-subscription-page
```

Откройте ссылку тестовой подписки в браузере, сравните срок и трафик с панелью.
Проверьте импорт в INCY и обновление уже добавленной подписки в другом клиенте.
Изменять `SUB_PUBLIC_DOMAIN` и перевыпускать ссылки не требуется.

## Автоматические обновления и откат

Если сервис находится на той же VM, что и магазин, задайте GitHub Actions
Variable `SUBPAGE_DIR` с абсолютным путём к его Compose-проекту.
При следующем push с изменениями инструкции CI соберёт образ из проверенного
коммита и обновит только этот сервис. Пустая переменная отключает выкладку
инструкции. Подробнее в [CI/CD](ci-cd.md).

Для отката уберите переменную, удалите только добавленные поля override
или переименуйте созданный для Crump файл в `docker-compose.override.yml.disabled`.
Проверьте исходный образ командой `docker compose config --images remnawave-subscription-page`
и повторите команду `docker compose up` выше. Параметр `--pull never`
предполагает, что прежний образ сохранился на сервере.
