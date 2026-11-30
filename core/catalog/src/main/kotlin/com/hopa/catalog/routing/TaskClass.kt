package com.hopa.catalog.routing

/**
 * The task family a goal belongs to, used to remember which app the person
 * chose last time ("taxi → Uber"). Unknown goals get no class, so HOPA never
 * builds a preference out of a one-off sentence.
 *
 * Matching is keyword-based and deliberately small: a wrong class is worse than
 * no memory, and the person can always pick another app.
 */
enum class TaskClass(val label: String) {
    TAXI("taxi"),
    FOOD("food"),
    GROCERY("groceries"),
    HOTEL("hotel"),
    FLIGHT("flight"),
    CALENDAR("calendar"),
    MESSAGE("message"),
    MUSIC("music"),
    NAVIGATION("navigation"),
    NOTES("notes"),
    REMINDER("reminder"),
    PHOTO("photo"),
    FILES("files"),
    SHOP("shopping"),
    ;

    companion object {
        private val KEYWORDS: Map<TaskClass, List<String>> = mapOf(
            TAXI to listOf("taxi", "cab", "ride", "uber", "lyft", "такси", "מונית"),
            FOOD to listOf(
                "food", "eat", "dinner", "lunch", "restaurant", "pizza", "sushi",
                "еда", "доставка", "אוכל", "מסעדה",
            ),
            GROCERY to listOf(
                "grocery", "groceries", "supermarket", "продукты", "супермаркет",
                "קניות", "סופרמרקט",
            ),
            HOTEL to listOf("hotel", "stay", "booking", "отель", "гостиница", "מלון"),
            FLIGHT to listOf(
                "flight", "fly", "airline", "airport", "самолет", "билет", "рейс",
                "טיסה", "שדה תעופה",
            ),
            CALENDAR to listOf(
                "calendar", "event", "meeting", "appointment", "календарь", "встреча",
                "יומן", "פגישה",
            ),
            MESSAGE to listOf(
                "message", "text", "whatsapp", "telegram", "sms", "написать",
                "сообщение", "הודעה", "וואטסאפ",
            ),
            MUSIC to listOf("music", "song", "playlist", "spotify", "музыка", "מוזיקה"),
            NAVIGATION to listOf(
                "navigate", "directions", "address", "route", "маршрут", "адрес",
                "ניווט", "כתובת",
            ),
            NOTES to listOf("note", "notes", "заметка", "записка", "פתק", "הערה"),
            REMINDER to listOf("remind", "reminder", "напоминание", "תזכורת"),
            PHOTO to listOf("photo", "picture", "camera", "фото", "снимок", "תמונה"),
            FILES to listOf("file", "document", "pdf", "файл", "документ", "קובץ"),
            SHOP to listOf(
                "buy", "shop", "shopping", "store", "купить",
                "קניות", "לקנות",
            ),
        )

        /** The best class for [goal], or null when no keyword matches. */
        fun of(goal: String): TaskClass? {
            val text = goal.lowercase()
            var best: TaskClass? = null
            var bestLength = 0
            for ((task, words) in KEYWORDS) {
                for (word in words) {
                    if (word.length > bestLength && text.contains(word)) {
                        best = task
                        bestLength = word.length
                    }
                }
            }
            return best
        }
    }
}
