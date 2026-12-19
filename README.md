# RetroChat

RetroChat — веб-чат в эстетике интернета 1998–2005 годов. *Internet before algorithms. Just people talking.*

## Состояние MVP v0.1

В браузере доступны вход по нику, четыре канала, история, список участников и личные диалоги со счётчиками непрочитанного. Клиент Nuxt подключается по STOMP через тот же origin. Spring Boot хранит сообщения в PostgreSQL и применяет миграции Flyway при запуске. [Контракт HTTP и STOMP](docs/api.md)

## Локальный запуск

1. Скопируйте `.env.example` в `.env` и задайте `RETROCHAT_DB_PASSWORD`. Для существующего локального тома используйте пароль, с которым он был создан.
2. Запустите `docker compose up --build --wait`.
3. Откройте `http://localhost:8080`. Эндпоинт `/api/health/readiness` проверяет также подключение к PostgreSQL.
4. Войдите по никнейму. Для второго гостя откройте чат в другом профиле браузера или приватном окне. Обычные вкладки одного профиля используют общую сессию.

Можно переопределить `RETROCHAT_HTTP_PORT` и `RETROCHAT_DB_PORT`. Compose публикует эти порты только на loopback. Для локального HTTP Compose по умолчанию использует cookies без флага `Secure`. В окружении с HTTPS задайте `RETROCHAT_AUTH_SECURE_COOKIES=true`. Команда `docker compose down` останавливает окружение и сохраняет том базы данных.

При запуске через дополнительный прокси задайте `RETROCHAT_CHAT_ALLOWED_ORIGINS` со списком публичных HTTP(S) origin без путей и замыкающего слеша. Compose по умолчанию использует `localhost` и `127.0.0.1` с портом frontend.

## Render

Подключите репозиторий в Render через **New → Blueprint** и выберите корневой `render.yaml`. Перед созданием проверьте сводку стоимости. Blueprint описывает один платный Docker-сервис и PostgreSQL 17 в регионе Frankfurt. После деплоя откройте URL `onrender.com` из карточки сервиса. [Настройка Render Blueprint](https://render.com/docs/infrastructure-as-code)

Spring Boot раздаёт собранный Nuxt и обслуживает `/api` и `/ws` на одном HTTPS-origin. Render передаёт параметры PostgreSQL через внутреннюю сеть, а Flyway применяет миграции при запуске. Для своего домена добавьте его в Render и задайте `RETROCHAT_CHAT_ALLOWED_ORIGINS` со списком HTTPS-origin, которые будут открывать чат. [Пользовательские домены Render](https://render.com/docs/custom-domains)

- [Архитектура и структура проекта](docs/architecture.md)
- [Модель PostgreSQL](docs/database.md)
- [Проект HTTP и STOMP API](docs/api.md)
- [Политика безопасности](docs/security.md)
- [Фазы реализации и критерии приёмки](docs/roadmap.md)
- [Проверки и локальная PostgreSQL](docs/testing.md)
- [Инструкции для AI-агентов](AGENTS.md)
