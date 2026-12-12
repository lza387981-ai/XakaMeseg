# XakaMeseg
Первый этап Android-приложения XakaMeseg.

## Уже добавлено
- Нативный Android-проект на Kotlin + Jetpack Compose.
- Фиолетовый экран входа по электронной почте.
- GitHub Actions для автоматической сборки debug APK при push в main.

## Где скачать тестовый APK
GitHub → Actions → Android APK → последний запуск → Artifacts → XakaMeseg-debug.

## Supabase
Позже добавим в Actions secrets:
- SUPABASE_URL — Project URL.
- SUPABASE_ANON_KEY — публичный anon/publishable key.

Не добавляйте service_role key в приложение или репозиторий.

Важно: экран авторизации пока интерфейсный каркас. Реальную отправку и проверку email-кода, профили, чаты и синхронизацию подключим следующим этапом.
