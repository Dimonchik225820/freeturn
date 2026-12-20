# REST API FreeTurn

REST API позволяет управлять пользователями сервера (срок, трафик, устройства) из скриптов, ботов и панелей — без SSH. Приложение FreeTurn использует тот же API для вкладки «Админ».

- Базовый путь: `https://<host>:<port>/v1`
- Формат: JSON (UTF‑8), даты — RFC 3339, трафик — в байтах
- Авторизация: `Authorization: Bearer <токен>` (кроме `/v1/healthz`)

---

## 1. Включение

### Из приложения (рекомендуется)

- **При установке сервера** — галочка «Включить REST API». Приложение само сгенерирует токен и сертификат и покажет данные подключения.
- **На готовом сервере** — «Админ → сервер → Управление сервером → REST API». Доступные режимы:

| Режим | Адрес | Сертификат |
|---|---|---|
| HTTPS, самоподписанный | `0.0.0.0:8443` | выпускается на сервере, приложение получает SHA‑256 отпечаток |
| HTTPS со своим доменом | `0.0.0.0:8443` | ваш (Let's Encrypt), `/etc/letsencrypt/live/<домен>/` |
| Только localhost | `127.0.0.1:8443` | не нужен, доступ через SSH‑туннель |

> ⚠️ Включение/отключение API **перезапускает сервис** — активные пользователи на несколько секунд переподключатся. Приложение предупреждает об этом.

### Вручную

Флаги сервера:

| Флаг | Назначение |
|---|---|
| `-api-listen` | адрес `host:port` |
| `-api-token-file` | файл с токеном (≥ 32 символов) |
| `-api-tls-cert`, `-api-tls-key` | сертификат и ключ (оба или ни одного) |

Не‑loopback адрес **без TLS сервер не запустится** — токен нельзя передавать открытым текстом.

```bash
# токен
openssl rand -hex 32 > auth/api.token && chmod 600 auth/api.token
# (или) ./server clients token

./server ... -api-listen 0.0.0.0:8443 \
  -api-token-file auth/api.token \
  -api-tls-cert auth/api.crt -api-tls-key auth/api.key
```

## 2. Токен

Токен хранится на сервере в `/opt/free-turn-proxy/auth/api.token`. Получить его можно:

- в приложении: «Управление сервером → REST API → Показать данные»;
- по SSH: `cat /opt/free-turn-proxy/auth/api.token`.

Токен даёт полный доступ к пользователям — храните его как пароль. Для замены отключите и снова включите API.

## 3. TLS‑сертификат

Let's Encrypt и Caddy **не обязательны**.

1. **Самоподписанный + pin** — проще всего. Приложение сверяет SHA‑256 отпечаток сертификата, который получает по SSH. Для curl используйте `-k` только в проверочных целях либо передайте сертификат как доверенный:
   ```bash
   curl --cacert api.crt https://host:8443/v1/healthz   # api.crt скопирован с сервера (auth/api.crt)
   ```
   Отпечаток: `openssl x509 -in auth/api.crt -noout -fingerprint -sha256`.
2. **Свой домен (в т. ч. бесплатный FreeDNS/afraid.org)**:
   ```bash
   certbot certonly --standalone -d vpn.example.com
   ```
   В приложении выберите «HTTPS со своим доменом». После продления сертификата перезапустите сервис, чтобы он подхватил новый файл.
3. **Localhost + SSH‑туннель**: `ssh -L 8443:127.0.0.1:8443 root@server`, затем `http://127.0.0.1:8443`.

## 4. Конечные точки

| Метод | Путь | Описание |
|---|---|---|
| GET | `/v1/healthz` | проверка живости, без токена |
| GET | `/v1/stats` | сводка по серверу |
| GET | `/v1/clients` | список пользователей |
| POST | `/v1/clients` | создать пользователя |
| GET | `/v1/clients/{id}` | один пользователь |
| PATCH | `/v1/clients/{id}` | изменить (частично) |
| POST | `/v1/clients/{id}` | алиас PATCH (для клиентов без PATCH) |
| DELETE | `/v1/clients/{id}` | удалить |
| POST | `/v1/clients/{id}/reset-usage` | обнулить использованный трафик |
| POST | `/v1/clients/{id}/reset-devices` | сбросить привязанные устройства |

### Поля пользователя

| Поле | Тип | Описание |
|---|---|---|
| `id` | string | идентификатор (только при создании) |
| `name` | string | отображаемое имя |
| `comment` | string | заметка администратора |
| `disabled` | bool | блокировка доступа |
| `expires_at` | string | окончание подписки, RFC 3339; `""` — бессрочно |
| `extend_days` | int | продлить на N суток от большего из «сейчас» и текущего окончания |
| `traffic_limit` | uint64 | лимит за окно в байтах, `0` — без лимита |
| `reset_period` | string | `""`, `daily`, `weekly`, `monthly` (нужен `traffic_limit` > 0) |
| `max_devices` | int | лимит одновременных устройств, `0` — без лимита |
| `bind_devices` | bool | привязка устройств по HWID |

В PATCH учитываются только переданные поля. Неизвестные поля отклоняются (`400`).

### Ответ (`ClientView`)

Дополнительно к полям выше возвращаются: `status` (`active` / `disabled` / `expired` / `exhausted`), `created_at`, `days_left`, `traffic_used`, `next_reset`, `active_devices`, `bound_devices`, `active_sessions`, `last_seen`.

## 5. Примеры

```bash
API=https://vpn.example.com:8443/v1
TOKEN=$(ssh root@vpn.example.com cat /opt/free-turn-proxy/auth/api.token)
H="Authorization: Bearer $TOKEN"
```

Создать пользователя на 30 дней, 50 ГБ в месяц, 2 устройства:

```bash
curl -sS -X POST "$API/clients" -H "$H" -H 'Content-Type: application/json' -d '{
  "id": "alice",
  "name": "Alice",
  "extend_days": 30,
  "traffic_limit": 53687091200,
  "reset_period": "monthly",
  "max_devices": 2
}'
```

Ответ `201`:

```json
{
  "id": "alice",
  "name": "Alice",
  "disabled": false,
  "status": "active",
  "expires_at": "2027-01-19T10:00:00Z",
  "days_left": 29,
  "traffic_limit": 53687091200,
  "traffic_used": 0,
  "reset_period": "monthly",
  "max_devices": 2,
  "bind_devices": false,
  "active_devices": 0,
  "active_sessions": 0
}
```

Продлить, заблокировать, сбросить трафик, удалить:

```bash
curl -sS -X PATCH "$API/clients/alice" -H "$H" -d '{"extend_days": 30}'
curl -sS -X PATCH "$API/clients/alice" -H "$H" -d '{"disabled": true}'
curl -sS -X POST  "$API/clients/alice/reset-usage" -H "$H"
curl -sS -X DELETE "$API/clients/alice" -H "$H"        # 204
```

Сводка:

```bash
curl -sS "$API/stats" -H "$H"
# {"clients":12,"active_clients":9,"active_sessions":14,"traffic_used":1234567890}
```

## 6. Ошибки

Тело ошибки:

```json
{ "error": { "code": "not_found", "message": "client not found" } }
```

| HTTP | `code` | Причина |
|---|---|---|
| 400 | `invalid_request` | неверный JSON, неизвестное поле, недопустимые значения |
| 401 | `unauthorized` | нет/неверный токен (заголовок `WWW-Authenticate: Bearer`) |
| 404 | `not_found` | пользователь не найден |
| 409 | `already_exists` | `id` уже занят |
| 413 | `too_large` | тело запроса слишком большое |
| 500 | `internal` | внутренняя ошибка (подробности в логе сервера) |

## 7. Рекомендации по безопасности

- Не открывайте API без TLS; сервер это и не позволит.
- Ограничьте порт файрволом по IP администратора, если это возможно.
- Не публикуйте токен в логах, скриншотах и ссылках `freeturn://`.
