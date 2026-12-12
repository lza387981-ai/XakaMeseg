# XakaMeseg

Нативный Android-мессенджер на Kotlin + Jetpack Compose. Интерфейс — фиолетовый Xaka, без размытия и тяжёлых эффектов.

## Текущая версия 0.3.0
- Экран регистрации по email с паролем и повтором пароля.
- Подтверждение регистрации одноразовым кодом из письма.
- Вход по email и паролю через Supabase Auth.
- Сохранение access token и refresh token локально.
- Экран после входа (пока заглушка до подключения переписок).
- SQL-схема профилей, личных диалогов, сообщений и Row Level Security: `supabase/schema.sql`.
- GitHub Actions workflow для сборки debug APK.

## Подключение Supabase — нужно сделать один раз
1. Открой проект Supabase.
2. В SQL Editor выполни весь файл `supabase/schema.sql` (для уже настроенного проекта он синхронизирован с текущей схемой).
3. В Authentication → Providers → Email включи Email provider и подтверждение email.
4. В Authentication → Email Templates → Confirm signup настрой письмо с кодом подтверждения. В тексте письма должна быть переменная `{{ .Token }}`, например:
   `Код подтверждения XakaMeseg: {{ .Token }}`
   Не используй только ссылку `{{ .ConfirmationURL }}`: экран приложения ожидает цифровой код.
5. В GitHub открой Settings → Secrets and variables → Actions → New repository secret и добавь:
   - `SUPABASE_URL` — Project URL из Supabase.
   - `SUPABASE_ANON_KEY` — публичный anon/publishable key проекта.

**Никогда не добавляй service_role key или секретный ключ в приложение, GitHub Secrets для APK или публичный репозиторий.** Для клиента нужен только публичный anon/publishable key; доступ к данным ограничивается RLS.

## Сборка APK
GitHub → Actions → Android APK → последний запуск → Artifacts → XakaMeseg-debug.

Если Secrets ещё не добавлены, приложение соберётся, но авторизация покажет подсказку о настройке Supabase. После добавления Secrets запусти workflow вручную через Actions → Android APK → Run workflow.

## Следующие задачи
- Профиль пользователя и уникальный username.
- Поиск пользователей.
- Создание личных диалогов и отправка/получение сообщений.
- Realtime-обновления и push-уведомления.

Регистрация и вход подключены к Supabase Auth. Профили и переписки уже созданы в базе, но пока не подключены к экрану приложения.
