package org.telegram.ui.Components;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Local labels and destinations only: searching never reads chats or changes a preference. */
public final class RebekkaSettingsSearchIndex {
    public static final String CUSTOMIZATION = "@customization";
    public static final String DESIGN_FOCUS = "rebekka_design_switch";

    public static final class Entry {
        public final String page;
        private final String ru, en, pathRu, pathEn, aliases, focus;
        private final String normalizedRu, normalizedEn, searchText;
        private final boolean diagnostics;

        private Entry(String page, String ru, String en, String pathRu, String pathEn,
                      String aliases, String focus, boolean diagnostics) {
            this.page = page;
            this.ru = ru;
            this.en = en;
            this.pathRu = pathRu;
            this.pathEn = pathEn;
            this.aliases = aliases;
            this.focus = focus;
            this.diagnostics = diagnostics;
            normalizedRu = normalize(ru);
            normalizedEn = normalize(en);
            searchText = normalize(ru + " " + en + " " + pathRu + " " + pathEn + " " + aliases);
        }

        public String title(boolean russian) { return russian ? ru : en; }
        public String path(boolean russian) { return russian ? pathRu : pathEn; }
        public String focus(boolean russian) { return focus == null ? title(russian) : focus; }
        public boolean diagnosticsOnly() { return diagnostics; }

        private String searchable() { return searchText; }
    }

    private static final List<Entry> ENTRIES = create();

    private RebekkaSettingsSearchIndex() { }

