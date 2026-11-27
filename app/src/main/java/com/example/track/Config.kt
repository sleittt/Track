package com.example.track

/**
 * Все настройки приложения в одном месте.
 */
object Config {

    // ---------- BLE-метки ----------

    val TARGET_MINORS: Set<Int> = (104..110).toSet()

    // ---------- Борт ----------

    /**
     * Метки 108 и 109 стоят рядом, их сигналы накладываются, поэтому при отрисовке
     * загруженного трека показывается только ОДНА из них — та, что соответствует
     * направлению движения. Направление определяем по крайним однозначным меткам 104 и 105:
     *  - сначала 104, потом 105 → «туда» — оставляем 108;
     *  - сначала 105, потом 104 → «обратно» — оставляем 109.
     */
    const val BEACON_A_DIRECTION = 104
    const val BEACON_B_DIRECTION = 105
    val BEACON_OVERLAP_MINORS = setOf(108, 109)
    const val BEACON_FORWARD_SHOWN = 108
    const val BEACON_BACKWARD_SHOWN = 109

    /** Apple company ID — аппаратный фильтр iBeacon в чипе (нужен для скана при выключенном экране). */
    const val IBEACON_COMPANY_ID = 0x004C

    /**
     * Через сколько тишины считаем, что сигнал метки ПРОПАЛ: запоминаем время и место
     * последнего пакета как точку выхода. Сессия при этом ещё НЕ закрывается.
     */
    const val SIGNAL_LOST_MS = 3_000L

    /**
     * Сколько метку должно быть не слышно подряд, чтобы проход закрылся («постановка»).
     * Слабый сигнал на остановке пропадает на ~5 с и возвращается — всё, что вернулось
     * раньше этого срока, продолжает ту же сессию, выкидывания из зоны нет.
     * Время и координаты выхода всё равно берутся по последнему пакету, а не по моменту закрытия,
     * так что больший таймаут точность выхода не портит.
     */
    const val EXIT_TIMEOUT_MS = 12_000L

    /** Пакеты слабее этого порога игнорируются (не продлевают зону). -100 = принимать всё. */
    const val MIN_RSSI = -100

    /** Перезапуск скана: на части прошивок дедупликатор «залипает». */
    const val SCAN_RESTART_MS = 30_000L

    /** Метка пропадает из списка «рядом» через столько мс без пакетов. */
    const val NEARBY_TTL_MS = 5_000L

    /**
     * Известные координаты меток (Minor -> широта, долгота).
     * Если заполнить — при отказе GPS проход сразу ставится на карту в точке метки.
     * Пустые значения приложение выучит само по проходам с рабочим GPS.
     * УТОЧНИТЬ: есть ли у работодателя таблица координат меток/остановок.
     */
    val BEACON_POSITIONS: Map<Int, Pair<Double, Double>> = emptyMap()

    // ---------- GPS ----------

    /** Фиксы хуже этой точности отбрасываются (как в Track). */
    const val GPS_MAX_ACCURACY_M = 25f

    /**
     * Примерное место (Wi-Fi/вышки, например внутри здания): показываем на карте кругом точности,
     * но НЕ пишем в маршрут и в координаты проходов. Грубее этого — не показываем вовсе.
     */
    const val APPROX_MAX_ACCURACY_M = 1_500f

    /** Примерное место старше этого на экране не показываем. */
    const val APPROX_MAX_AGE_MS = 60_000L

    /** Нет принятого фикса дольше этого — считаем, что GPS отказал, и опираемся на метки. */
    const val GPS_LOST_AFTER_MS = 10_000L

    /** Разрыв трека: прыжок дальше GAP_DIST_M и пауза дольше GAP_TIME_MS — линию не соединяем. */
    const val GAP_DIST_M = 300f
    const val GAP_TIME_MS = 60_000L

    // ---------- Отсев отлётов (OutlierFilter) ----------

    /**
     * Скорость, быстрее которой точка — отлёт: 25 м/с = 90 км/ч (лимит троллейбуса).
     * Троллейбус быстрее ехать не может, а типичный отлёт — сотни метров за 1–3 с (500+ км/ч).
     * Запас нужен, чтобы не резать честные точки при шуме GPS.
     */
    const val MAX_SPEED_MS = 25.0

    /** Сколько согласованных фиксов подряд нужно, чтобы принять точку на старте / после потери GPS. */
    const val CONFIRM_FIXES = 3

    /** Сколько фиксов подряд GPS должен «стоять» на новом месте после скачка, чтобы начать там новый участок. */
    const val TELEPORT_FIXES = 5

    /** Фикс старше этого (закэшированная позиция) отбрасывается. */
    const val MAX_FIX_AGE_MS = 10_000L

