# Antifraud Service

Антифрод Student Discounts: бот-скоринг активности на сайте и объяснимая оценка риска заявок (контейнер «Risk Scoring Worker» из C4, DESIGN §2.4). Java 25, Spring Boot 4.1.2, Valkey 9.2, PostgreSQL 17, Kafka, Flyway.

[Контракты и интеграция](docs/INTEGRATION.md) · [OpenAPI](contracts/openapi.yaml) · [Событие `risk.events.v1`](contracts/events/risk-events-v1.schema.json)

## Что делает

**Бот-скоринг.** Фронт присылает пачки событий (`PAGE_VIEW`, `SEARCH`, `PLACE_VIEW`, `SUBMISSION_SENT` и т. д.) с подписанным токеном посетителя и клиентскими сигналами автоматизации. Сервис считает балл 0–100 по транспорту и поведению и ведёт сглаженные профили посетителя и пользователя:

| Сигнал | Вес | Улика |
|---|---|---|
| Известный бот или HTTP-клиент по User-Agent | 50 | жёсткая |
| Headless-браузер, `navigator.webdriver`, следы драйвера | сразу 90 | жёсткая |
| Поддельный токен посетителя | 25 | жёсткая |
| Несогласованные заголовки браузера | до 30 | мягкая |
| Скорость: больше 60 событий в минуту на одну идентичность | 30 | мягкая |
| Репутация IP за час (объём, число разных посетителей, доля ботов) | до 63 | мягкая |
| Переход по скрытой ссылке-ловушке | 25 | мягкая |
| Косвенные признаки автоматизации в браузере | 10 за каждый | мягкая |
| Нет токена посетителя | 10 | мягкая |

Полосы: `CLEAN` < 30, `SUSPICIOUS` 30–49, `BOT` 50–79, `HIGH` ≥ 80. При жёсткой улике или двух косвенных признаках профиль помечается `confirmed`, а балл поднимается до 90. Ни одна мягкая улика отдельно не выводит человека за порог `SUSPICIOUS`: общие NAT общежитий и вузов учтены порогами репутации (300 событий и 8 посетителей в час до первого балла).

**Оценка риска заявки.** Сервис читает `submission.events.v1`, на каждую отправленную версию считает объяснимый балл по шести факторам DESIGN §2.4 и публикует `RiskAssessed` в `risk.events.v1` через outbox:

| Фактор | Максимум | Правила |
|---|---|---|
| Возможные дубликаты | 25 | тот же адрес, похожее название рядом, похожие условия (через Catalog) |
| Достоверность условий | 20 | процент вне 1–100 или ≥ 80, нет размера, короткие условия, контакты и ссылки в тексте, капс |
| Подтверждения | 20 | нет ни источника, ни подтверждения, источник без ссылки, сокращатели, http, нет фото |
| История автора | 15 | отклонённые заявки за 90 дней, по 5 баллов |
| Актуальность | 10 | срок истёк, перепутаны даты, истекает через 3 дня, начало через полгода |
| Поведенческие аномалии | 10 | всплеск заявок за час, копия чужого содержания, бот-профиль автора |

Пороги: `LOW` < 30, `MEDIUM` 30–59, `HIGH` ≥ 60. Если внешняя проверка недоступна, фактор помечается `UNAVAILABLE` или `PARTIAL`, а оценка — `partial: true`; сервис не придумывает ноль за непроверенное. Балл не меняет статус заявки: решение остаётся за модератором (FR-042).

## Откуда взято

Основа — антифрод и бот-скоринг проекта huntzu (`analytics-ingest/.../bot`, `analytics-antifraud`, фронтовый `automation.ts` и ловушка `/l/d`). Перенесены: реестр краулеров, распознавание headless, согласованность заголовков, HMAC-токен посетителя, формула репутации IP, клиентские признаки драйвера и правило «ловушка засчитывается только при переходе верхнего уровня».

Изменено под наш масштаб и нагрузку:

| В huntzu | Здесь | Почему |
|---|---|---|
| Kafka Streams + RocksDB считают окно по IP | бакеты по 15 минут и HyperLogLog в Valkey, один Lua-скрипт на запрос | нет второго JVM-процесса и state store; памяти на порядок меньше |
| Отдельные ingest и antifraud | один процесс, два модуля с флагами | в prod у сервиса 256 МиБ вместо 2 × 512 МиБ |
| Ловушка в прямом весе и в репутации IP | только прямой вес 25 на 6 часов | общий IP общежития не должен краснеть из-за одного клика |
| Нет оценки контента | правила факторов DESIGN §2.4 | требование нашего проекта |

