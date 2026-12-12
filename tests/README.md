[Portalix](../README.md) · Русский · [English](../docs/TESTING.en.md)

# Тестирование Portalix

## Что запустить

Выполняйте команды из корня репозитория. Для Gradle нужен JDK 25. Для сборки и запуска Minecraft 1.21.11 установите также JDK 21. Скрипту матрицы нужен Python 3, а клиентским сценам и замерам - графическая сессия с поддержкой выбранного API (OpenGL или Vulkan).

| Задача | Команда |
| --- | --- |
| Проверить логику мода без запуска игры | `./gradlew :test` запускает общие и клиентские JUnit-тесты на обоих загрузчиках. |
| Проверить механику в игровом мире без клиента | `./gradlew :testServer` запускает серверные GameTest на Fabric и NeoForge. |
| Проверить камеру, рендер, звук или игровой ввод | `./gradlew :testClient` запускает Minecraft и проходит клиентские сцены выбранного профиля. |
| Проверить мод на одном загрузчике | `./gradlew :testProfile` запускает JUnit и GameTest выбранного загрузчика, затем клиентские сцены выбранного профиля. |
| Проверить подготовку запусков и обработку отчётов | `./gradlew :testInfrastructure` запускает тесты Gradle-инфраструктуры. |
| Собрать мод и проверить содержимое релизных JAR | `./gradlew build` собирает оба загрузчика для всех версий и запускает проверки, включая JUnit. Для одной версии используйте, например, `./gradlew build -PmcVersion=26.3`. |

Отдельные задачи тестирования и скрипт матрицы по умолчанию выбирают Minecraft 26.3. Доступны также 1.21.11, 26.1.2 и 26.2. Версию задаёт `-PmcVersion` в Gradle или `--mc-version` в скрипте.

### Запуск одной проверки

Чтобы запустить один класс JUnit, добавьте `--tests` к задаче нужного загрузчика. Для тестов клиентской логики используйте `:fabric:clientTest` или `:neoforge:clientTest`.

```sh
./gradlew :fabric:test --tests '*PortalRaycastTest'
```

Для GameTest укажите `-PserverTest`. Команда ниже проверяет перенос объектов на NeoForge для Minecraft 1.21.11. Задача `:testServer` с тем же фильтром запустит группу на обоих загрузчиках.

```sh
./gradlew :neoforge:testServer -PmcVersion=1.21.11 -PserverTest=carry
```

Для клиентской сцены укажите `-PclientTest`. Здесь `portal_views` проверяет вид через портал с Sodium и активными шейдерами Iris. Если убрать `-PtestProfile`, Gradle выберет `fabric-native-opengl`.

```sh
./gradlew :testClient -PtestProfile=fabric-sodium-iris-opengl -PclientTest=portal_views
```

## Проверка релизных JAR

Для одной сцены добавьте `-PtestPackaged=true` к команде Gradle. Чтобы пройти стандартные сцены на всех поддерживаемых профилях и версиях, запустите матрицу.

```sh
python3 tests/test_matrix.py --all-versions --packaged
```

Для первого профиля каждого загрузчика скрипт запускает также JUnit и GameTest. После успешного прогона для остальных профилей этого загрузчика на той же версии Minecraft запускается только клиент.

С `--packaged` игра загружает собранный JAR Portalix. На Fabric для Minecraft 1.21.11 оба JAR, Portalix и тестовый мод, используют релизное пространство имён Intermediary.

### Графические профили

Профиль задаёт загрузчик, набор графических модов и API. Например, `neoforge-sodium-vulkan` запускает NeoForge с Sodium на Vulkan. `native` означает рендер Minecraft без Sodium и Iris.

| Minecraft | OpenGL на Fabric и NeoForge | Vulkan на Fabric и NeoForge |
| --- | --- | --- |
| 1.21.11 и 26.1.2 | Minecraft, Sodium, Sodium + Iris | - |
| 26.2 | Minecraft, Sodium, Sodium + Iris | Minecraft, Sodium |
| 26.3 | Minecraft, Sodium, Sodium + Iris | Minecraft, Sodium, Sodium + Iris |