    /** Отбрасывать подменённые координаты (Fake GPS и т.п.). */
    const val REJECT_MOCK = true

    /**
     * Отбрасывать точки вне Пензы (за пределами AREA_-прямоугольника).
     * Основной фильтр ловит отлёты по скорости, но дальний «согласованный» кластер
     * (напр. Чебоксары) проходит как телепорт/новый участок — зона режет его сразу.
     */
    const val REJECT_OUTSIDE_AREA = true
    const val AREA_NORTH = 53.45
    const val AREA_SOUTH = 52.95
    const val AREA_WEST = 44.50
    const val AREA_EAST = 45.55

    /**
     * Для загруженных CSV окно больше: в сохранённом треке точки редкие
     * (на стоянке новые не пишутся), паузы в минуты — это нормально.
     */
    const val IMPORT_RESYNC_MS = 5 * 60_000L

    /** Погрешность, которую принимаем для точек из CSV. */
    const val IMPORT_ACCURACY_M = 10f

    // ---------- Сервер ----------

    const val API_URL = "http://95.163.212.202/api/sessions"

    /** Как часто проверять очередь неотправленных проходов. */
    const val UPLOAD_INTERVAL_MS = 15_000L

    /** Максимальная пауза между попытками после ошибок. */
    const val UPLOAD_MAX_BACKOFF_MS = 5 * 60_000L

    const val UPLOAD_BATCH = 200

    /** Сколько уже отправленных проходов хранить локально (неотправленные хранятся все). */
    const val KEEP_SENT_PASSES = 3_000

    // ---------- Карта Пензы ----------

    const val PENZA_CENTER_LAT = 53.195
    const val PENZA_CENTER_LON = 45.018

    /** Прямоугольник для офлайн-карты. */
    const val PENZA_NORTH = 53.28
    const val PENZA_SOUTH = 53.10
    const val PENZA_WEST = 44.82
    const val PENZA_EAST = 45.18

    /** Масштабы для скачивания. 16 — улицы и дома; ближе карта растягивает 16-й уровень. */
    const val OFFLINE_ZOOM_MIN = 10
    const val OFFLINE_ZOOM_MAX = 16

    const val TILE_SOURCE_NAME = "OSM-DE"
    // ---------- Экран «Приборы» ----------

    /** Конец шкалы спидометра, км/ч (троллейбус/автобус — 140 с запасом). */
    const val DASH_MAX_SPEED_KMH = 140

    // ---------- АСМ ЭРА (monitoring.aoglonass.ru) — только чтение ----------

    /** Адрес API сайта АСМ ЭРА (JSON-RPC). */
    const val ERA_RPC_URL = "https://monitoring.aoglonass.ru/rpc"

    /** Сайт АСМ ЭРА — отсюда приложение само берёт новую buildVersion, если сайт обновили. */
    const val ERA_SITE_URL = "https://monitoring.aoglonass.ru/"

    /**
     * Версия клиента сайта (стартовая). Сервер принимает запросы только от актуальной версии;
     * после обновления сайта приложение само подхватит новую (EraClient.refreshBuildVersion).
     * Последняя известная — 19.11.2026.
     */
    const val ERA_BUILD_VERSION = "6384e6107ee43a1701c06dd546179820e122752b"

    /**
     * Логин и пароль пользователя АСМ ЭРА. Берутся из файла secrets.properties в корне проекта
     * (era.login=..., era.password=...). Файл в .gitignore — в git пароль не попадает.
     * Пусто — экран «Приборы» покажет «API не настроено».
     */
    val ERA_LOGIN: String = BuildConfig.ERA_LOGIN
    val ERA_PASSWORD: String = BuildConfig.ERA_PASSWORD

    /** Машина в АСМ ЭРА: борт (имя машины) и uuid. */
    data class EraVehicle(val plate: String, val uuid: String)

