# Время США и Канады — Android project

Native Android application (Java, Android SDK only; no third-party runtime libraries).

## Open and run
1. Install Android Studio (Hedgehog or newer) and Android SDK Platform 35.
2. Open this `CityClock` folder in Android Studio and allow Gradle sync.
3. Connect an Android phone with USB debugging enabled, or create an emulator.
4. Press Run.

## Data source
The app requests current local time from the public TimeAPI.io endpoint:
`https://timeapi.io/api/Time/current/zone?timeZone=America%2FNew_York`
No API key is required according to the API directory/documentation. Requests are made once per unique IANA time zone (not once per city). The app synchronizes against the server at launch/resume and every 6 hours while foregrounded. Between synchronizations, it advances the display locally every second using Android monotonic elapsed time anchored to the server response. It does not make a network request every second. On loss of connectivity, the last synchronized clock continues ticking.

## Grouping
Cities are grouped by the live `HH:mm:ss` value, not by a hard-coded UTC offset. This means cities in different zones can merge whenever their displayed local clock time is equal. IANA zone IDs allow the time service to apply DST rules.

## Included locations
USA: New York, Washington, Boston, Philadelphia, Detroit, Miami, Atlanta, Dallas, Chicago, Memphis, Houston, New Orleans, Denver, Phoenix, Los Angeles, San Francisco, Seattle, Las Vegas, Anchorage, Honolulu.
Canada: Toronto, Ottawa, Montreal, Quebec City, Winnipeg, Regina, Calgary, Edmonton, Vancouver, Victoria, Halifax, St. John's.

## Tests
`CityGroupsTest` covers same-time grouping and missing zone responses. Run from Android Studio: `app > Tasks > verification > test`.

## Limitations of this delivery
This environment did not have Android SDK/Gradle installed and had no DNS/network access for a live API request. Therefore an APK could not be built or installed here, and the live endpoint could not be smoke-tested from this environment. The source project and unit tests are included for opening and running in Android Studio. For production release, verify TimeAPI.io uptime/terms and consider adding a secondary time provider.

## Получение установочного APK через GitHub Actions

В проект добавлен workflow `.github/workflows/build-apk.yml`.

1. Загрузите содержимое этого проекта в новый GitHub-репозиторий (или добавьте его в существующий).
2. Откройте вкладку **Actions** в репозитории.
3. Выберите workflow **Build Android APK** и нажмите **Run workflow**. При push в `main` или `master` сборка также запускается автоматически.
4. После успешного завершения откройте запуск workflow и скачайте артефакт **CityClock-Android-APK** внизу страницы.
5. Распакуйте ZIP-архив артефакта. Внутри будет `app-debug.apk`.
6. Передайте APK на Android-телефон и откройте его. Если Android запросит разрешение, разрешите установку приложений из используемого источника.

Это debug-сборка для установки и проверки, не подписанный релиз для публикации в Google Play.