    public static String normalize(String text) {
        if (text == null) return "";
        // Ё and Е, punctuation and repeated whitespace should not hide a setting.
        return text.toLowerCase(Locale.ROOT).replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /** Both Russian and English labels are accepted regardless of the current UI language. */
    public static List<Entry> search(String query, boolean diagnosticsAvailable) {
        String normalized = normalize(query == null ? "" : query.substring(0, Math.min(200, query.length())));
        if (normalized.isEmpty()) return Collections.emptyList();
        String[] words = normalized.split("\\s+");
        List<Entry> result = new ArrayList<>();
        for (Entry entry : ENTRIES) {
            if (entry.diagnostics && !diagnosticsAvailable) continue;
            String searchable = entry.searchable();
            boolean match = true;
            for (String word : words) {
                if (!searchable.contains(word)) { match = false; break; }
            }
            if (match) result.add(entry);
        }
        // A named function wins over a broad section. Java's stable sort preserves section order.
        result.sort(Comparator.comparingInt(entry -> rank(entry, normalized)));
        return result;
    }

    private static int rank(Entry entry, String query) {
        String ru = entry.normalizedRu, en = entry.normalizedEn;
        if (ru.equals(query) || en.equals(query)) return 0;
        if (ru.startsWith(query) || en.startsWith(query)) return 1;
        if (ru.contains(query) || en.contains(query)) return 2;
        return 3;
    }

    public static List<Entry> entries() { return ENTRIES; }

    private static void add(List<Entry> entries, String page, String pathRu, String pathEn,
                            String ru, String en, String aliases) {
        entries.add(new Entry(page, ru, en, "Rebekka · " + pathRu, "Rebekka · " + pathEn,
                aliases, null, false));
    }

    private static List<Entry> create() {
        List<Entry> entries = new ArrayList<>();
        add(entries, null, "Основные", "General", "Иконка приложения", "App icon", "значок logo launcher иконки");
        add(entries, null, "Основные", "General", "Режим призрака", "Ghost mode", "невидимка приватность");
        add(entries, null, "Основные", "General", "Локальный Premium", "Local Premium", "премиум прем статус emoji эмодзи звезда");
        add(entries, null, "Основные", "General", "Настройки Призрака", "Ghost settings", "приватность невидимка");
        add(entries, null, "Основные", "General", "Настройки локального Premium", "Local Premium settings", "премиум цвет имени узор сообщений статус эмодзи emoji pattern name color");
        add(entries, null, "Основные", "General", "Шпион", "Spy", "удаленные сообщения deletions");
        add(entries, null, "Основные", "General", "Основные", "General", "перевод время счетчики карты");
        add(entries, null, "Основные", "General", "Чаты и локальные функции", "Chats and local features", "стикеры реакции камера");
        add(entries, null, "Звонки", "Calls", "Обход для звонков", "Call bypass", "соединение связь rkc vpn calls");
        entries.add(new Entry(null, "Диагностика звонков", "Call diagnostics", "Rebekka · Звонки", "Rebekka · Calls", "отчет rkc журнал connection", null, true));
        add(entries, null, "Навигация Telegram", "Telegram navigation", "Old UI / New UI", "Old UI / New UI", "навигация нижние вкладки боковое меню old new");
        entries.add(new Entry(null, "Дизайн приложения", "App design", "Rebekka · Внешний вид", "Rebekka · Appearance", "material 3 md3 telegram design оформление", DESIGN_FOCUS, false));
        add(entries, null, "Внешний вид", "Appearance", "Дополнительное оформление", "More appearance options", "аватарки заголовок истории эффекты avatar title stories");
        add(entries, null, "Внешний вид", "Appearance", "Тема приложения", "App theme", "светлая темная системная light dark system");
        add(entries, null, "Внешний вид", "Appearance", "Шрифт", "Font", "unbounded roboto системный");
        add(entries, null, "Внешний вид", "Appearance", "Загрузить свой шрифт", "Import your font", "ttf otf импорт файл");
        add(entries, null, "Внешний вид", "Appearance", "Размер текста", "Text size", "масштаб буквы font scale");
        add(entries, null, "Внешний вид", "Appearance", "Обои и параметры чатов", "Wallpaper and chat settings", "фон background");
        add(entries, null, "Цветовая гамма", "Color palette", "Цветовая гамма", "Color palette", "ирис океан шалфей роза цитрус графит iris ocean sage rose citrus graphite");
        add(entries, null, "Цветовая гамма", "Color palette", "Свой акцентный цвет", "Custom accent color", "hex палитра");
        add(entries, null, "Интерфейс", "Interface", "Компактные чаты", "Compact chats", "отступы список");
        add(entries, null, "Интерфейс", "Interface", "Анимация смены дизайна", "Animate design switching", "черный круг animation");
        add(entries, null, "Обновления", "Updates", "Проверить обновления", "Check for updates", "ota ота версия скачивание загрузка");
        add(entries, null, "Уведомления", "Notifications", "Доставка уведомлений", "Notification delivery", "фон разрешения батарея background permissions battery push");
        add(entries, null, "Конфиденциальность", "Privacy", "Конфиденциальность Rebekka", "Rebekka privacy", "данные подключение политика data connection policy");

        add(entries, "ghost", "Режим призрака", "Ghost mode", "Расширенная приватность", "Advanced privacy", "фиксация опций чтение при реакции импорт журнал lock reaction history import");
        add(entries, "ghost", "Режим призрака", "Ghost mode", "Не отправлять прочтение сообщений", "Do not send message read receipts", "прочитано галочки read");
        add(entries, "ghost", "Режим призрака", "Ghost mode", "Не отправлять прочтение историй", "Do not send story read receipts", "истории stories");
        add(entries, "ghost", "Режим призрака", "Ghost mode", "Не отправлять статус «онлайн»", "Do not send online status", "online");
        add(entries, "ghost", "Режим призрака", "Ghost mode", "Не отправлять «печатает»", "Do not send typing status", "запись набор отправка typing recording");
        add(entries, "ghost", "Режим призрака", "Ghost mode", "Автоматически уходить в офлайн", "Automatically go offline", "авто online offline");
        add(entries, "ghost", "Режим призрака", "Ghost mode", "Прочитать диалог при ответе", "Mark the dialog read when replying", "ответ reply read");
        add(entries, "ghost", "Отправка сообщений", "Sending messages", "Отправлять без звука по умолчанию", "Send silently by default", "тихая отправка silent sound");
        add(entries, "ghost", "Отправка сообщений", "Sending messages", "Отложить новый текст на 12 секунд", "Schedule new text 12 seconds later", "задержка отложенная отправка delay schedule");

        add(entries, "spy", "Шпион", "Spy", "Обход ограничений каналов", "Bypass channel restrictions", "недоступно unavailable");
        add(entries, "spy", "Шпион", "Spy", "Сохранять удалённые сообщения", "Keep deleted messages", "антиудаление deletions");
        add(entries, "spy", "Шпион", "Spy", "Сохранять сообщения ботов", "Keep bot messages", "бот bots");
        add(entries, "spy", "Шпион", "Spy", "Хранить удалённые сообщения", "Keep deleted messages for", "срок хранения retention");
        add(entries, "spy", "Шпион · Вид удалённых сообщений", "Spy · Deleted message appearance", "Полупрозрачные сообщения", "Semi-transparent messages", "прозрачность dim opacity");
        add(entries, "spy", "Шпион · Вид удалённых сообщений", "Spy · Deleted message appearance", "Значок удаления", "Deletion icon", "корзина крестик глаз trash cross eye");
        add(entries, "spy", "Шпион · Вид удалённых сообщений", "Spy · Deleted message appearance", "Цвет значка", "Icon color", "тема color");
        add(entries, "spy", "Шпион · Вид удалённых сообщений", "Spy · Deleted message appearance", "Одноцветные ответы", "Plain-color replies", "полосы эмодзи replies");
        add(entries, "spy", "Шпион · Данные на устройстве", "Spy · On-device data", "Очистить сохранённые удаления", "Clear saved deletions", "стереть clear local");
        add(entries, "spy", "Шпион", "Spy", "Дополнительный журнал", "Optional journal", "история history");
        add(entries, "journal", "Дополнительный журнал", "Optional journal", "Параметры и импорт базы", "History options and import", "json события происхождение import");
        add(entries, "journal", "Дополнительный журнал", "Optional journal", "Локальная история сообщений", "Local message history", "правки удаления history");
        add(entries, "journal", "Дополнительный журнал", "Optional journal", "Обновить журнал", "Refresh history", "история");
        add(entries, "journal", "Дополнительный журнал", "Optional journal", "Экспорт журнала в JSON", "Export history as JSON", "сохранить файл");
        add(entries, "journal", "Дополнительный журнал", "Optional journal", "Очистить локальную историю", "Clear local history", "стереть clear");

        add(entries, "general", "Основные · Перевод сообщений", "General · Message translation", "Показывать кнопку «Перевести»", "Show Translate button", "перевод translation");
        add(entries, "general", "Основные · Перевод сообщений", "General · Message translation", "Переводить чаты целиком", "Translate entire chats", "перевод translation");
        add(entries, "general", "Основные · Перевод сообщений", "General · Message translation", "Не переводить языки", "Do not translate languages", "исключения язык translate language");
        add(entries, "general", "Основные", "General", "Отключить округление чисел", "Use exact numbers", "счетчики 1k числа");
        add(entries, "general", "Основные", "General", "Показывать секунды", "Show seconds", "время timestamp");
        add(entries, "general", "Основные", "General", "Вибрация интерфейса", "Interface haptics", "вибро отклик feedback");
        add(entries, "general", "Основные", "General", "Фильтр Zalgo", "Zalgo filter", "символы combining");
        add(entries, "general", "Основные · Профиль", "General · Profile", "Скрыть номер телефона локально", "Hide phone number locally", "телефон phone");
        add(entries, "general", "Основные · Профиль", "General · Profile", "Показывать ID и DC", "Show ID and DC", "идентификатор bot api telegram");
        add(entries, "general", "Основные", "General", "Скорость загрузки и камера", "Transfers and camera", "параллельность скачать отправить запоминать камера зум недавние стикеры download upload parallelism zoom recent stickers");
        add(entries, "general", "Основные · Карты", "General · Maps", "Открывать точки в Яндекс Картах", "Open locations in Yandex Maps", "геопозиция маршрут yandex location");

        add(entries, "chats", "Чаты · Стикеры и эмодзи", "Chats · Stickers and emoji", "Размер стикеров", "Sticker size", "масштаб sticker scale");
        add(entries, "chats", "Чаты · Стикеры и эмодзи", "Chats · Stickers and emoji", "Скрыть время на стикерах", "Hide sticker timestamps", "timestamp");
        add(entries, "chats", "Чаты · Стикеры и эмодзи", "Chats · Stickers and emoji", "Скрыть реакции", "Hide reactions", "reaction");
        add(entries, "chats", "Чаты · Стикеры и эмодзи", "Chats · Stickers and emoji", "Системные эмодзи", "System emoji", "android смайлы");
        add(entries, "chats", "Чаты · Стикеры и эмодзи", "Chats · Stickers and emoji", "Быстрая реакция", "Quick reaction", "двойное нажатие double tap");
        add(entries, "chats", "Чаты · Стикеры и эмодзи", "Chats · Stickers and emoji", "Стикеры и наборы", "Stickers and packs", "менеджер установленные installed packs");
        add(entries, "chats", "Чаты · Двойное нажатие", "Chats · Double tap", "Входящие сообщения", "Incoming messages", "ответ реакция копировать double tap reply copy");
        add(entries, "chats", "Чаты · Двойное нажатие", "Chats · Double tap", "Исходящие сообщения", "Outgoing messages", "ответ реакция копировать double tap reply copy");
        add(entries, "chats", "Чаты · Двойное нажатие", "Chats · Double tap", "Скрыть боковую кнопку пересылки", "Hide side forward button", "forward");
        add(entries, "chats", "Чаты · Двойное нажатие", "Chats · Double tap", "Значок вместо «изменено»", "Icon instead of Edited", "карандаш pencil");
        add(entries, "chats", "Чаты · Камера и фото", "Chats · Camera and photos", "Камера, загрузки и недавние стикеры", "Camera, transfers and recent stickers", "параллельность download upload zoom");
        add(entries, "chats", "Чаты · Камера и фото", "Chats · Camera and photos", "Камера видеосообщений", "Video-message camera", "camera 1 camera 2");
        add(entries, "chats", "Чаты · Камера и фото", "Chats · Camera and photos", "Всегда отправлять фото в HD", "Send photos in HD by default", "качество high quality");
        add(entries, "chats", "Чаты · Локальные функции", "Chats · Local features", "Без рекламы Telegram", "No Telegram ads", "ads реклама sponsored");
        add(entries, "chats", "Чаты · Локальные функции", "Chats · Local features", "Работа в фоне", "Background operation", "батарея battery энергосбережение");
        add(entries, "chats", "Чаты · Папки и оформление", "Chats · Folders and appearance", "Папки с чатами", "Chat folders", "folder");
        add(entries, "chats", "Чаты · Папки и оформление", "Chats · Folders and appearance", "Обои и оформление сообщений", "Wallpaper and messages", "фон background");
        add(entries, "chats", "Чаты · Папки и оформление", "Chats · Folders and appearance", "Обои с устройства · GIF и видео", "Device wallpapers · GIF and video", "анимированные фон галерея гиф animated wallpaper gallery");

        add(entries, CUSTOMIZATION, "Внешний вид · Аватарки", "Appearance · Avatars", "Единое закругление", "Same rounding for forums", "форма аватарок квадрат круг avatar rounding square circle");
        add(entries, CUSTOMIZATION, "Внешний вид · Аватарки", "Appearance · Avatars", "Аватарка в островке", "Avatar camera animation", "анимация аватара камера островок вырез notch cutout animation");
        add(entries, CUSTOMIZATION, "Внешний вид · Список чатов", "Appearance · Chat list", "Текст в заголовке", "Title text", "имя аккаунта rebekka");
        add(entries, CUSTOMIZATION, "Внешний вид · Список чатов", "Appearance · Chat list", "Скрыть статус в заголовке", "Hide title status", "эмодзи звезда premium emoji");
        add(entries, CUSTOMIZATION, "Внешний вид · Список чатов", "Appearance · Chat list", "Статус Призрака в списке чатов", "Ghost status in the chat list", "значок ghost");
        add(entries, CUSTOMIZATION, "Внешний вид · Список чатов", "Appearance · Chat list", "Заголовок списка по центру", "Center chat-list title", "выравнивание title alignment");
        add(entries, CUSTOMIZATION, "Внешний вид · Список чатов", "Appearance · Chat list", "Снег в верхней панели", "Snow in the top bar", "эффект анимация animation");
        add(entries, CUSTOMIZATION, "Внешний вид · Папки", "Appearance · Folders", "Заголовки папок", "Folder titles", "названия иконки folder icons names");
        add(entries, CUSTOMIZATION, "Внешний вид · Папки", "Appearance · Folders", "Иконки из аккаунта", "Account folder icons", "эмодзи emoji");
        add(entries, CUSTOMIZATION, "Внешний вид · Папки", "Appearance · Folders", "Счётчики уведомлений", "Notification badges", "числа непрочитанные unread");
        add(entries, CUSTOMIZATION, "Внешний вид · Папки", "Appearance · Folders", "Скрыть «Все чаты»", "Hide All Chats", "folder папка");
        add(entries, CUSTOMIZATION, "Внешний вид · Папки", "Appearance · Folders", "Редактор папок", "Folder editor", "порядок состав");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Снег в боковом меню", "Snow in the side menu", "эффект анимация animation");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Мой профиль", "My profile", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Сменить статус", "Change status", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Архив чатов", "Archived chats", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Создать группу", "New group", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Создать секретный чат", "New secret chat", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Создать канал", "New channel", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Контакты", "Contacts", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Звонки", "Calls", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Избранное", "Saved Messages", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Настройки Telegram", "Telegram settings", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Браузер: закладки", "Browser: bookmarks", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Сканировать QR-код", "Scan QR code", "показывать пункт menu visibility");
        add(entries, CUSTOMIZATION, "Внешний вид · Боковое меню", "Appearance · Side menu", "Закрыть приложение", "Close app", "показывать пункт menu visibility");
        return Collections.unmodifiableList(entries);
    }
}
