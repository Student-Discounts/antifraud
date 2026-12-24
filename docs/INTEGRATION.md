# Интеграция антифрода

## Состояние

| Сервис | Что сделано | Где |
|---|---|---|
| Gateway (Kong) | маршрут `/api/v1/antifraud`, на события и токены — лимит 120 запросов в минуту с IP и 16 КБ тела; `/internal` не публикуется | `gateway` ветка `feature/antifraud-route` (от `feature/monitoring`, PR #4) |
| Web | сбор активности, панель риска у модератора, ловушка, `robots.txt` | `web` ветка `feature/antifraud-integration` |
| Infrastructure | Helm: сервис, свой Valkey, БД, NetworkPolicy, топик, KafkaUser, секреты, сборка образа, observability | `infrastructure` ветка `feature/antifraud` |
| Catalog | поиск похожих мест для фактора дубликатов | `catalog` ветка `feature/place-duplicates`, в dev не влита |
| Submission | без изменений: читаем действующий `submission.events.v1` | — |
| Moderation | предложение ниже, код не менялся | — |
| Auth | предложение ниже, код не менялся | — |

## 1. Входящие события: `submission.events.v1`

Читаем контракт Submission без изменений (группа `antifraud-risk-v1`):

- `SubmissionSubmitted` и `SubmissionVersionCreated` — снимок версии из `data` (`submissionId`, `versionId`, `versionNo`, `authorId`, `contentSha256`, `payload`). На каждую новую версию одна оценка; повтор события и повтор версии не создают вторую оценку (`processed_events`, уникальный `version_id`).
- `SubmissionStatusChanged` — статус для истории автора (отказы за 90 дней).
- Неизвестные типы и битые сообщения пропускаются с метрикой `antifraud.risk.events.rejected`; ошибки БД повторяются с экспоненциальной задержкой до 30 с.

## 2. Исходящие события: `risk.events.v1`

Схема: [`contracts/events/risk-events-v1.schema.json`](../contracts/events/risk-events-v1.schema.json). Ключ — `submissionId`, значение — JSON:

```json
{
  "eventId": "…", "eventType": "RiskAssessed", "schemaVersion": 1, "producer": "antifraud",
  "occurredAt": "2026-12-24T10:00:00Z", "correlationId": "…",
  "data": {
    "submissionId": "…", "versionId": "…", "versionNo": 2, "authorId": "…",
    "score": 63, "band": "HIGH", "partial": false, "rulesVersion": "risk-rules-v1",
    "assessedAt": "2026-12-24T10:00:00Z",
    "factors": [{"factor": "CONDITIONS", "contribution": 20, "maxContribution": 20, "availability": "AVAILABLE",
                 "rules": [{"code": "PERCENT_OUT_OF_RANGE", "points": 20, "offerIndex": 0, "detail": null}]}]
  }
}
```

Публикация через outbox в той же транзакции, что и сохранение оценки; доставка пачками с подтверждением Kafka, `eventId` при повторе не меняется. Потребитель должен быть идемпотентным по `eventId` и сравнивать `versionId` с текущей версией заявки.

## 3. HTTP API

[`contracts/openapi.yaml`](../contracts/openapi.yaml). Кратко:

- `POST /api/v1/antifraud/visitor-tokens`, `POST /api/v1/antifraud/events`, `GET /api/v1/antifraud/trap` — публичные, для фронта.
- `GET /api/v1/antifraud/moderation/assessments/{submissionId}?versionId=` и `GET /api/v1/antifraud/moderation/bot-scores/...` — роль `MODERATOR` или `SENIOR_MODERATOR`.
- `GET /internal/v1/bot-scores/users/{id}` — внутри кластера, Kong его не публикует.

Ошибки — `application/problem+json` с полем `code`, как в остальных сервисах.

## 4. Предложения коллегам

**Moderation (FR-042, FR-053).** Сейчас карточка проверки отдаёт `riskAssessment: null` и `riskAssessmentAvailability: "NOT_PROVIDED"`. Предлагаю потреблять `risk.events.v1` и:

1. хранить последнюю оценку по `versionId` и отдавать её в `ReviewDetail` (`riskAssessmentAvailability: "AVAILABLE" | "PENDING" | "PARTIAL"`);
2. сортировать очередь: сначала `HIGH`, затем по времени ожидания, без автоматических решений;
3. для `HIGH` требовать комментарий при одобрении (аудит FR-053).

Пока этого нет, фронт берёт оценку напрямую из антифрода (панель уже в ветке web).

**Auth (FR-007).** Бот-профиль посетителя уже считается по `LOGIN` и `REGISTER`. Предлагаю: при регистрации и входе передавать токен посетителя, а Auth по `GET /internal/v1/bot-scores/...` включает дополнительную проверку (задержка, капча, временный запрет) при `confirmed` или полосе `HIGH`. Требует согласования с владельцем Auth.

**Catalog.** Фактор дубликатов использует `GET /api/v1/catalog/places/duplicates` из ветки `feature/place-duplicates`. Пока она не влита, фактор помечается `UNAVAILABLE`, оценка — `partial`, остальные факторы работают.

**Submission.** Изменений не нужно. Если появится сигнал «заявка создана через API без браузера», его можно добавить в `BEHAVIOUR` без смены контракта.

## 5. Фронт

Реализовано в ветке `feature/antifraud-integration` репозитория web:

- `src/antifraud/automation.ts` — признаки WebDriver и драйвера, мягкий балл, FNV-отпечаток (перенос из huntzu);
- `src/antifraud/activity.ts` — токен посетителя в `localStorage`, пачки до 20 событий раз в 5 с и при уходе со страницы (`keepalive`), Bearer при входе; после 404 или трёх сетевых сбоев сбор выключается до перезагрузки; флаг `VITE_ANTIFRAUD_ENABLED=false`;
- события: `PAGE_VIEW` на смену маршрута, `SEARCH`, `MAP_MOVE`, `PLACE_VIEW`, `SUBMISSION_STARTED`, `SUBMISSION_SENT`, `REPORT_SENT`, `LOGIN`, `REGISTER` — только после успешного ответа API;
- `RiskAssessmentPanel` на странице проверки: балл, полоса, факторы, сработавшие правила по-русски, бот-профиль автора; если оценки ещё нет — понятное сообщение и повтор;
- скрытая ссылка `/api/v1/antifraud/trap` в `index.html` и `Disallow: /api/` в `robots.txt`, чтобы честные краулеры по ней не ходили.

## 6. Развёртывание

В Helm сервис идёт девятым приложением: порт 8086, readiness `/actuator/health/readiness` (Valkey и БД), 256/384 МиБ. Свой Valkey `antifraud-valkey` с ACL только на ключи `af:*`. Секреты: в dev — `sd-antifraud`, в prod — `production.antifraudSecret` (ключи `antifraud-token-secret`, `antifraud-ip-hash-salt`, `antifraud-valkey-password`) и `data.databaseSecrets.antifraud`. Kafka-пользователь `sd-kafka-antifraud`: чтение `submission.events.v1`, запись `risk.events.v1`, группа `antifraud-risk-v1`.

## 7. Открытые вопросы

1. Кто потребляет `risk.events.v1` в Moderation и когда (владелец Moderation).
2. Порядок слияния: catalog `feature/place-duplicates` → gateway → infrastructure → web.
3. Пороги бот-скоринга подобраны по huntzu и синтетике; после запуска сверить распределение баллов на реальном трафике (метрики `antifraud.bot.score`, `antifraud.bot.events{band}`).
