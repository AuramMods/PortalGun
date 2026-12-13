# Portalix для Forge 1.20.1

[English](docs/README.en.md)

Мод добавляет восемь вариантов портальной пушки, детали для крафта и возможность поднимать и бросать объекты. Изображение внутри связанных порталов выводит Optics Portals.

На клиент и сервер установите Minecraft 1.20.1, Forge 47.4.10, Java 17 и оба мода. [Скачать Portalix](https://github.com/AuramMods/PortalGun/releases) · [Скачать Optics Portals 0.1.15](https://github.com/AuramMods/Optics/releases/tag/v0.1.15)

| Клавиша | Действие |
| --- | --- |
| Левая кнопка мыши | Создать первый портал или бросить предмет |
| Правая кнопка мыши | Создать второй портал или отпустить предмет |
| F | Поднять или отпустить объект |
| R | Сбросить порталы этой пушки |

Стреляйте в подходящую стену, пол или потолок. Порталы одной пушки связываются в одном измерении. Операторы могут ограничить использование командой `/portalix access mode restricted` и добавить игроков через `/portalix access add <игрок>`.

Для сборки выполните `./gradlew clean build` с JDK 17. Готовый JAR находится в `build/libs/`. Исходная версия для Fabric и NeoForge сохранена в [ветке 26.3](https://github.com/AuramMods/PortalGun/tree/26.3).

Прицел и фоновый звук порталов можно настроить в `config/portalix-client.toml`. Исходный код Portalix от Yan4ik000 распространяется по лицензии [PolyForm Perimeter 1.0.1](LICENSE.md).
