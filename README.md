# XakaMeseg

Нативный Android-мессенджер на Kotlin + Jetpack Compose. Интерфейс — фиолетовый Xaka, без размытия и тяжёлых эффектов.

## Готово в версии 0.2.0
- Android-проект и экран email-входа.
- Реальная отправка одноразового кода через Supabase Auth OTP.
- Проверка кода и сохранение сессии на устройстве.
- Экран после входа (пока заглушка до подключения переписок).
- SQL-схема профилей, личных диалогов, сообщений и Row Level Security: `supabase/schema.sql`.
- GitHub Actions собирает debug APK.

## Подключение Supabase — нужно сделать один раз
1. Создай проект в Supabase.
2. Открой SQL Editor и выполни весь файл `supabase/schema.sql`.
3. В Authentication → Providers → Email включи Email provider и настрой отправку OTP-кода (не magic link). В шаблоне письма используй переменную кода подтверждения `{{ .Token }}`.
4. В GitHub открой Settings → Secrets and variables → Actions → New repository secret и добавь:
   - `SUPABASE_URL` — Project URL из Supabase.
   - `SUPABASE_ANON_KEY` — публичный anon/publishable key проекта.

**Никогда не добавляй service_role key в приложение, GitHub Secrets для APK или публичный репозиторий.** Для клиента нужен только публичный anon/publishable key; доступ к данным ограничивается RLS.

## Сборка APK
GitHub → Actions → Android APK → последний запуск → Artifacts → XakaMeseg-debug.

Если Secrets ещё не добавлены, приложение всё равно соберётся, но авторизация покажет подсказку о настройке Supabase. После добавления Secrets запусти workflow вручную через Actions → Android APK → Run workflow.

## Следующие задачи
- Профиль пользователя и уникальный username.
- Поиск пользователей.
- Создание личных диалогов и отправка/получение сообщений.
- Realtime-обновления и push-уведомления.

Email OTP уже вызывает Supabase Auth. Профили и переписки пока описаны в SQL-схеме, но ещё не подключены к экрану приложения.
