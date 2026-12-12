# XakaMeseg

Нативный Android-мессенджер на Kotlin + Jetpack Compose. Фирменный фиолетовый Xaka-дизайн без размытия и тяжёлых эффектов.

## Версия 0.4.0
- Регистрация по email с паролем и подтверждением кодом из письма.
- Вход по email и паролю через Supabase Auth.
- Сохранение access token и refresh token в локальных настройках приложения.
- Каталог пользователей с поиском по имени, username и email.
- Создание личного диалога между двумя пользователями.
- Отправка и загрузка истории текстовых сообщений.
- Фиолетовая иконка приложения XakaMeseg.
- SQL-схема профилей, диалогов, сообщений и Row Level Security: `supabase/schema.sql`.

## Подключение Supabase
1. В SQL Editor выполни `supabase/schema.sql`.
2. В Authentication → Providers → Email включи Email provider и подтверждение email.
3. В Authentication → Email Templates → Confirm signup используй код `{{ .Token }}`, так как приложение принимает код подтверждения.
4. В GitHub Settings → Secrets and variables → Actions добавь:
   - `SUPABASE_URL` — Project URL.
   - `SUPABASE_ANON_KEY` — публичный anon/publishable key.

Не добавляй service_role key или секретный ключ в приложение, GitHub Secrets для APK или публичный репозиторий.

## Сборка APK
GitHub → Actions → Android APK → последний запуск → Artifacts → XakaMeseg-debug.
Workflow запускается автоматически после push в main или вручную через Run workflow.

## Известные ограничения версии
- Список пользователей загружает до 100 профилей за раз.
- Сообщения обновляются при открытии чата и после отправки; realtime-подписка пока не добавлена.
- Нет push-уведомлений, редактирования профиля и восстановления пароля.
- Access/refresh token пока сохраняются в SharedPreferences; перед публичным релизом нужно заменить хранение на Android Keystore-backed encrypted storage и добавить автоматическое обновление сессии.
