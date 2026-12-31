# Ласковый дождь 2027 для Android

[Скачать готовый APK](https://github.com/hackdeviljin/laskoviy_dojd_start_2027/raw/refs/heads/main/Ласковый%20дождь%202027.apk) · [Главная страница проекта](../README.md)

Приложение написано на Java. Код находится в [src/ru/rainclock/player](src/ru/rainclock/player/), значки и оформление в [res](res/), список разрешений и версия приложения в [AndroidManifest.xml](AndroidManifest.xml).

- [MainActivity.java](src/ru/rainclock/player/MainActivity.java) управляет показом и восстановлением сеанса.
- [Schedule.java](src/ru/rainclock/player/Schedule.java) вычисляет время запуска и позицию фильма. [SessionWindow.java](src/ru/rainclock/player/SessionWindow.java) определяет, можно ли восстановить показ.
- [Screen.java](src/ru/rainclock/player/Screen.java) и [Rehearsal.java](src/ru/rainclock/player/Rehearsal.java) отвечают за интерфейс и тест полуночи.
- [MovieRecording.java](src/ru/rainclock/player/MovieRecording.java) соединяет два изображения. В файлах `Recording*.java` реализованы работа с камерой, звуком, кодирование и сохранение MP4.

## Сборка

Для Windows понадобятся PowerShell 7, JDK 21 или новее, Android SDK Platform 37.0 и Build Tools 36.0.0. Откройте PowerShell в папке `android`. Сценарий использует переменные `ANDROID_HOME` и `JAVA_HOME`, а при их отсутствии проверяет стандартные пути Android Studio. Пути можно передать явно.

```powershell
.\build.ps1
# Пример с явным путём к SDK
.\build.ps1 -Sdk 'D:\AndroidSDK' -Jdk "$env:ProgramFiles\Android\Android Studio\jbr"
```

Сценарий извлекает только файл `assets/rain.mp4` из APK в корне репозитория. Чтобы собрать приложение без готового APK, положите свою копию фильма в `android/assets/rain.mp4`. Временные метки рассчитаны на встроенную версию фильма со стереозвуком AAC 44,1 кГц.

Готовый файл появится в `android/build/release/Ласковый дождь 2027.apk`. При первой сборке создаётся локальный ключ подписи в `android/.signing`. Эта папка исключена из Git. Для обновления уже установленного приложения требуется та же подпись. Сборку со своим ключом удобно проверять на отдельном эмуляторе.

## Проверки

Для тестов расписания и восстановления сеанса достаточно JDK. Из папки `android` выполните

```powershell
New-Item -ItemType Directory -Force -Path test-classes
javac -encoding UTF-8 -d test-classes src/ru/rainclock/player/Schedule.java src/ru/rainclock/player/SessionWindow.java test/ScheduleTest.java test/SessionWindowTest.java
java -cp test-classes ru.rainclock.player.ScheduleTest
java -cp test-classes ru.rainclock.player.SessionWindowTest
```

Флаг `-TestBuild` добавляет диагностическую `ProbeActivity` с виртуальным временем для эмулятора. Она отсутствует в обычной сборке.
