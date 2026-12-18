package it.riccardo.listen

import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    private val now = System.currentTimeMillis()
    private val audios = listOf(0L, 1L, 2L, 26L, 27L).mapIndexed { i, h ->
        Audio(Uri.parse("content://x/$i"), "PTT-$i.opus", now - h * 3_600_000 - 60_000)
    }
    private val info: suspend (Uri) -> AudioInfo = { u ->
        val n = u.lastPathSegment!!.toInt()
        AudioInfo(7_000L + n * 13_000, List(BAR_COUNT) { 0.2f + 0.8f * abs(sin(it * (0.4f + n * 0.13f))) })
    }

    @Test fun home() {
        rule.setContent {
            ListenTheme(false) {
                HomeScreen(audios, setOf("PTT-3.opus", "PTT-4.opus"),
                    Playback(audios[1].uri, true, 8_000, 20_000), 1.5f, true, false, null, info,
                    {}, {}, {}, { _, _ -> }, {},
                    listOf(VoiceNotice("Marco", audios[0].modified, 7), VoiceNotice("Calcetto: Luca", audios[2].modified, 33)),
                    mapOf("PTT-0.opus" to "Ciao, sono in ritardo di 10 minuti, ci vediamo davanti alla stazione."))
            }
        }
        rule.onRoot().captureRoboImage("../home.png")
    }

    @Test fun settings() {
        rule.setContent {
            ListenTheme(false) {
                SettingsScreen(listOf(Uri.parse("content://a/tree/primary%3AAndroid%2Fmedia%2Fcom.whatsapp%2FWhatsApp%2FMedia%2FWhatsApp%20Voice%20Notes")), {}, {}, {}, false, {}, true, {}, true, {}, ModelState.Missing, {}, {}, RemoteSettings(true, "192.168.1.10:8765", "", "abc"), {})
            }
        }
        rule.onRoot().captureRoboImage("../settings.png")
    }

    @Test fun sender() {
        val list = listOf(VoiceNotice("Anna", 1_000_000, 12), VoiceNotice("Bea", 1_030_000, 40))
        assertEquals("Anna", matchSender(1_005_000, 12_400, list))
        assertEquals("Bea", matchSender(1_005_000, 40_000, list))
        assertEquals(null, matchSender(1_005_000, 25_000, list))
        assertEquals(null, matchSender(9_000_000, 12_000, list))
        assertEquals(null, matchSender(1_005_000, 12_000, list + VoiceNotice("Carlo", 1_010_000, 12)))
    }

    @Test fun queue() {
        assertEquals(listOf(audios[3], audios[1], audios[0]), queueFrom(audios[3], audios, setOf("PTT-2.opus"), true))
        assertEquals(listOf(audios[3]), queueFrom(audios[3], audios, emptySet(), false))
    }

    @Test fun service() {
        val controller = org.robolectric.Robolectric.buildService(PlaybackService::class.java)
        controller.create().destroy()
    }

    @Test fun servers() {
        assert(allowedServer(normalize("192.168.1.10:8765")))
        assert(allowedServer("http://100.101.2.3:8765"))
        assert(allowedServer("https://example.org"))
        assert(!allowedServer("http://example.org"))
        assert(!allowedServer("http://8.8.8.8:8765"))
        assert(!allowedServer("http://192.168.1.10.example.org"))
    }

    // Parla con il server vero, se è acceso (NAS_TEST = indirizzo, NAS_TOKEN = token)
    @Test fun nas() {
        val address = System.getenv("NAS_TEST") ?: return
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val good = RemoteSettings(true, "10.255.255.1:1", address, System.getenv("NAS_TOKEN")!!)
        kotlinx.coroutines.runBlocking {
            assertEquals("Token errato.", Remote.test(good.copy(home = "", token = "x")))
            val file = java.io.File("/tmp/it.opus")
            val uri = Uri.parse("content://nas/it")
            org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStream(uri, file.inputStream())
            val text = Remote.transcribe(context, uri, good.copy(home = ""))
            assert("stazione" in text) { text }
        }
    }

    @Test fun chunks() {
        val rate = 1000
        val audio = FloatArray(70_000) { if (it in 26_000..26_500) 0f else 0.5f }
        val sizes = mutableListOf<Int>()
        val chunker = Chunker()
        audio.toList().chunked(700).forEach { part -> chunker.add(part.toFloatArray(), rate) { c, _ -> sizes.add(c.size) } }
        chunker.finish(rate) { c, _ -> sizes.add(c.size) }
        assertEquals(70_000, sizes.sum())
        assert(sizes[0] in 26_000..26_500) { sizes }
        assert(sizes.all { it <= 30_000 })
    }

    @Test fun extractModel() {
        val source = System.getenv("MODEL_TAR")?.let { java.io.File(it) } ?: return
        val target = java.nio.file.Files.createTempDirectory("m").toFile()
        source.inputStream().buffered().use { ModelStore.extract(it, target) }
        assertEquals(MODEL_FILES.toSet(), target.list()!!.toSet())
        target.deleteRecursively()
    }

    @Test fun bars() {
        assertEquals(BAR_COUNT, toBars(listOf(10, 50, 20)).size)
        assertEquals(BAR_COUNT, toBars(emptyList()).size)
        assertEquals(1f, toBars(List(360) { it }).max(), 0.001f)
    }

    private fun entries(): List<HistoryEntry> {
        val d = java.util.Calendar.getInstance().apply { set(2026, 9, 25, 11, 40) }.timeInMillis
        return listOf(
            HistoryEntry("PTT-a.opus", d, 23_000, "Marco", "Beh dai se riesci ad arrivare al punto che hai voglia di andare a lavorare dai speriamo magari riesci a trovare un posto fisso, capito? magari esce di entrare di ruolo. Comunque farlo sempre insieme è meglio."),
            HistoryEntry("PTT-b.opus", d - 14 * 86_400_000L, 41_000, null, "Ciao Riccardo come va? Com'è andato il weekend, l'ambiente, ti sono piaciuti le lezioni e i professori? Spero che tu abbia fatto anche amicizia col gruppo."),
            HistoryEntry("PTT-20260904-WA0001.opus", timeFromName("PTT-20260904-WA0001.opus")!!, 0, null, "Ciao Ricky volevo dirti una cosa."),
        )
    }

    @Test fun history() {
        rule.setContent {
            ListenTheme(false) {
                HistoryScreen(entries(), {}, {}, {}, bottomBar = { SectionTabs(1) {} })
            }
        }
        rule.onRoot().captureRoboImage("../history.png")
    }

    @Test fun historyCodec() {
        val tricky = HistoryEntry("a\tb\\c.opus", 5L, 1500, "Anna\tX", "riga1\nriga2\t\\n finale\r")
        val back = decode(encode(listOf(tricky, tricky.copy(id = "z", sender = null))))
        assertEquals(tricky.copy(text = "riga1\nriga2\t\\n finale"), back[0])
        assertEquals(null, back[1].sender)
        assertEquals(emptyList<HistoryEntry>(), decode("garbage\nx\ty"))
        assertEquals(2, filterHistory(entries(), "ciao").size)
        assertEquals(1, filterHistory(entries(), "marco").size)
        assertEquals(3, filterHistory(entries(), "  ").size)
    }

    @Test fun historyStore() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        context.getSharedPreferences("transcripts", android.content.Context.MODE_PRIVATE).edit()
            .putString("PTT-20260904-WA0001.opus", "vecchia trascrizione").commit()
        // migrazione dalle preferenze
        val migrated = HistoryStore.load(context, force = true)
        assertEquals(listOf("vecchia trascrizione"), migrated.map { it.text })
        assert(context.getSharedPreferences("transcripts", android.content.Context.MODE_PRIVATE).all.isEmpty())
        entries().forEach { HistoryStore.add(context, it) }
        HistoryStore.add(context, entries()[0].copy(text = "aggiornato"))   // stesso id: sostituisce
        val fresh = HistoryStore.load(context, force = true)
        assertEquals(listOf("PTT-a.opus", "PTT-b.opus", "PTT-20260904-WA0001.opus"), fresh.map { it.id })
        assertEquals("aggiornato", fresh[0].text)
        assert(HistoryStore.size(context) in 1..2000)
        assertEquals(2, HistoryStore.remove(context, setOf("PTT-b.opus")).size)
        assertEquals(0, HistoryStore.clear(context).size)
        assertEquals(0L, HistoryStore.size(context))
    }

    @Test fun historyHeaderText() {
        val e = entries()[0]
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 18, 11, 0) }.timeInMillis
        assertEquals("25 ott • 11:40 • Marco • 0:23", historyHeader(e, now))
        assertEquals("4 set • Ciao".substringBefore(" •"), historyHeader(entries()[2], now))   // solo data
        assertEquals("25 ott 2026 • 11:40 • Marco • 0:23", historyHeader(e, now + 366L * 86_400_000))
    }

    @Test fun extractEngine() {
        val zipBytes = java.io.ByteArrayOutputStream().also { bo ->
            java.util.zip.ZipOutputStream(bo).use { z ->
                for ((n, c) in listOf(
                    "classes.jar" to "x", "jni/x86_64/libonnxruntime.so" to "no",
                    "jni/arm64-v8a/libonnxruntime.so" to "ort", "jni/arm64-v8a/libsherpa-onnx-c-api.so" to "no",
                    "jni/arm64-v8a/libsherpa-onnx-jni.so" to "jni",
                )) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
            }
        }.toByteArray()
        val target = java.nio.file.Files.createTempDirectory("e").toFile()
        ModelStore.extractEngine(zipBytes.inputStream(), target)
        assertEquals(ENGINE_FILES.toSet(), target.list()!!.toSet())
        assertEquals("ort", java.io.File(target, "libonnxruntime.so").readText())
        // archivio senza le librerie giuste: errore chiaro
        val bad = java.io.ByteArrayOutputStream().also { java.util.zip.ZipOutputStream(it).use { z -> z.putNextEntry(java.util.zip.ZipEntry("a")); z.closeEntry() } }
        assertEquals("archivio incompleto", runCatching { ModelStore.extractEngine(bad.toByteArray().inputStream(), target) }.exceptionOrNull()?.message)
        target.deleteRecursively()
    }

    @Test fun nativeLoaderFallback() {
        NativeLoader.dir = java.nio.file.Files.createTempDirectory("n").toFile()
        // senza file scaricati ricade su loadLibrary, che qui non trova nulla
        assert(runCatching { NativeLoader.load("sherpa-onnx-jni") }.exceptionOrNull() is UnsatisfiedLinkError)
        NativeLoader.dir = null
    }

    @Test fun noticeChat() {
        val list = listOf(
            VoiceNotice("Luca", 1_000_000, 12, "Calcetto", true),
            VoiceNotice("Anna", 5_000_000, 20),
        )
        val m = matchNotice(1_004_000, 12_300, list)!!
        assertEquals("Calcetto", m.chat)
        assertEquals("Luca", m.sender)
        assertEquals("Luca · Calcetto", m.label)
        assertEquals("Anna", matchNotice(5_002_000, 20_100, list)!!.label)
        // lo stesso istante da due chat diverse resta ambiguo
        assertEquals(null, matchNotice(1_004_000, 12_300, list + VoiceNotice("Luca", 1_001_000, 12, "Altro", true)))
        assert(hasCandidates(1_050_000, list))
        assert(!hasCandidates(3_000_000, list))
    }

    @Test fun noticeStoreKeepsChatAndReadsOldFormat() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        SenderStore.prefs(context).edit().putString(
            "list", """[{"s":"Marco · Pizza","t":1,"d":5},{"s":"Bea","t":2,"d":-1}]""",
        ).commit()
        val old = SenderStore.load(context)
        assertEquals(VoiceNotice("Marco", 1, 5, "Pizza", true), old[0])
        assertEquals(VoiceNotice("Bea", 2, -1, "Bea", false), old[1])
        SenderStore.add(context, listOf(VoiceNotice("Luca", 3, 9, "Calcetto", true)))
        assertEquals(VoiceNotice("Luca", 3, 9, "Calcetto", true), SenderStore.load(context).last())
    }

    @Test fun chatStoreAndGrouping() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        java.io.File(context.filesDir, "chats.tsv").delete()
        ChatStore.add(context, mapOf("PTT-0.opus" to ChatRef("Calcetto", "Luca", true), "PTT-1.opus" to ChatRef("Anna", "Anna", false)))
        ChatStore.add(context, mapOf("PTT-2.opus" to ChatRef("Calcetto", "Bea", true)))
        val assoc = ChatStore.load(context)
        assertEquals(3, assoc.size)
        assertEquals(ChatRef("Calcetto", "Bea", true), assoc["PTT-2.opus"])
        val chats = buildChats(audios, assoc, setOf("PTT-0.opus"))
        // Calcetto (0 e 2) ha il vocale più recente, poi Anna, poi i non associati in fondo
        assertEquals(listOf("g:Calcetto", "p:Anna", UNKNOWN_CHAT), chats.map { it.key })
        assertEquals(listOf(audios[0], audios[2]), chats[0].audios)
        assertEquals(1, chats[0].unheard)
        assertEquals("Luca", chats[0].lastSender)
        assertEquals("Non associati", chats[2].title)
        assertEquals(2, chats[2].audios.size)
    }

    @Test fun chats() {
        val assoc = mapOf(
            "PTT-0.opus" to ChatRef("Calcetto", "Luca", true),
            "PTT-1.opus" to ChatRef("Anna Rossi", "Anna Rossi", false),
            "PTT-2.opus" to ChatRef("Calcetto", "Bea", true),
        )
        rule.setContent {
            ListenTheme(false) {
                ChatListScreen(
                    buildChats(audios, assoc, setOf("PTT-1.opus")), 4, audios[0].modified, true, false, null,
                    notificationAccess = false, onNotificationAccess = {}, onSettings = {}, onRefresh = {}, onOpen = {},
                    bottomBar = { SectionTabs(0) {} },
                )
            }
        }
        rule.onRoot().captureRoboImage("../chats.png")
    }
}
