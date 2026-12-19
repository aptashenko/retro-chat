# PostgreSQL — модель MVP v0.1

PostgreSQL 17 используется через Compose с постоянным томом. Миграции V1–V4 задают текущую схему с гостевыми сессиями, каналами и личными диалогами.

| Таблица | Поля и связи |
|---|---|
| `users` | `id uuid PK`, `nickname`, `created_at`, `last_seen_at`. ID закрепляет гостевую идентичность и сохраняется в истории. |
| `guest_sessions` | `nickname_key PK`, `token_hash UNIQUE`, `user_id UNIQUE FK → users`, `created_at`, `expires_at`, `revoked_at` nullable. Одна текущая аренда канонического ника. При истечении или отзыве строку можно атомарно заменить новой арендой с новым `user_id`. |
| `rooms` | `id uuid PK`, `name UNIQUE`, `description`, `created_at`, `archived_at` nullable. В каталоге доступны `general` и `mafia`. Архивные каналы сохраняют связь с сообщениями. UI добавляет `#`. |
| `conversations` | `id uuid PK`, `created_at`, `participant_low_id` и `participant_high_id` как FK к `users`. Проверка порядка и уникальность пары обеспечивают один личный диалог на пару пользователей. |
| `conversation_members` | `conversation_id FK`, `user_id FK`, составной PK. `last_read_message_id` nullable. Обе записи создаются вместе с диалогом в одной транзакции. Состав участников фиксирован. |
| `messages` | `id bigint PK`, `sender_id FK → users`, `room_id FK → rooms` nullable, `conversation_id FK → conversations` nullable, `client_message_id uuid`, `content`, `created_at`. |

## Ограничения и индексы

- `messages` требует ровно один адрес назначения через `CHECK` по nullability обоих FK. Для текста PostgreSQL проверяет длину 1–1000 символов. Сервис также отклоняет пустой или пробельный текст.
- Уникальность `(sender_id, client_message_id)` защищает от дубликатов при повторной отправке. Ключ в той же сессии с отличающимся текстом или адресатом отклоняется. Для конфликтующих вставок сервис считывает исходное подтверждённое сообщение.
- Для приватной записи составной FK `(conversation_id, sender_id)` ссылается на `conversation_members`. Для отметки прочтения составной FK `(conversation_id, last_read_message_id)` ссылается на уникальный ключ `messages(conversation_id, id)`. Монотонность отметки проверяется атомарной операцией сервиса. API также проверяет, что отметка принадлежит своему участнику диалога.
- Индекс `(room_id, id DESC)` обслуживает историю комнаты, уникальный ключ `(conversation_id, id)` обслуживает историю диалога, а `conversation_members(user_id, conversation_id)` обслуживает список диалогов. Индекс `(conversation_id, sender_id, id)` для личных сообщений поддерживает подсчёт сообщений собеседника после отметки прочтения.
- Для курсоров по ID записи одного потока сериализуются блокировкой строки комнаты или диалога. PostgreSQL выделяет ID при вставке после взятия блокировки. Вне потока пропуски ID допустимы. Уникальность канонического ника обеспечивает ключ аренды и условная замена в транзакции создания гостя.
- Закрытие сессии освобождает ник. Пользовательские строки, история и членство сохраняются. Новая аренда того же ника выдаёт новый идентификатор, которому прежние диалоги недоступны.

## Миграции Flyway

1. Phase 2 — [V1__users_and_guest_sessions.sql](../backend/src/main/resources/db/migration/V1__users_and_guest_sessions.sql) создаёт пользователей и аренды. Конфликт аренды откатывает создание лишнего пользователя. Выход помечает аренду отозванной, а следующий вход под тем же ником атомарно заменяет её, сохраняя прежнего пользователя.
2. Phase 3 — [V2__rooms_and_messages.sql](../backend/src/main/resources/db/migration/V2__rooms_and_messages.sql) добавляет начальные четыре комнаты, сообщения и индекс публичной истории. До появления диалогов сообщение обязательно принадлежит комнате. Сервис захватывает блокировку комнаты перед записью и проверяет действительность сессии отправителя в той же транзакции.
3. Phase 6 — [V3__private_conversations.sql](../backend/src/main/resources/db/migration/V3__private_conversations.sql) добавляет таблицы диалогов, отметку прочтения и ограничение «ровно один адресат». Миграция сохраняет существующие записи комнат.
4. [V4__archive_old_channels_and_add_mafia.sql](../backend/src/main/resources/db/migration/V4__archive_old_channels_and_add_mafia.sql) открывает `mafia` и архивирует `random`, `tech`, `music`, сохраняя их историю.

Проверка V3 на чистой базе и обновлении с V2 остаётся незавершённой. [Стратегия проверки Flyway](testing.md#flyway)

Семантика ограничений PostgreSQL. [PostgreSQL 17 Constraints](https://www.postgresql.org/docs/17/ddl-constraints.html).