    /** Машины троллейбусного парка «uservice» в АСМ ЭРА (борт → uuid). Получено через API. */
    val ERA_VEHICLES = listOf(
        EraVehicle("2336", "110bfa3c-9b4d-4c8f-b53c-6bd56edcbe98"),
        EraVehicle("2377", "6e752106-bd03-4e05-a432-931849689e38"),
        EraVehicle("2306", "7428def6-ce54-49ac-a487-026aa24864bb"),
        EraVehicle("2302", "416b51b6-8e52-4e91-84fe-4cf9017fee45"),
        EraVehicle("2334", "1c7dad07-f86c-4e1b-a56e-a52dd17e6556"),
        EraVehicle("2314", "9f66091f-5eb4-439a-ae50-2054c06d6739"),
        EraVehicle("2375", "8ed68bc6-95ec-4cd0-a5e9-ab6dc4906a36"),
        EraVehicle("2393", "d9e747f3-8473-4779-8c36-cd273d0a79d4"),
        EraVehicle("2363", "bc617035-c66b-4cb3-babd-105df16781e3"),
        EraVehicle("2304", "706246b7-2641-445a-ae42-3ad19a1da5a6"),
        EraVehicle("2327", "6d82c6fa-3df1-4e28-a9e2-1feb84741e10"),
        EraVehicle("2303", "e8fe99e0-4ff0-498a-ab76-c38dec5ee1be"),
        EraVehicle("2379", "a5a90ce0-73a7-4f37-9a6b-1dfac47bb0d6"),
        EraVehicle("2359", "4912d4d7-703f-498e-acf4-5743791ce7cf"),
        EraVehicle("2315", "f1bd590c-b6e6-42a4-8c1c-586d831c57ca"),
        EraVehicle("2353", "9e55b31d-8786-4ebd-a502-37dad33eb541"),
        EraVehicle("2344", "308a67ed-8e11-421f-b55d-6b5b41e65df6"),
        EraVehicle("2348", "f8228db2-a894-442d-af77-6a0b31811c81"),
        EraVehicle("2323", "14ca6c13-8ee5-4415-a336-6a82a999725a"),
        EraVehicle("2325", "9d87c9e9-a50c-4c10-8dbb-c1a91517cfb1"),
        EraVehicle("2356", "2f672614-2437-4ac5-bed9-42e501de7c94"),
        EraVehicle("2320", "9f00bdff-2433-446a-9822-2cf6563b7bc0"),
        EraVehicle("2311", "9fd79e3f-1619-4127-99c8-2a767c4753a8"),
        EraVehicle("2364", "0a44f4f8-8d4f-4bfb-a9e4-8260d1e9b7c6"),
        EraVehicle("2319", "6ec72e79-d543-4f05-b987-0d81919f275d"),
        EraVehicle("2316", "4fabc2a4-1ef3-4373-81e5-d9a5cbf9854e"),
        EraVehicle("2342", "29b4e408-75db-4eb8-8d7b-9300fada0008"),
        EraVehicle("2392", "b3dca6fa-17db-46e9-83e0-f15aca08f6f2"),
        EraVehicle("2322", "a3e13de8-5a5c-4f65-b0ff-56174abb592f"),
        EraVehicle("2301", "310295f3-66d3-4513-b9f3-3430a515fc50"),
        EraVehicle("2337", "2ffd7b66-a402-41b8-8afe-98c06cb23097"),
        EraVehicle("2332", "417114e4-459d-439e-a193-b9863ce22be1"),
        EraVehicle("2368", "8e0f4bbd-b7d3-46b2-848e-bb8ef1d4271d"),
        EraVehicle("2329", "61dfd119-04b6-499a-b370-8b7729cb7293"),
        EraVehicle("2387", "17d51162-41ee-45ba-9c2c-fdbae4c21d58"),
        EraVehicle("2382", "1f49b12f-b26d-4cb5-977a-c0bc917b290a"),
        EraVehicle("2333", "4a472822-39ea-464c-acaf-6832b537db80"),
        EraVehicle("2317", "4069abcd-a5a7-4ea2-99ad-bdcbdba56755"),
        EraVehicle("2312", "d81e8881-1bfe-4875-aa91-cbc55b86c688"),
        EraVehicle("2331", "77ec40c4-bb8b-4183-a7af-3958db06fe4c"),
        EraVehicle("2328", "a92fd628-806c-4f7a-8dc9-b26d95535ed9"),
        EraVehicle("2305", "e01ad28a-ac17-42d8-8c75-85f6fc4aa050"),
        EraVehicle("2352", "2795efcb-1545-4bcf-8752-65c3e688676d"),
        EraVehicle("2318", "3d87d961-543b-40af-8da6-93669b1e3c1a"),
        EraVehicle("2341", "ddbf5ee0-9e6d-454d-b033-18a5ca1f851a"),
        EraVehicle("2388", "994e9986-aa77-42a4-9319-3ceed26d67c0"),
        EraVehicle("2390", "8e46bed5-a218-463d-86bb-bf32030c9dad"),
        EraVehicle("2307", "ddc58f34-59b7-40c5-bf93-5e8ed5ed0cff"),
        EraVehicle("2361", "bd51ab02-d8e6-453d-91be-23d97946d783"),
        EraVehicle("2362", "0abda362-ce11-4c4c-b348-8ff077543cd5"),
        EraVehicle("2376", "40881c8b-2b88-42fd-ba68-74c6428f330e"),
        EraVehicle("2326", "2488958a-e40c-4179-ba5a-fe10e8e9e8a3"),
        EraVehicle("2308", "fe767d0b-6582-4f3f-a8e6-ce1b5101c9fd"),
        EraVehicle("2391", "ed4118c2-1ca9-465a-ba1f-0944860f6c58"),
        EraVehicle("2321", "314ac01b-16ce-4b71-adcd-26266874c89c"),
        EraVehicle("2383", "c7b9e28d-4af5-4181-a466-d8ccdf548bc3"),
        EraVehicle("2349", "45575b7b-04a6-432d-9ebf-4568166df8aa"),
        EraVehicle("2394", "5a8fd039-8e55-44bf-8dbf-976f3f13f35b"),
        EraVehicle("2309", "97aedd0f-0abb-430b-af15-fbad768ea1d2"),
        EraVehicle("2346", "29ebbe62-3b30-4b24-930c-6240585a354a"),
        EraVehicle("2351", "1787ae09-2d0a-4a43-bf56-278ff58837bf"),
        EraVehicle("2355", "893caea4-c036-4fb2-b859-b90aae410a5a"),
        EraVehicle("2357", "a2a6a91f-c464-447b-8075-4891d28be95c"),
        EraVehicle("2358", "1343ed61-16ce-4dd0-84ff-45becbb6ff43"),
        EraVehicle("2385", "2dc09478-c759-4d05-b896-19187dd255c8"),
        EraVehicle("2310", "dcb2015c-666f-46e2-9219-4955b3def5c0"),
        EraVehicle("2339", "50a382aa-ad16-435f-af58-55eea8ecae08"),
        EraVehicle("2380", "8fc546c0-7b21-4fd3-b08f-8678ee8c51dc"),
        EraVehicle("2372", "666cc8f1-cbfe-468e-952d-bb35d0bed865"),
        EraVehicle("2370", "6581f125-ff4b-4d76-bdae-f5a46f672c65"),
        EraVehicle("2371", "c2cdbace-b1ed-4e7e-9088-625daac6e6d6"),
        EraVehicle("2389", "d811ccf9-970a-4a97-aadd-a45e785ed0aa"),
        EraVehicle("2345", "62a454e2-8c91-4d5d-8597-fde771c1e024"),
        EraVehicle("2335", "ac29d178-8629-4286-b6f8-5800191e6e0c"),
        EraVehicle("2347", "72199fbd-0359-4bfd-9cc7-589a1260c99c"),
        EraVehicle("2343", "66baf427-0a6e-4ffe-bb69-fc129baa535c"),
        EraVehicle("2354", "9b92ae3b-c1ac-4caa-8fb1-fd4723201f2c"),
        EraVehicle("2381", "bcc9f41a-888e-4c95-9701-e4158def8782"),
        EraVehicle("2338", "91e7b3ae-1eef-43b2-aeb4-1a8952d9e76a"),
        EraVehicle("2378", "25eb109d-39fa-46c9-89ec-e28e19b592a2"),
        EraVehicle("2324", "45dba16d-3791-4945-8791-3d196940006a"),
        EraVehicle("2340", "9a504362-db0f-497b-aac2-baa5f1bf2f36"),
        EraVehicle("2330", "68b7eae5-9b52-48d3-a989-bb86e6da0281"),
        EraVehicle("2373", "1effa48b-ad80-4279-b707-576943adc6f2"),
        EraVehicle("2360", "66403dde-e6c1-435f-a119-a12fae1cbdfd"),
        EraVehicle("2350", "26efc04a-1e90-42a2-b22b-31c43d7af234"),
        EraVehicle("2365", "2dadd536-0787-4285-ae65-8d3cf0d33bbb"),
        EraVehicle("2366", "4f4d1f61-39d9-4b7d-af83-c8be9cf00556"),
        EraVehicle("2386", "50b76dd7-7379-42f2-8c5e-04ae6c29225d"),
        EraVehicle("2384", "9530b143-a430-47f9-8f26-5557ce54c834"),
        EraVehicle("2313", "63f9a5bf-9678-46ac-8e11-3a4a87e96b44"),
        EraVehicle("2374", "9bf3352d-4ae6-4da7-9f97-13cad0f5b835"),
        EraVehicle("2367", "3d14c659-5761-4f73-a881-21c376e042f2"),
        EraVehicle("2369", "c1e7052c-7795-4745-83b6-09d1263e4dab"),
    ).sortedBy { it.plate.toIntOrNull() ?: 0 }

    /** Как часто опрашивать API, пока открыт экран «Приборы». */
    const val TELEMETRY_POLL_MS = 3_000L

    /** Быстрее этой скорости (км/ч) машина считается «в движении». */
    const val DASH_MOVING_KMH = 3f

    /** true — показывать демо-данные вместо API (проверить экран без доступа к API). */
    const val TELEMETRY_DEMO = false

    const val TILE_SOURCE_URL = "https://tile.openstreetmap.de/"
}