В профилях Iris используется Complementary Unbound с пресетом HIGH. Это r5.8.1 для 1.21.11 и 26.1.2, r5.9.3 для 26.2 и 26.3.

Посмотреть профили выбранной версии можно через `./gradlew :listTestProfiles -PmcVersion=26.3`. Команда `python3 tests/test_matrix.py --all-versions --list` выводит профили обычного прогона. Укажите `--profiles`, чтобы выбрать нужные. Для Iris на Vulkan в Minecraft 26.2 предусмотрен отдельный запуск с `--compatibility`. Он проверяет, что Gradle отклоняет профиль со статусом `unsupported` до запуска игры.

### Прозрачность в Minecraft 26.3

Параметр `--transparency` выбирает обычную (`classic`) или улучшенную прозрачность (`oit`, order-independent transparency). В Gradle тот же выбор задаёт `-PtestTransparency`. Профили с Iris доступны в режиме `classic`. Фактический режим записывается в `results.json`.

```sh
python3 tests/test_matrix.py --mc-version=26.3 --packaged --profiles fabric-native-opengl --client-test portal_views --transparency classic
python3 tests/test_matrix.py --mc-version=26.3 --packaged --profiles fabric-native-opengl --client-test portal_views --transparency oit
```

Для проверки маркера и волны закрытия укажите `--client-test world_updates` в команде с `oit`. Сцена проверяет, что с пушкой в руках маркер виден через непрозрачную стену и скрывается за ближним порталом. Она сравнивает пиксели до и после отрисовки волны и проверяет, что волна преломляет дальний прозрачный слой, сохраняя ближний.

### AsyncParticles

Для проверки совместимости запустите обе дополнительные сцены на OpenGL. Запуск сам подключает AsyncParticles. Каждая сцена сохраняет отдельный отчёт.

```sh
python3 tests/test_matrix.py --all-versions --packaged --profiles fabric-native-opengl --client-test async_particles_gpu
python3 tests/test_matrix.py --all-versions --packaged --profiles fabric-native-opengl --client-test async_particles_cpu
```

## Где смотреть результат

| Проверка | Отчёт |
| --- | --- |
| JUnit | `<loader>/build/<version>/reports/tests/test/index.html` и `reports/tests/clientTest/index.html` в том же каталоге сборки |
| Серверные GameTest | `<loader>/build/<version>/reports/gametest/results.xml`. Журнал сервера лежит в `run/gametest/logs/latest.log` под тем же каталогом сборки. |
| Клиентские сцены | `tests/build/<version>/reports/regression/` с подкаталогом профиля. Для одного сценария добавляется его имя, для JAR - префикс `packaged/`, для явно заданной прозрачности - `classic/` или `oit/` перед профилем. |
| Матрица | `matrix.json` в каталоге, где лежат подкаталоги профилей. В каждом подкаталоге есть `gradle.log` и `gradle-error.log`. |

Например, отчёт Fabric для `portal_views` из JAR с OIT лежит в `tests/build/26.3/reports/regression/packaged/portal_views/oit/fabric-native-opengl/`.

- Если сцена завершилась с ошибкой, в `results.json` есть исключение и контекст сбоя. Статус `incomplete` означает, что часть проверок пропущена. Причина записана в `results.json` и `TEST-regression.xml`. В обоих случаях команда завершается с ошибкой.
- Если клиент завершился до записи результата, начните с `launch-diagnostics.json` и `game.log`, если они появились. При запуске из матрицы проверьте также вывод Gradle в каталоге профиля.
- Снимки и данные визуальных проверок лежат в `evidence/<scene>/`. Размер окна выбирает Minecraft, а `results.json` сохраняет фактическое разрешение кадрового буфера. Чтобы просмотреть ход сцены, перезапустите её с `-PtestDiagnostics=full` в Gradle или `--diagnostics full` в матрице и откройте `evidence/<scene>/timeline.html`.

Если клиент Minecraft 26.2 зависает под Xwayland, в сессии Wayland запустите его с нативным бэкендом окна.

```sh
JDK_JAVA_OPTIONS='-DMC_DEBUG_ENABLED=true -DMC_DEBUG_PREFER_WAYLAND=true' python3 tests/test_matrix.py --mc-version=26.2 --packaged
```

## Сценарии в игре

