# Локальная сборка Rebekka

[К описанию клиента](../README.md)

Для сборки нужны JDK 17, Android SDK 35, Build Tools 35.0.0, NDK 27.2.12479018 и CMake 3.10.2. Установи компоненты Android через SDK Manager. Gradle запускай из корня проекта через обёртку из репозитория.

## Исходники

```sh
git clone --recurse-submodules https://github.com/zettyanozhka/rebekka.git
cd rebekka
```

Если ты уже скачал проект через Git, выполни `git submodule update --init --recursive`. В архив ZIP с GitHub не входят исходники подмодулей.

## Настройки

Зарегистрируй своё приложение в [Telegram API](https://my.telegram.org/apps). В корне проекта создай файл `local.properties`. Если Android Studio уже создала его, сохрани строку `sdk.dir` и добавь два параметра:

```properties
TELEGRAM_APP_ID=
TELEGRAM_APP_HASH=
```

Впиши числовой `api_id` и строку `api_hash` без кавычек. Эти значения попадут в APK. Не публикуй файл и не используй в клиенте секреты серверных сервисов.

Для Firebase добавь собственный `TMessagesProj/google-services.json`. Без него сборка пропускает плагин Google Services. Не рассчитывай на доставку push-уведомлений через Firebase без настройки проекта.

## Отладочный APK

```sh
sh gradlew :TMessagesProj_AppStandalone:assembleAfatDebug
```

Результат ищи в `TMessagesProj_AppStandalone/build/outputs/apk/afat/debug/app.apk`. Сборка использует локальный отладочный ключ Android. Для проверки выбери эмулятор или отдельное устройство: Android не установит APK поверх приложения с другой подписью.

В этом экспорте нет готовой библиотеки `libtg_ws_proxy_jni.so` для встроенного транспорта. Работу этой функции и сборку из чистого клона ещё нужно проверить.
