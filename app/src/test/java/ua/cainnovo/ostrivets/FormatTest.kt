package ua.cainnovo.ostrivets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatTest {
    @Test fun countdown() {
        assertEquals("4:32", Format.countdown(272_000))
        assertEquals("0:01", Format.countdown(1))
        assertEquals("1:04:05", Format.countdown(3_845_000))
        assertEquals("0:00", Format.countdown(-5))
    }

    @Test fun findClock() {
        assertEquals("04:32", Format.findClock("Залишилося 04:32"))
        assertEquals("1:04:32", Format.findClock("1:04:32"))
        assertNull(Format.findClock("Таймер"))
        assertNull(Format.findClock(null))
    }

    @Test fun exactClock() {
        assertEquals("4:59", Format.exactClock(" 4:59 "))
        assertEquals("1:04:32", Format.exactClock("1:04:32"))
        assertNull(Format.exactClock("Закінчиться о 07:20"))
        assertNull(Format.exactClock(null))
    }

    @Test fun speed() {
        assertEquals("0 КБ/с", Format.speed(200))
        assertEquals("512 КБ/с", Format.speed(512 * 1024))
        assertEquals("1,2 МБ/с", Format.speed(1_300_000))
        assertEquals("25 МБ/с", Format.speed(25L * 1024 * 1024))
    }

    @Test fun statusToggle() {
        val two = listOf(Status.SOUND, Status.WIFI)
        assertEquals(listOf(Status.WIFI, Status.BATTERY), Status.toggle(two, Status.BATTERY))
        assertEquals(listOf(Status.TIME), Status.toggle(two, Status.TIME))
        assertEquals(listOf(Status.WIFI), Status.toggle(listOf(Status.TIME), Status.WIFI))
        assertEquals(listOf(Status.WIFI), Status.toggle(two, Status.SOUND))
        assertEquals(two, Status.parse(Status.save(two)))
        assertEquals(emptyList<Status>(), Status.parse(""))
    }

    @Test fun lowBattery() {
        val b = LowBattery()
        // Запуск із низьким зарядом сам попередження не дає.
        assertEquals(false, b.update(18, false))
        assertEquals(true, b.update(10, false))
        assertEquals(false, b.update(9, false))

        val x = LowBattery()
        assertEquals(false, x.update(21, false))
        assertEquals(true, x.update(20, false))
        assertEquals(false, x.update(21, false))
        assertEquals(false, x.update(20, false))
        // Коротке заряджання нижче порога не повторює попередження, повне скидає.
        assertEquals(false, x.update(15, true))
        assertEquals(false, x.update(15, false))
        assertEquals(false, x.update(60, true))
        assertEquals(true, x.update(20, false))
        assertEquals(true, x.update(10, false))
    }

    @Test fun panel() {
        val s = Settings(left = listOf(Status.TIME), right = listOf(Status.BATTERY))
        val some = StatusData(wifi = 3, nfc = true, sound = Sound.VIBRATE)
        assertEquals(
            listOf(listOf(Status.SOUND, Status.WIFI, Status.MOBILE, Status.SPEED, Status.NFC)),
            Status.panelRows(s, some),
        )
        assertEquals(emptyList<List<Status>>(), Status.panelRows(s.copy(panel = emptySet()), some))
        val all = StatusData(
            wifi = 4, sound = Sound.SILENT, dnd = true, nfc = true, bluetooth = true, dataSaver = true,
            location = true, powerSave = true, hotspot = true, vpn = true, alarm = "06:00",
        )
        val rows = Status.panelRows(s, all)
        assertEquals(3, rows.size)
        assertEquals(all.let { d -> Status.forPanel.count { it.isActive(d) && it != Status.BATTERY } }, rows.sumOf { it.size })
        rows.forEach { row ->
            val width = row.sumOf { it.panelWidth } + (row.size - 1) * Status.PANEL_GAP
            assertEquals(true, width <= Status.PANEL_WIDTH - 32)
        }
    }

    @Test fun geometry() {
        val m = Measure { t, sp -> t.length * sp * 0.55f }
        val g = Geometry(Settings(), Camera(540, 53, 60), 3f, 1f, 1080, StatusData(), m)
        val pill = g.pill(StatusEvent)
        val card = g.card(StatusEvent, 1)
        assertEquals(180f, pill.left + pill.width / 2, 0.01f)
        assertEquals(336f, card.width, 0.01f)
        assertEquals(12f, card.left, 0.01f)
        assertEquals(pill.top, card.top, 0.01f)
        assertEquals(true, card.height > pill.height)
        val short = NoteEvent("k", "p", "Олена", "Привіт", null, null, false)
        val long = short.copy(text = "слово ".repeat(80))
        val h = g.card(long, 0).height
        assertEquals(true, h > g.card(short, 0).height)
        assertEquals(h, g.card(long.copy(text = "слово ".repeat(300)), 0).height, 0.01f)
    }

    @Test fun compactWidth() {
        val m = Measure { t, sp -> t.length * sp * 0.55f }
        val g = Geometry(Settings(widthDp = 120), Camera(540, 53, 60), 3f, 1f, 1080, StatusData(), m)
        fun music(t: String, a: String) = g.pill(MusicEvent("p", t, a, null, true))
        fun note(t: String) = g.pill(NoteEvent("k", "p", "Олена", t, null, null, false))
        val short = music("Bartky", "Zlospiv")
        val long = music("Дуже довга назва треку про щось", "Ще довше ім'я виконавця")
        assertEquals(true, short.width < long.width)
        assertEquals(true, music("слово ".repeat(40), "a").width <= 280f)
        listOf(short, long, note("Добре")).forEach { assertEquals(180f, it.left + it.width / 2, 0.01f) }
        // Довге повідомлення від короткого відправника не лишає ліву половину порожньою.
        assertEquals(note("слово ".repeat(5)).width, note("слово ".repeat(50)).width, 25f)
        val timer = TimerEvent("t", "p", null, "4:32", false, actions = emptyList(), open = null)
        assertEquals(g.pill(timer).width, g.pill(timer.copy(text = "9:11")).width, 0.01f)
    }

    @Test fun uneven() {
        val m = Measure { t, sp -> t.length * sp * 0.55f }
        fun g(on: Boolean) =
            Geometry(Settings(), Camera(540, 53, 60), 3f, 1f, 1080, StatusData(), m, uneven = on)
        val low = BriefEvent(BriefKind.LOW_BATTERY, 0, 0, "20%", title = "", detail = "")
        val music = MusicEvent("p", "Дуже довга назва ".repeat(5), "", null, true)
        for (e in listOf(low, music)) {
            val even = g(false).pill(e)
            val own = g(true).pill(e)
            assertEquals(true, own.width < even.width)
            // Жоден бік не довший, ніж у рівному, і камера лишається всередині.
            assertEquals(true, own.left >= even.left - 0.01f)
            assertEquals(true, own.left + own.width <= even.left + even.width + 0.01f)
            assertEquals(true, own.left < 170f && own.left + own.width > 190f)
        }
        val (l, r) = g(false).sides(g(false).pill(music), Geometry.EDGE)
        assertEquals(l, r, 0.01f)
    }

    @Test fun alertNews() {
        val n = AlertNews()
        assertEquals(false, n.update(AlertState.UNKNOWN))
        assertEquals(false, n.update(AlertState.CLEAR))
        assertEquals(true, n.update(AlertState.RED))
        // Не встигли показати, дані зникли й повернулися: новина лишається.
        assertEquals(false, n.update(AlertState.UNKNOWN))
        assertEquals(true, n.update(AlertState.RED))
        n.shown()
        assertEquals(false, n.update(AlertState.YELLOW))
        assertEquals(false, n.update(AlertState.UNKNOWN))
        assertEquals(true, n.update(AlertState.CLEAR))
        // Тривога, що вже триває під час запуску.
        assertEquals(true, AlertNews().update(AlertState.RED))
    }

    @Test fun badgePlace() {
        val alarm = Ambient(alert = Alert(AlertState.RED))
        val music = MusicEvent("p", "t", "a", null, true)
        assertEquals(false, Ui(music).badge(Settings(), alarm))
        assertEquals(true, Ui(music).badge(Settings(badgeAlways = true), alarm))
        val note = NoteEvent("k", "p", "Олена", "Привіт", null, null, false)
        val one = NotesEvent(listOf(note), null)
        val two = NotesEvent(listOf(note, note.copy(key = "k2")), null)
        assertEquals(false, Ui(one).badge(Settings(), alarm))
        assertEquals(false, Ui(two).badge(Settings(), alarm))
        assertEquals(false, Ui(two).badge(Settings(badgeAlways = true), alarm))
        assertEquals(true, Ui(StatusEvent).badge(Settings(), alarm))
        assertEquals(false, Ui(AmbientEvent(alarm)).badge(Settings(), alarm))
        assertEquals(false, Ui(music).badge(Settings(badgeAlways = true), Ambient(alert = Alert(AlertState.CLEAR))))
    }

    @Test fun privacy() {
        val e = NoteEvent("k", "p", "Олена", "Привіт", null, null, false, app = "Месенджер")
        fun look(x: Privacy) = Settings().withPrivacy("p", x)
            .let { CompactSize.noteName(e, it) to CompactSize.notePreview(e, it) }
        assertEquals("Олена" to "Привіт", look(Privacy.FULL))
        assertEquals("Олена" to null, look(Privacy.NO_TEXT))
        assertEquals("Месенджер" to null, look(Privacy.APP_ONLY))
        val hidden = Settings().withPrivacy("p", Privacy.APP_ONLY).withPrivacy("p", Privacy.HIDDEN)
        assertEquals(setOf("p"), hidden.blocked)
        assertEquals(Privacy.FULL, hidden.withPrivacy("p", Privacy.FULL).privacy("p"))
    }

    @Test fun meetings() {
        val min = 60_000L
        val a = MeetingEvent(1, 100 * min, 160 * min, "А")
        val b = MeetingEvent(2, 103 * min, 130 * min, "Б")
        val all = listOf(b, a)
        fun at(m: Long, gone: Set<String> = emptySet()) = Meetings.current(all, m * min, 15 * min, gone)?.title
        assertNull(at(84))
        assertEquals("А", at(85))
        assertEquals("А", at(104))
        assertEquals("Б", at(105))
        assertNull(at(108))
        assertEquals("Б", at(90, setOf(a.id)))
        assertEquals(85 * min, Meetings.nextChange(all, 0, 15 * min))
        assertEquals("15 хв", Meetings.left(100 * min, 85 * min))
        assertEquals("1 хв", Meetings.left(100 * min, 100 * min - 1))
        assertEquals("зараз", Meetings.left(100 * min, 100 * min))
    }

    @Test fun meetingLink() {
        assertEquals("https://meet.google.com/abc-defg-hij", Meetings.link(null, "Ось: https://meet.google.com/abc-defg-hij."))
        assertEquals(
            "https://us02web.zoom.us/j/123?pwd=a&x=1",
            Meetings.link("", "<a href=\"https://us02web.zoom.us/j/123?pwd=a&amp;x=1\">Zoom</a>"),
        )
        assertEquals(true, Meetings.link("https://teams.microsoft.com/l/meetup-join/19%3a/0") != null)
        for (t in listOf("https://evil.com/meet.google.com/abc", "https://notzoom.us/j/1", "http://meet.google.com/abc", "Кабінет 12")) {
            assertNull(t, Meetings.link(t))
        }
    }

    @Test fun hidingApps() {
        val on = Env(running = true, screenOn = true, app = "p")
        val s = Settings(hideFullscreen = false)
        assertNull(on.hiddenBecause(s))
        assertNull(on.copy(fullscreen = true).hiddenBecause(s))
        assertEquals(true, on.copy(kind = AppKind.GAME).hiddenBecause(s) != null)
        assertEquals(true, on.copy(kind = AppKind.PHOTO).hidingApp(s))
        assertEquals(false, on.copy(kind = AppKind.VIDEO).hidingApp(s))
        assertEquals(true, on.copy(kind = AppKind.VIDEO, fullscreen = true).hidingApp(s))
        assertEquals(true, on.hidingApp(s.copy(hideIn = mapOf("p" to true))))
        assertEquals(false, on.copy(kind = AppKind.GAME).hidingApp(s.copy(hideIn = mapOf("p" to false))))
        assertEquals(AppKind.PHOTO, Apps.kind("com.sec.android.gallery3d", -1))
        assertEquals(AppKind.OTHER, Apps.kind("x", null))
    }

    @Test fun transferMeter() {
        val kb = 1024L
        var now = 10_000L
        fun TransferMeter.go(sent: Long, got: Long, times: Int = 1) = repeat(times) {
            now += 500
            step(sent * kb, got * kb, now)
        }
        // Текст і дрібниці потоку не викликають.
        val quiet = TransferMeter()
        quiet.go(8, 30, 20)
        assertEquals(false, quiet.active)

        // Фото: один короткий сплеск видно щонайменше 2,5 секунди.
        val photo = TransferMeter()
        photo.go(180, 5)
        assertEquals(true, photo.active && photo.up && photo.flowing)
        photo.go(0, 0, 4)
        assertEquals(true, photo.active)
        assertEquals(false, photo.flowing)
        photo.go(0, 0, 2)
        assertEquals(false, photo.active)

        // Лічильник, що оновлюється раз на секунду, передачу не перериває.
        val file = TransferMeter()
        repeat(6) { file.go(0, 0); file.go(3000, 20) }
        assertEquals(true, file.active && file.up && file.flowing)
        assertEquals(18_000 * kb, file.bytes)

        // Завантаження: підтвердження отриманого не видають себе за надсилання.
        val down = TransferMeter()
        down.go(90, 4000, 4)
        assertEquals(true, down.active)
        assertEquals(false, down.up)

        // Одна картинка під час гортання чату.
        val picture = TransferMeter()
        picture.go(5, 1200)
        picture.go(0, 0, 3)
        assertEquals(false, picture.active)
    }

    @Test fun sizes() {
        val mb = 1024 * 1024L
        assertEquals("4,2 МБ", Format.size(42 * mb / 10 + 1))
        assertEquals("48 МБ", Format.size(48 * mb))
        assertEquals("1,5 ГБ", Format.size(1536 * mb))
    }

    @Test fun transferMerge() {
        val measured = UploadEvent("t", "Telegram", bytes = 5_000_000, speed = 1_048_576, flowing = false)
        val note = LiveEvent(LiveKind.PROGRESS, "k", "t", "Telegram", "Надсилання відео…", up = true)
        // Стискання, передача без сповіщення й передача з відсотком: одна подія, острівець не перемикається.
        val preparing = UploadEvent.of(note, null, 0)
        val moving = UploadEvent.of(note.copy(progress = 0.42f), measured, 0)
        assertEquals(measured.id, preparing.id)
        assertEquals(measured.id, moving.id)
        assertEquals(true, preparing.preparing)
        assertEquals(false, moving.preparing)
        assertEquals(42, moving.percent)
        assertEquals(1f, moving.pace, 0.01f)
        assertEquals(true, moving.flowing)
        // Друга передача того самого застосунку й інший напрямок вимірювання собі не беруть.
        assertEquals(0L, UploadEvent.of(note, measured, 1).bytes)
        assertEquals(0L, UploadEvent.of(note.copy(up = false), measured, 0).bytes)
    }

    @Test fun transferNote() {
        assertEquals(true, LiveText.isTransfer(0, 100, true, true))
        assertEquals(true, LiveText.isTransfer(11, 100, false, null))
        assertEquals(false, LiveText.isTransfer(100, 100, false, true))
        assertEquals(false, LiveText.isTransfer(0, 0, true, false))
        assertEquals(false, LiveText.isTransfer(0, 0, false, true))
    }

    @Test fun direction() {
        assertEquals(true, LiveText.isUp("Telegram Надсилання відео…"))
        assertEquals(false, LiveText.isUp("Завантаження файлу"))
        assertEquals(true, LiveText.isUp("Вивантаження 1 файлу"))
        assertNull(LiveText.isUp("Оновлення"))
        assertNull(LiveText.isUp("upload download"))
    }

    @Test fun streamPath() {
        val hole = Hole(100f, 16f, 10f)
        val p = StreamPath(30f, 170f, 16f, 32f, hole)
        var last = p.x[0]
        for (i in 0..StreamPath.SIZE) {
            // Камеру потік не зачіпає, за край не виходить, зверху не йде.
            val d = Math.hypot((p.x[i] - 100f).toDouble(), (p.y[i] - 16f).toDouble())
            assertEquals(true, d - p.narrow * (1 - p.free[i]) >= 10.0)
            assertEquals(true, p.y[i] + p.narrow <= 32f && p.y[i] >= 16f - 0.01f)
            assertEquals(true, p.x[i] >= last)
            last = p.x[i]
        }
        assertEquals(29f, p.y.max(), 0.1f)
        assertEquals(16f, p.y[0], 0.01f)
        val flat = StreamPath(0f, 100f, 20f, 40f, null)
        assertEquals(20f, flat.y[150], 0.01f)
    }

    @Test fun peek() {
        val m = Measure { t, sp -> t.length * sp * 0.55f }
        fun g(s: Settings, uneven: Boolean = false) =
            Geometry(s, Camera(540, 72, 60), 3f, 1f, 1080, StatusData(), m, uneven = uneven)
        val short = NoteEvent("k", "p", "Олена", "Привіт", null, null, false)
        val long = short.copy(text = "Дуже довге повідомлення ".repeat(8))
        for (uneven in listOf(false, true)) for (e in listOf(short, long)) {
            val pill = g(Settings(), uneven).pill(e)
            val big = g(Settings(), uneven).peek(e)
            // Росте лише вниз і в боки.
            assertEquals(pill.top, big.top, 0.01f)
            assertEquals(true, big.left <= pill.left && big.left + big.width >= pill.left + pill.width)
            assertEquals(true, big.height > pill.height && big.left >= 0f && big.left + big.width <= 360f)
        }
        val s = Settings()
        assertEquals(18f, g(s).peek(long).height - g(s).peek(short).height, 0.01f)
        // Прихований текст: острівець лише трохи більший.
        val hidden = s.withPrivacy("p", Privacy.NO_TEXT)
        assertEquals(8f, g(hidden).peek(long).height - g(hidden).pill(long).height, 0.01f)
        assertNull(CompactSize.peekText(long, hidden))
    }

    @Test fun pictures() {
        assertEquals(true, Pictures.isLabel("🖼 Фото"))
        assertEquals(true, Pictures.isLabel("😀 Sticker"))
        assertEquals(true, Pictures.isLabel(""))
        assertEquals(false, Pictures.isLabel("Глянь, яке фото"))
        // Широке фото на всю ширину, високе обмежене по висоті, наліпка менша.
        assertEquals(150f, Geometry.imageHeight(0.5f, false, 300f), 0.01f)
        assertEquals(170f, Geometry.imageHeight(1.8f, false, 300f), 0.01f)
        assertEquals(110f, Geometry.imageHeight(1f, true, 300f), 0.01f)
    }

    @Test fun ago() {
        assertEquals("щойно", Format.ago(-5_000))
        assertEquals("5 хв", Format.ago(5 * 60_000L + 100))
        assertEquals("2 год", Format.ago(150 * 60_000L))
        assertEquals("3 дн", Format.ago(80 * 3_600_000L))
    }

    @Test fun notes() {
        fun note(k: String, t: String = "текст") = NoteEvent(k, "p", "Олена", t, null, null, false)
        val e = NotesEvent(listOf(note("a"), note("b", "слово ".repeat(60)), note("c")), "b")
        assertEquals(1, e.index)
        assertEquals("a", e.copy(viewed = "немає").current.key)
        val m = Measure { t, sp -> t.length * sp * 0.55f }
        val g = Geometry(Settings(widthDp = 100), Camera(540, 53, 60), 3f, 1f, 1080, StatusData(), m)
        val one = NotesEvent(listOf(note("a")), null)
        assertEquals(g.pill(note("a")).width, g.pill(one).width, 0.01f)
        assertEquals(true, g.pill(e).width < g.pill(one).width)
        assertEquals(true, g.card(e, 0).height > g.card(e.copy(viewed = "a"), 0).height)
        assertEquals(true, g.card(e, 0).top + g.card(e, 0).height < 320f)
    }

    @Test fun alert() {
        val red = Alert.parse("Повітряна тривога", "Триває з 11:40", "Червоний рівень\nракети", "Громада")
        assertEquals(AlertState.RED, red.state)
        assertEquals("11:40", red.since)
        assertEquals(AlertState.YELLOW, Alert.parse("Повітряна тривога", "Триває з 11:40", "Жовтий рівень\nдрони", "").state)
        // Рівень невідомий або інша загроза: червоний.
        assertEquals(AlertState.RED, Alert.parse("Повітряна тривога", "Триває зараз", "", "").state)
        assertEquals(AlertState.RED, Alert.parse("Тривога", "Триває з 11:40", "Загроза артобстрілу", "").state)
        val clear = Alert.parse("Тривоги немає", "Тихо з учора 23:10", "Остання тривала 45 хв", "")
        assertEquals(AlertState.CLEAR, clear.state)
        assertEquals("23:10", clear.since)
        // Час даних не є часом початку.
        assertNull(Alert.parse("Тривоги немає", "Дані на 12:03", "", "").since)
        // «Тихо» лише тоді, коли це сказано прямо.
        for (t in listOf("Немає свіжих даних", "Немає даних", "", "Натисніть, щоб обрати громаду", "Тривоги", "Тихо")) {
            assertEquals(t, AlertState.UNKNOWN, Alert.parse(t, "Тихо з 09:14", "Тоді тривоги не було", "").state)
        }
    }

    @Test fun alertMinutes() {
        fun at(since: String) = Alert.parse("Повітряна тривога", since, "Червоний рівень\nракети", "Запоріжжя")
        assertEquals(68, at("Триває з 12:16").minutes(13 * 60 + 24))
        assertEquals(60, at("Триває з учора 23:30").minutes(30))
        assertEquals(60, at("Триває з 23:30").minutes(30))
        assertNull(at("Триває з 17.12 23:10").minutes(30))
        assertNull(at("Триває зараз").minutes(30))
        assertEquals("Червоний рівень · ракети", at("Триває з 12:16").threat)
    }

    @Test fun badge() {
        val m = Measure { t, sp -> t.length * sp * 0.55f }
        fun g(badge: Boolean) =
            Geometry(Settings(widthDp = 100), Camera(540, 53, 60), 3f, 1f, 1080, StatusData(), m, badge)
        val note = NoteEvent("k", "p", "Юрій Тимошенко", "Так", null, null, false)
        assertEquals(false, g(true).badgeLeft(note))
        // Праворуч вільно, тож трикутник не розширює острівець.
        assertEquals(g(false).pill(note).width, g(true).pill(note).width, 0.01f)
    }

    @Test fun liveText() {
        assertEquals("250 м", LiveText.distance("250 м · Капушанська вулиця"))
        assertEquals("1,2 км", LiveText.distance("Через 1,2 км праворуч"))
        assertNull(LiveText.distance("12 хв, 5 месенджерів"))
        assertEquals("Капушанська вулиця", LiveText.withoutDistance("250 м · Капушанська вулиця"))
        assertEquals(true, LiveText.isAnswer("Відповісти"))
        assertEquals(true, LiveText.isEnd("Завершити виклик"))
        assertEquals(false, LiveText.isEnd("Вимкнути мікрофон"))
        val nav = LiveEvent(LiveKind.NAV, "k", "p", "250 м", "у напрямку Капушанська")
        assertEquals("250 м", nav.distance)
        assertEquals("у напрямку Капушанська", nav.street)
        val order = listOf(LiveKind.INCOMING, LiveKind.NAV, LiveKind.CALL, LiveKind.PROGRESS)
            .map { LiveText.rank(nav.copy(kind = it)) }
        assertEquals(order.sorted(), order)
    }

    @Test fun bubble() {
        val m = Measure { t, sp -> t.length * sp * 0.55f }
        val g = Geometry(Settings(maxWidthDp = 340), Camera(540, 53, 60), 3f, 1f, 1080, StatusData(), m, false, true)
        val pill = g.pill(MusicEvent("p", "Дуже довга назва ".repeat(4), "Довгий виконавець ".repeat(4), null, true))
        val b = g.bubble(pill)
        assertEquals(true, b.left + b.width <= 360f)
        assertEquals(180f, pill.left + pill.width / 2, 0.01f)
    }

    @Test fun position() {
        val m = MusicEvent("p", "t", "a", null, true, durationMs = 10_000, positionMs = 2_000, positionTime = 100)
        assertEquals(5_000L, m.positionAt(3_100))
        assertEquals(10_000L, m.positionAt(60_000))
        assertEquals(2_000L, m.copy(playing = false).positionAt(3_100))
        assertEquals("0:50", Format.clock(50_900))
    }

    @Test fun duration() {
        assertEquals("38 хв", Format.duration(38 * 60_000L))
        assertEquals("1 год 38 хв", Format.duration(98 * 60_000L))
        assertEquals("2 год", Format.duration(120 * 60_000L))
    }
}
