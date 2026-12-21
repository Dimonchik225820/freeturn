<div align="center">

# FreeTurn

**Приватный VPN-туннель поверх TURN с подписками, лимитами и управлением сервером прямо с телефона**

![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white&labelColor=0D1117)
![Java](https://img.shields.io/badge/Java-17-ED8B00?style=flat-square&logo=openjdk&logoColor=white&labelColor=0D1117)
![Go](https://img.shields.io/badge/Go-1.27-00ADD8?style=flat-square&logo=go&logoColor=white&labelColor=0D1117)
![Material You](https://img.shields.io/badge/Material-You-6750A4?style=flat-square&logo=materialdesign&logoColor=white&labelColor=0D1117)
![License](https://img.shields.io/badge/license-Happy_Bunny-ff69b4?style=flat-square&labelColor=0D1117)

</div>

---

## О проекте

FreeTurn - клиент и сервер для туннелирования VPN-трафика (WireGuard, AmneziaWG) через TURN-серверы, которые используются в WebRTC-звонках. Клиент берёт временные TURN-учётки из ссылки на звонок и прозрачно доставляет трафик до вашего VPS с DTLS-шифрованием и маскировкой пакетов.

Этот репозиторий - надстройка над открытым ядром [**free-turn-proxy**](https://github.com/hackdiaz-dev/free-turn-proxy). Ядро (`core/`) расширено управлением пользователями, а Android-клиент (`android/`) написан заново на Java с интерфейсом View/XML и Material You.

## Возможности

### Для пользователей
- Профиль подписки: сколько дней осталось, сколько трафика использовано из лимита, сколько устройств можно подключить.
- Понятные диалоги вместо загадочных ошибок: «Подписка закончилась», «Трафик исчерпан», «Достигнут лимит устройств».
- Импорт сервера по ссылке `freeturn://`, в том числе по ссылкам штатного установщика.
- Material You: динамические цвета, тёмная и светлая темы.

### Для администраторов
- **Установка сервера из приложения.** Приложение подключается к VPS по SSH и ставит серверную часть вместе с WireGuard одним нажатием.
- **Управление сервером:** статус, перезапуск, остановка, обновление, логи, удаление.
- **Клиенты и подписки:** срок действия, лимит трафика (с периодическим сбросом), лимит устройств (по одновременным сессиям или с привязкой к HWID), блокировка.
- **Два канала управления:** SSH или REST API с авторизацией по токену.
- **Безопасность:** отпечаток SSH-хоста и сертификат REST закрепляются явным подтверждением, секреты хранятся в зашифрованном виде (Android Keystore, AES-256-GCM), ссылки для пользователей не содержат административных данных.

### Сервер
- Протокол v3 с обратной совместимостью: старые клиенты продолжают работать.
- Учёт трафика и устройств на сервере, принудительное отключение при истечении подписки или лимита.
- CLI `server clients ...` и REST API (`/v1/clients`, `/v1/stats`, `/v1/healthz`).

## Структура

```
.
├── android/   Android-клиент: Java 17, View/XML, Material You
├── core/      Ядро: сервер, клиентская библиотека (gomobile), установщик, документация
└── .github/   CI и релизные сборки
```

## Быстрый старт

1. Скачайте APK из [Releases](../../releases/latest) и установите.
2. Вкладка **Админ** -> **Добавить** -> **Установить сервер по SSH**. Укажите адрес VPS и SSH-доступ (нужен root или sudo без пароля, Linux с systemd).
3. После установки добавьте в настройках сервера ссылки на VK-звонки и подключайтесь.
4. Создавайте клиентов во вкладке **Админ**, задавайте срок, трафик и устройства, делитесь ссылкой.

Подробная документация по протоколу, режимам и флагам сервера - в [`core/docs`](./core/docs).

## Сборка

Требования: JDK 17, Android SDK, Go 1.27 и [Task](https://taskfile.dev) для сборки ядра.

```bash
# ядро (AAR для Android)
cd core && task build:android

# приложение
cd android && ./gradlew assembleDebug
```

Release-сборка подписывается ключом из `keystore.properties` либо из переменных окружения `FREETURN_KEYSTORE_FILE`, `FREETURN_KEYSTORE_PASSWORD`, `FREETURN_KEY_ALIAS`, `FREETURN_KEY_PASSWORD`. В GitHub Actions релиз запускается тегом `v*.*.*`: workflow собирает серверные бинарники, AAR ядра и подписанный APK.

## Авторство и благодарности

Идея авто-режима звонков VK (создание звонка через API от имени пользователя) подсмотрена в проекте [CSQTT](https://github.com/amurcanov/csqtt) (@amurcanov); код в этом репозитории написан независимо.

Оригинальное ядро **free-turn-proxy** создано и поддерживается [**@hackdiaz-dev**](https://github.com/hackdiaz-dev). Вся основа проекта - TURN-туннель, протокол, серверная часть и штатный установщик - принадлежит автору оригинала и участникам оригинального проекта:

- [@cacggghp](https://github.com/cacggghp)
- [@Moroka8](https://github.com/Moroka8)
- [@alxmcp](https://github.com/alxmcp)
- [@TheAirBlow](https://github.com/TheAirBlow)
- [@1984Enjoyer](https://github.com/1984Enjoyer)

Спасибо им за идеи и вклад. Оригинальный репозиторий: <https://github.com/hackdiaz-dev/free-turn-proxy>.

## Лицензия

Проект распространяется на условиях **Happy Bunny License (HBL)**, как и оригинальное ядро: см. [`core/LICENSE`](./core/LICENSE). Уведомление об авторских правах и текст лицензии необходимо сохранять во всех копиях. Первое условие лицензии: быть добрыми к кроликам.

> Проект предназначен для законного использования. Вы сами отвечаете за соблюдение правил используемых сервисов и законов вашей страны.