Серверные группы выбираются через `-PserverTest`.

| Группа | Что проверяет |
| --- | --- |
| `placement` | Установка порталов на разных поверхностях, выстрел, потеря опоры и сброс. |
| `traversal` | Движение сущностей, пассажиры, поводки и сохранение состояния. |
| `player_traversal` | Движение игрока через настенные, напольные и потолочные порталы. |
| `projectiles` | Полёт и попадание снежков, стрел и трезубцев через портал. |
| `combat` | Удары и защита щитом через портал. |
| `carry` | Захват, перенос через портал, отпускание и бросок объектов. |
| `chunks` | Доставка удалённых чанков и звуков, выгрузка и повторная загрузка. |
| `content` | Рецепты, варианты пушки и добыча в заброшенных шахтах. |

Сцены работают в отдельном экземпляре Minecraft. Они подают игровой ввод, ждут обновлений мира или проверяют пиксели кадра. Фильтр `-PclientTest` или `--client-test` принимает имя сцены из таблицы.

| Сцена | Что проверяет |
| --- | --- |
| `camera` | Вид от первого и третьего лица при проходе через настенные и напольные порталы. |
| `portal_views` | Ориентация изображения, параллакс и прозрачные материалы за порталом. |
| `gun` | Экипировка вариантов пушки, оба выстрела, эффекты и сброс порталов. |
| `player_traversal` | Проход, прыжок и падение через порталы. |
| `carry` | Захват предмета или сущности, движение с объектом, отпускание и бросок. |
| `combat` | Удары и защита через портал. |
| `entity_traversal` | Проход предметов, существ и снарядов. |
| `vehicles` | Транспорт и пассажиры. |
| `world_updates` | Изменения блоков, освещения и сущностей по другую сторону портала. |
| `audio` | Положение источника звука, пауза, закрытие портала и остановка звука. |
| `resources` | Перезагрузка ресурсов и отображение изменений блоков после неё. |
| `lifecycle` | Выход из мира и повторный вход. |

## Куда добавить тест

- **JUnit.** Тесты общей логики лежат в [`common/src/test`](../common/src/test), клиентской - в [`common/src/clientTest`](../common/src/clientTest), а проверки совместимости на JVM - в [`common/src/compatTest`](../common/src/compatTest). Для проверки геометрии луча подойдёт `PortalRaycastTest`. В нём можно задать положение порталов и препятствий без загрузки мира.
- **GameTest.** Найдите группу в [`ServerRegressionSuite`](src/main/dev/portalix/test/ServerRegressionSuite.java) и добавьте проверку в её сценарий. Для новой группы добавьте JSON в `test_instance` с тем же идентификатором, как в [`carry.json`](src/main/resources/data/portalix_regression/test_instance/carry.json). Оба загрузчика регистрируют тестовые функции по списку групп.
- **Клиент.** Если результат зависит от кадра, звука или ввода, начните с ближайшей [сцены](src/client/dev/portalix/test/client). Новые сцены регистрируются в [`ClientSystemScenes`](src/client/dev/portalix/test/client/ClientSystemScenes.java) и в [каталоге сцен](src/client/resources/portalix-regression-scenes.json). Для проверки изображения задайте состояние мира, дождитесь нужного кадра и проверьте участок снимка, где должен быть виден эффект.

Версионные варианты тестов лежат в [`versions/`](../versions) рядом с остальным кодом соответствующей версии Minecraft.

## Замер производительности

`benchmarkClient` измеряет время кадров при выстреле, первом и повторном проходе в удалённую область и возвращении через ту же пару порталов. Задача сохраняет замеры без порога по FPS.

```sh
./gradlew :benchmarkClient -PtestProfile=fabric-native-opengl -PbenchmarkRenderDistance=32
```

По умолчанию дальность прорисовки составляет 16 чанков. Замеры лежат в `tests/build/<version>/reports/benchmarks/performance/<profile>/evidence/performance/performance.json`. В файле есть медиана (`p50Ms`), 95-й и 99-й перцентили (`p95Ms`, `p99Ms`) и число кадров дольше 50 и 100 мс. Сравнивайте прогоны с одинаковым профилем, дальностью прорисовки и разрешением кадрового буфера.
