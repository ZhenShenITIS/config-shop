# Инструкция Crump на домене подписок

Один адрес `https://tw1.crumpapp.xyz/{shortUuid}` обслуживает официальный
[Remnawave Subscription Page 8.0.1](https://github.com/remnawave/subscription-page/tree/8.0.1).
Образ Crump добавляет к нему собственную сборку React в `/opt/app/frontend/`.
Сервер выбирает ответ по User-Agent, проверяет правила панели и подставляет
`panelData` в HTML. VPN-клиенты по-прежнему получают ответ панели.

Браузер берёт публичный домен и префикс из адресной строки, а `shortUuid`,
статус и срок подписки из ответа Remnawave. Ссылка для импорта, копирования и QR-кода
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

## Настройки GitHub Actions

Задание `deploy-subscription` подключается к отдельной ноде. Укажите параметры
репозитория в **Settings → Secrets and variables → Actions**.

| Тип | Имя | Значение |
|---|---|---|
| Variable | `SUBPAGE_HOST` | SSH-адрес ноды, обслуживающей `tw1` |
| Variable | `SUBPAGE_PORT` | Порт SSH, по умолчанию `22` |
| Variable | `SUBPAGE_USER` | Обычный пользователь с доступом по ключу и возможностью выполнить `su - root` |
| Variable | `SUBPAGE_DIR` | Абсолютный путь к Compose-проекту, например `/opt/remnawave/subscription`. Пустое значение отключает выкладку |
| Secret | `SUBPAGE_SSH_KEY` | Приватный SSH-ключ без парольной фразы, с заголовком и последней строкой |
| Secret | `SUBPAGE_ROOT_PASSWORD` | Пароль root на ноде подписки для `su` |
| Secret | `SUBPAGE_KNOWN_HOSTS` | Необязательно. Проверенная запись ключа сервера в формате `known_hosts` |

Пароль SSH-пользователя, `sudo`, членство в группе Docker и копия репозитория
на ноде не требуются. Политика PAM должна разрешать этому пользователю
`su - root` без интерактивного терминала. Значения `DEPLOY_*` относятся к магазину.

При заданном `SUBPAGE_KNOWN_HOSTS` SSH строго проверяет ключ сервера.
Без этого секрета используется `accept-new` с временным файлом. Ключ,
полученный при определении архитектуры, проверяется при передаче образа.
Каждый новый запуск заново доверяет первому ключу. Это создаёт риск передачи
пароля root подменённому серверу. Для постоянной проверки сверяйте отпечаток
через консоль ноды и сохраняйте [проверенную запись](ci-cd.md#2-проверка-ssh-ключа-сервера-магазина)
для адреса и порта подписки.

## Первое подключение к существующему сервису

На ноде подписки проверьте каталог существующего сервиса
[Subscription Page](https://docs.rw/install/subscription-page/separate-server).
Если версия отличается от 8.0.1, проверьте совместимость с панелью.
Сохраните действующие `.env`, адрес панели, API-токен, порт, сеть и правила nginx.

```bash
su - root
docker inspect remnawave-subscription-page --format '{{.Config.Image}} {{index .Config.Labels "com.docker.compose.project.working_dir"}}'
cd /opt/remnawave/subscription
```

Для запущенного сервиса с официальным образом CI при первой выкладке
создаёт рядом с `docker-compose.yml` файл `docker-compose.override.yml`
из [шаблона проекта](../frontend/subscription/docker-compose.override.yml).
Для `compose.yaml` используется имя `compose.override.yaml`.
Если override уже есть, CI его сохраняет. В таком случае заранее добавьте
в него следующие поля для сервиса подписки.

```yaml
services:
  remnawave-subscription-page:
    image: crump-subpage:local
    pull_policy: never
```

После установки override команда `docker compose config --images remnawave-subscription-page` должна
вывести `crump-subpage:local`. Проверьте, что тома не перекрывают
`/opt/app/frontend`. Первый запуск контейнера с новым образом выполняет CI.

## Выкладка и откат

При push в `module-arch` с изменениями инструкции GitHub Actions проверяет
сборку, определяет архитектуру ноды через SSH и собирает образ для amd64
или arm64. Скрипт `scripts/deploy-subscription.py` передаёт пароль root
через стандартный ввод SSH. После успешного `su` скрипт `scripts/subscription-node.sh`
проверяет Compose и сигнализирует о готовности принять поток `docker image save`.
После загрузки сверяется SHA в метке образа. Compose обновляет только
`remnawave-subscription-page` и ждёт здорового состояния до 90 секунд.

После выкладки откройте ссылку тестовой подписки, сравните срок и статус
с панелью. Проверьте импорт в INCY и обновление подписки в другом клиенте.
Изменять `SUB_PUBLIC_DOMAIN` и перевыпускать ссылки не требуется.

Для отката уберите переменную `SUBPAGE_DIR`, удалите только добавленные поля override
или переименуйте созданный для Crump файл в `docker-compose.override.yml.disabled`.
Проверьте исходный образ командой `docker compose config --images remnawave-subscription-page`
и выполните из каталога подписки следующую команду, если прежний образ
сохранился на ноде.

```bash
docker compose up -d --no-deps --no-build --pull never --wait --wait-timeout 90 remnawave-subscription-page
```