## Ресурсы и замеры

Замер на MacBook (Apple Silicon), JVM `-Xmx192m -XX:+UseSerialGC -XX:ActiveProcessorCount=2`, оба модуля включены, локальные Postgres, Kafka и Valkey:

- старт 2,4 с, RSS после старта 264 МБ;
- 10 000 запросов по 5 событий в 20 потоков: все 202, 2 262 rps, p50 7,9 мс, p99 21,5 мс, RSS 282 МБ;
- 300 заявок оценены и опубликованы за 3–10 с, очередь outbox пуста.

NFR-001 требует 10–100 RPS, запас больше чем в 20 раз. В Helm сервис получает 256 МиБ запроса, 384 МиБ лимита и кучу 192 МиБ; свой Valkey — 48 МБ без персистентности.

## Режимы развёртывания

| Флаг | По умолчанию | Что отключает |
|---|---|---|
| `ANTIFRAUD_BOT_SCORING_ENABLED` | `true` | API активности, ловушку, бот-профили |
| `ANTIFRAUD_RISK_ENABLED` | `true` | Kafka listener, outbox, Flyway, API оценок |

Модули можно запустить отдельными экземплярами. Тогда экземпляр риска получает бот-профиль автора по `ANTIFRAUD_BOT_SCORING_BASE_URL` (`GET /internal/v1/bot-scores/users/{id}`). Для экземпляра только с бот-скорингом выключите автоконфигурацию БД и Kafka:

```bash
ANTIFRAUD_RISK_ENABLED=false \
SPRING_AUTOCONFIGURE_EXCLUDE=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration \
MANAGEMENT_ENDPOINT_HEALTH_GROUP_READINESS_INCLUDE=readinessState,redis \
java -jar build/libs/antifraud-service.jar
```

## Запуск локально

```bash
docker compose up -d
export ANTIFRAUD_TOKEN_SECRET=$(openssl rand -hex 32) ANTIFRAUD_IP_HASH_SALT=$(openssl rand -hex 32)
./gradlew bootRun
```

Kafka берётся из окружения Submission (`ANTIFRAUD_KAFKA_BOOTSTRAP_SERVERS`, по умолчанию `localhost:9092`). Чтобы сервис сам создал `risk.events.v1`, задайте `ANTIFRAUD_LOCAL_TOPICS_ENABLED=true`.

Тесты: `./gradlew build`. Интеграционный тест поднимает Postgres, Valkey и Kafka в Testcontainers, заглушки JWKS и Catalog, и проверяет оба модуля через HTTP.

## Основные переменные

| Переменная | Назначение |
|---|---|
| `ANTIFRAUD_TOKEN_SECRET`, `ANTIFRAUD_IP_HASH_SALT` | ключ HMAC токена и соль хеша IP, не короче 32 байт, обязательны при включённом бот-скоринге |
| `ANTIFRAUD_TRUSTED_PROXIES` | CIDR прокси, которым доверяется `X-Real-IP` (Kong); по умолчанию loopback и частные сети |
| `ANTIFRAUD_VALKEY_HOST`, `_PORT`, `_PASSWORD` | Valkey профилей и счётчиков |
| `ANTIFRAUD_DB_URL`, `_USER`, `_PASSWORD` | Postgres оценок |
| `ANTIFRAUD_KAFKA_BOOTSTRAP_SERVERS` | Kafka |
| `ANTIFRAUD_AUTH_ISSUER`, `ANTIFRAUD_AUTH_JWK_SET_URI` | проверка access token Auth |
| `ANTIFRAUD_CATALOG_BASE_URL` | поиск дубликатов в Catalog |

## Хранение данных

IP не хранится: только SHA-256 с солью. Профили и счётчики живут в Valkey с TTL (профиль 7 дней, окно IP час, ловушка 6 часов) и теряются без вреда. В Postgres — версии заявок, история статусов автора, оценки и outbox; оценки неизменяемы и привязаны к `versionId`.
