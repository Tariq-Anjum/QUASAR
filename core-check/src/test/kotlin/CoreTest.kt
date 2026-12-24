import dev.localnotes.core.content.*
import dev.localnotes.core.model.*
import dev.localnotes.core.sync.*
import dev.localnotes.core.ai.AiPrompts
import dev.localnotes.core.backup.*
import dev.localnotes.core.docs.*
import dev.localnotes.core.update.UpdateRules
import java.net.URL
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CoreTest {
    @Test fun documentReaderKeepsLineBreaksAndWholeCharacters() {
        val longLine = "x".repeat(1399)
        val emoji = "🙂"
        assertEquals(listOf(longLine, "${emoji}end"), DocText.readerChunks("$longLine${emoji}end"))
        val lines = "$longLine\n\nNext paragraph"
        val chunks = DocText.readerChunks(lines)
        assertEquals(listOf("$longLine\n", "\nNext paragraph"), chunks)
        assertEquals(lines, chunks.joinToString(""))
    }

    @Test fun checklistRoundTrip() {
        val items = Checklist.parse("- [ ] milk\n- [x] eggs\nbread")
        assertEquals(listOf(ChecklistItem("milk"), ChecklistItem("eggs", true), ChecklistItem("bread")), items)
        assertEquals("- [ ] milk\n- [x] eggs\n- [ ] bread", Checklist.serialize(items))
    }

    @Test fun budgetTotalsAndJson() {
        val b = Budget(entries = listOf(
            BudgetEntry("Salary", "50,000", EntryKind.INCOME),
            BudgetEntry("Rent", "15000.50", EntryKind.EXPENSE, "Home"),
            BudgetEntry("Food", "4000", EntryKind.EXPENSE, "Food"),
        ))
        assertEquals("30999.50", b.balance.toPlainString())
        val back = Budget.fromJson(b.toJson())
        assertEquals(b, back)
        assertTrue(b.toMarkdown().contains("| Rent | Home | expense | 15000.50 |"))
    }

    @Test fun itinerarySortsByDay() {
        val it = Itinerary(listOf(Stop("2026-12-21", "10:00", "Agra"), Stop("2026-12-20", "18:00", "Delhi"), Stop("2026-12-20", "08:00", "Airport")))
        assertEquals(listOf("Airport", "Delhi", "Agra"), it.sorted().map { s -> s.place })
        assertEquals(it, Itinerary.fromJson(it.toJson()))
    }

    @Test fun markdownBlocksAndInline() {
        val blocks = Markdown.parse("# Title\n\nHello **bold** and *it* `code` [link](https://x.y)\n- [x] done\n- item\n1. one\n> quote\n---\n```\ncode\n```\n| a | b |\n|---|---|\n| 1 | 2 |")
        assertIs<MdBlock.Heading>(blocks[0])
        val p = blocks[1] as MdBlock.Paragraph
        assertTrue(p.spans.any { it.bold && it.text == "bold" })
        assertTrue(p.spans.any { it.italic && it.text == "it" })
        assertTrue(p.spans.any { it.code && it.text == "code" })
        assertTrue(p.spans.any { it.url == "https://x.y" && it.text == "link" })
        assertEquals(true, (blocks[2] as MdBlock.Task).done)
        assertIs<MdBlock.Bullet>(blocks[3]); assertIs<MdBlock.Numbered>(blocks[4]); assertIs<MdBlock.Quote>(blocks[5])
        assertEquals(MdBlock.Rule, blocks[6]); assertEquals("code", (blocks[7] as MdBlock.Code).text)
        assertEquals(1, (blocks[8] as MdBlock.Table).rows.size)
        assertTrue(Markdown.inline("snake_case_name").single().text == "snake_case_name")
    }

    @Test fun noteFileRoundTrip() {
        val folders = listOf(Folder("f1", "Work"), Folder("f2", "Projects", "f1"))
        val n = Note(type = NoteType.BUDGET, title = "Dec \"budget\": rent", body = "line1\n---\nline3",
            data = Budget(entries = listOf(BudgetEntry("x", "1"))).toJson(), folderId = "f2",
            tags = listOf("money", "home"), pinned = true, dueAt = 123L, createdAt = 10, updatedAt = 20)
        val text = NoteFile.write(NoteDocument(n, folders))
        val back = NoteFile.read(text)
        assertEquals(n, back.note)
        assertEquals(folders.map { Triple(it.id, it.name, it.parentId) }, back.folderPath.map { Triple(it.id, it.name, it.parentId) })
        val empty = n.copy(body = "", data = "")
        assertEquals(empty, NoteFile.read(NoteFile.write(NoteDocument(empty, emptyList()))).note.copy(folderId = "f2"))
    }

    // ---- sync ----
    class FakeRemote : SyncProvider {
        override val key = "fake"; override val displayName = "Fake"
        val files = mutableMapOf<String, Pair<String, String>>() // id -> (rev, content)
        var n = 0
        override suspend fun list() = files.mapValues { it.value.first }
        override suspend fun read(noteId: String) = files.getValue(noteId).second
        override suspend fun write(noteId: String, content: String, currentRev: String?): String {
            assertEquals(files[noteId]?.first, currentRev)
            val rev = "r${++n}"; files[noteId] = rev to content; return rev
        }
    }
    class FakeLocal : LocalNoteStore {
        val notes = mutableMapOf<String, Note>(); val folders = mutableMapOf<String, Folder>()
        override suspend fun allNotesIncludingDeleted() = notes.values.toList()
        override suspend fun folderPath(folderId: String?): List<Folder> {
            val out = mutableListOf<Folder>(); var id = folderId
            while (id != null) { val f = folders[id] ?: break; out.add(0, f); id = f.parentId }
            return out
        }
        override suspend fun ensureFolders(path: List<Folder>) { path.forEach { folders.putIfAbsent(it.id, it) } }
        override suspend fun get(id: String) = notes[id]
        override suspend fun putFromSync(note: Note) { notes[note.id] = note }
        override suspend fun <T> atomically(block: suspend () -> T) = block()
    }
    class FakeState : SyncStateStore {
        val m = mutableMapOf<String, MutableMap<String, SyncRecord>>()
        override suspend fun get(provider: String) = m[provider].orEmpty()
        override suspend fun put(provider: String, noteId: String, record: SyncRecord) { m.getOrPut(provider) { mutableMapOf() }[noteId] = record }
    }

    @Test fun twoDevicesSyncAndConflict() = runBlocking {
        val remote = FakeRemote()
        val a = FakeLocal(); val b = FakeLocal()
        val engA = SyncEngine(a, FakeState(), clock = { 1000 }); val engB = SyncEngine(b, FakeState(), clock = { 1000 })
        a.folders["f"] = Folder("f", "Trips")
        a.notes["n1"] = Note(id = "n1", title = "Goa", body = "beach", folderId = "f", createdAt = 1, updatedAt = 1)
        assertEquals(1, engA.sync(remote).pushed)
        val rb = engB.sync(remote)
        assertEquals(1, rb.pulled); assertEquals(0, rb.pushed)
        assertEquals("Trips", b.folders["f"]?.name)
        // nothing changed: no traffic
        val again = engA.sync(remote); assertEquals(0, again.pulled + again.pushed)
        // both edit: B newer wins, A keeps a conflict copy
        a.notes["n1"] = a.notes.getValue("n1").copy(body = "A edit", updatedAt = 5)
        b.notes["n1"] = b.notes.getValue("n1").copy(body = "B edit", updatedAt = 6)
        engB.sync(remote)
        val ra = engA.sync(remote)
        assertEquals(1, ra.conflicts)
        assertEquals("B edit", a.notes.getValue("n1").body)
        assertTrue(a.notes.values.any { it.body == "A edit" && it.title.endsWith("(conflict copy)") })
        // copy reaches B
        engB.sync(remote)
        assertEquals(2, b.notes.size)
        // delete propagates as a tombstone
        b.notes["n1"] = b.notes.getValue("n1").copy(deleted = true, updatedAt = 9)
        engB.sync(remote); engA.sync(remote)
        assertTrue(a.notes.getValue("n1").deleted)
    }

    @Test fun localNewerWins() = runBlocking {
        val remote = FakeRemote(); val a = FakeLocal(); val b = FakeLocal()
        val engA = SyncEngine(a, FakeState()); val engB = SyncEngine(b, FakeState())
        a.notes["n"] = Note(id = "n", title = "x", createdAt = 1, updatedAt = 1)
        engA.sync(remote); engB.sync(remote)
        b.notes["n"] = b.notes.getValue("n").copy(body = "B", updatedAt = 3); engB.sync(remote)
        a.notes["n"] = a.notes.getValue("n").copy(body = "A", updatedAt = 4)
        val r = engA.sync(remote)
        assertEquals(1, r.conflicts); assertEquals(1 + 1, r.pushed) // the note and its conflict copy
        assertEquals("A", NoteFile.read(remote.files.getValue("n").second).note.body)
    }

    @Test fun editMadeDuringDownloadIsKept() = runBlocking {
        val remote = FakeRemote(); val a = FakeLocal(); val b = FakeLocal()
        val engB = SyncEngine(b, FakeState()); val engA = SyncEngine(a, FakeState())
        a.notes["n"] = Note(id = "n", title = "x", createdAt = 1, updatedAt = 1)
        engA.sync(remote); engB.sync(remote)
        b.notes["n"] = b.notes.getValue("n").copy(body = "B", updatedAt = 3); engB.sync(remote)
        val slow = object : SyncProvider by remote {
            override suspend fun read(noteId: String) = remote.read(noteId).also {
                a.notes["n"] = a.notes.getValue("n").copy(body = "typed", updatedAt = 5)
            }
        }
        engA.sync(slow)
        assertEquals("typed", a.notes.getValue("n").body)
        assertTrue(a.notes.values.any { it.body == "B" && it.title.endsWith("(conflict copy)") })
    }

    @Test fun failedUploadDoesNotRepeatTheConflictCopy() = runBlocking {
        val remote = FakeRemote(); val a = FakeLocal(); val b = FakeLocal()
        val engA = SyncEngine(a, FakeState()); val engB = SyncEngine(b, FakeState())
        a.notes["n"] = Note(id = "n", title = "x", createdAt = 1, updatedAt = 1)
        engA.sync(remote); engB.sync(remote)
        b.notes["n"] = b.notes.getValue("n").copy(body = "B", updatedAt = 3); engB.sync(remote)
        a.notes["n"] = a.notes.getValue("n").copy(body = "A", updatedAt = 5)
        val offline = object : SyncProvider by remote {
            override suspend fun write(noteId: String, content: String, currentRev: String?): String = error("offline")
        }
        repeat(2) { engA.sync(offline) }
        assertEquals(2, a.notes.size, "the note and one conflict copy")
        engA.sync(remote)
        assertEquals("A", NoteFile.read(remote.files.getValue("n").second).note.body)
    }

    @Test fun fileNamingAnotherNoteIsRefused() = runBlocking {
        val remote = FakeRemote(); val a = FakeLocal()
        val mine = Note(id = "mine", title = "keep", createdAt = 1, updatedAt = 1)
        a.notes["mine"] = mine
        remote.files["other"] = "r" to NoteFile.write(NoteDocument(mine.copy(title = "wrong", updatedAt = 9), emptyList()))
        assertEquals(1, SyncEngine(a, FakeState()).sync(remote).errors.size)
        assertEquals("keep", a.notes.getValue("mine").title)
    }

    @Test fun newFileTimeAloneIsNotAConflict() = runBlocking {
        val remote = FakeRemote(); val a = FakeLocal(); val eng = SyncEngine(a, FakeState())
        a.notes["n"] = Note(id = "n", title = "x", createdAt = 1, updatedAt = 1)
        eng.sync(remote)
        remote.files["n"] = "touched" to remote.files.getValue("n").second
        a.notes["n"] = a.notes.getValue("n").copy(body = "2", updatedAt = 5)
        val r = eng.sync(remote)
        assertEquals(0, r.conflicts); assertEquals(1, r.pushed); assertEquals(emptyList(), r.errors)
        assertEquals(1, a.notes.size)
    }

    @Test fun tags() {
        assertEquals("deep-work", Tags.normalize("  #Deep Work "))
        assertEquals(listOf("a", "b"), Tags.decode(Tags.encode(listOf("a", "b"))))
        assertEquals(listOf("work", "ideas"), AiPrompts.parseTags("#Work, ideas"))
    }

    private val key by lazy { BackupFile.newKey("correct horse") }
    private fun lock(data: ByteArray) = ByteArrayOutputStream().also { o -> BackupFile.encrypt(key, o).use { it.write(data) } }.toByteArray()
    private fun open(file: ByteArray, password: String = "correct horse") = BackupFile.decrypt(password, file.inputStream()).use { it.readBytes() }

    @Test fun backupOpensOnlyWithItsPassword() {
        for (size in listOf(0, 1, 65_535, 65_536, 65_537, 200_000)) {
            val data = ByteArray(size) { (it * 31).toByte() }
            assertContentEquals(data, open(lock(data)), "size $size")
        }
        val file = lock("my secret note".toByteArray())
        assertFalse(String(file, Charsets.ISO_8859_1).contains("secret"))
        assertFailsWith<BackupError> { open(file, "wrong horse") }
        assertFalse(lock(ByteArray(9)).contentEquals(lock(ByteArray(9))), "two backups never look the same")
    }

    @Test fun backupRefusesAnyChange() {
        val piece = 65_536 + 16
        val file = lock(ByteArray(150_000) { 7 })
        val header = file.size - 150_000 - 3 * 16
        assertEquals(68, header)
        for (at in listOf(10, 40, 67, header, header + piece + 5, file.size - 1)) {
            val bad = file.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            assertFailsWith<BackupError>("byte $at") { open(bad) }
        }
        assertFailsWith<BackupError>("cut at a piece") { open(file.copyOf(header + piece)) }
        assertFailsWith<BackupError>("cut to the header") { open(file.copyOf(header)) }
        assertFailsWith<BackupError>("extra") { open(file + 0) }
        val swapped = file.copyOfRange(0, header) + file.copyOfRange(header + piece, header + 2 * piece) +
            file.copyOfRange(header, header + piece) + file.copyOfRange(header + 2 * piece, file.size)
        assertFailsWith<BackupError>("pieces swapped") { open(swapped) }
        val greedy = file.copyOf().also { it[24] = 0x7f } // asks for terabytes of memory
        assertFailsWith<BackupError> { open(greedy) }
        val tooMuchMemory = file.copyOf().also { it[25] = 2; it[26] = 0 }
        assertEquals("This backup is damaged.", assertFailsWith<BackupError> { open(tooMuchMemory) }.message)
        val tooManyPasses = file.copyOf().also { it[31] = 4 }
        assertEquals("This backup is damaged.", assertFailsWith<BackupError> { open(tooManyPasses) }.message)
        assertFailsWith<BackupError> { open("hello".toByteArray()) }
    }

    @Test fun restoreNeverLosesOrDoublesNotes() = runBlocking {
        val here = mutableMapOf<String, Note>()
        suspend fun restore(n: Note, now: Long = 99) = RestorePlan.toSave(n, now) { here[it] }?.also { here[it.id] = it }
        val n = Note(id = "11111111-aaaa", title = "Rent", body = "pay", createdAt = 1, updatedAt = 5)
        assertEquals(n, restore(n))
        assertNull(restore(n), "already here")
        here[n.id] = n.copy(updatedAt = 50)
        assertNull(restore(n), "only the time differs")
        here[n.id] = n.copy(body = "pay twice", updatedAt = 50)
        val copy = restore(n)!!
        assertEquals("Rent (from backup)", copy.title)
        assertEquals("pay twice", here[n.id]!!.body)
        assertNull(restore(n), "second restore adds nothing")
        assertNull(restore(n.copy(updatedAt = 75)), "resaving unchanged content adds nothing")
        here[copy.id] = copy.copy(body = "changed after restoring")
        val second = assertNotNull(restore(n), "a changed copy never blocks the restore")
        assertEquals("pay", second.body)
        assertEquals("changed after restoring", here[copy.id]!!.body)
        assertNull(restore(n), "the second copy is found again")
        here[second.id] = second.copy(title = "", body = "", deleted = true)
        assertEquals(second.id, restore(n)?.id, "a copy deleted forever comes back")
        here[n.id] = n.copy(title = "", body = "", deleted = true, updatedAt = 60) // deleted forever, marker kept for sync
        assertEquals(n.copy(updatedAt = 99), restore(n))
    }

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()) } }
    }.toByteArray()

    @Test fun damagedOfficeFilesHaveAPlainError() {
        val badZipName = zip("word/document.xml" to "<doc/>").apply { this[30] = 0xFF.toByte() }
        val badXmlEncoding = zip("word/document.xml" to "<?xml version=\"1.0\" encoding=\"invalid-encoding\"?><doc/>")
        for (bytes in listOf(badZipName, badXmlEncoding)) {
            assertEquals("This file is damaged.", assertFailsWith<DocError> { DocText.extract("bad.docx", bytes) }.message)
        }
    }

    @Test fun restoreRejectsFolderLoopsAndMissingParents() {
        val root = Folder(id = "root", name = "Root", parentId = null, createdAt = 0)
        val child = Folder(id = "child", name = "Child", parentId = root.id, createdAt = 0)
        RestorePlan.checkFolders(listOf(child, root).associateBy { it.id })
        assertFailsWith<BackupError> { RestorePlan.checkFolders(mapOf(child.id to child)) }
        for (parent in listOf(root.id, child.id)) {
            val loop = listOf(child, root.copy(parentId = parent)).associateBy { it.id }
            assertFailsWith<BackupError> { RestorePlan.checkFolders(loop) }
        }
    }

    @Test fun restoreStopsBeforeWritingOversizedAudio() {
        val output = ByteArrayOutputStream()
        val audio = byteArrayOf(1, 2, 3)
        RestorePlan.copyAudio(audio.inputStream(), output, limit = 3)
        assertContentEquals(audio, output.toByteArray())
        output.reset()
        val error = assertFailsWith<BackupError> {
            RestorePlan.copyAudio((audio + 4.toByte()).inputStream(), output, limit = 3)
        }
        assertEquals("A recording in this backup is too large to restore.", error.message)
        assertTrue(output.size() <= 3)
    }

    @Test fun readsOfficeFiles() {
        val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
        assertEquals("Hello world\nसरा & more", DocText.extract("A.DOCX", zip("word/document.xml" to
            "<w:document $w><w:body><w:p><w:r><w:t>Hello </w:t></w:r><w:r><w:t>world</w:t></w:r></w:p><w:p><w:r><w:t>सरा &amp; more</w:t></w:r></w:p></w:body></w:document>")))
        val s = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""
        assertEquals("Name |  | 42", DocText.extract("b.xlsx", zip(
            "xl/worksheets/sheet1.xml" to "<worksheet $s><sheetData><row><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"C1\"><v>42</v></c></row></sheetData></worksheet>",
            "xl/sharedStrings.xml" to "<sst $s><si><t>Name</t></si></sst>")))
        assertFailsWith<DocError> { DocText.extract("c.docx", "not a zip".toByteArray()) }
        assertFailsWith<DocError> { DocText.extract("d.exe", ByteArray(4)) }
        val sneaky = "<!DOCTYPE d [<!ENTITY x SYSTEM \"file:///etc/hostname\">]><w:document $w><w:p><w:t>a&x;b</w:t></w:p></w:document>"
        assertFailsWith<DocError> { DocText.extract("e.docx", zip("word/document.xml" to sneaky)) }
        val valid = zip("word/document.xml" to "<doc><p><t>test</t></p></doc>")
        assertFailsWith<DocError> { DocText.extract("cut.docx", valid.copyOf(valid.size - 22)) }
        val cell = "x".repeat(30_000)
        val row = "<row>" + (1..100).joinToString("") { "<c t=\"s\"><v>0</v></c>" } + "</row>"
        val repeated = zip("xl/worksheets/sheet1.xml" to "<worksheet>$row</worksheet>",
            "xl/sharedStrings.xml" to "<sst><si><t>$cell</t></si></sst>")
        assertEquals(DocText.MOST_TEXT + 1, DocText.extract("large.xlsx", repeated).length)
    }

    @Test fun restoreRepairsMissingRecordingsAndKeepsDifferentOnes() = runBlocking {
        val saved = Note(id = "11111111-aaaa", type = NoteType.VOICE, title = "Voice")
        val existing = mutableMapOf(saved.id to saved)
        val audio = mutableMapOf<String, String>()
        suspend fun restore() = RestorePlan.toSave(saved, 99, "recording", { audio[it.id] }, existing::get)
        assertEquals(saved.id, restore()?.id, "missing recording uses the original note")
        audio[saved.id] = "local recording"
        val copy = assertNotNull(restore())
        assertNotEquals(saved.id, copy.id)
        existing[copy.id] = copy
        audio[copy.id] = "recording"
        assertNull(restore())
        assertEquals("local recording", audio[saved.id])
    }

    @Test fun updaterOnlyChecksTrustedReleasesAndRetriesAfterTwoMinutes() {
        assertTrue(UpdateRules.canCheck(null, false, 0))
        assertFalse(UpdateRules.canCheck(0, false, 119_999))
        assertTrue(UpdateRules.canCheck(0, false, 120_000))
        assertFalse(UpdateRules.canCheck(0, true, 120_000))
        assertTrue(UpdateRules.newer("v1.10", "1.9.9"))
        assertFalse(UpdateRules.newer("v1.1.0", "1.1"))
        assertFalse(UpdateRules.newer("v1.2-rc", "1.1"))
        assertEquals("New version\nUpdated notes", UpdateRules.notes("# New version\r\n- Updated notes"))
        val hash = "AB".repeat(32)
        assertEquals(hash.lowercase(), UpdateRules.hashFor("$hash  *QUASAR.apk", "QUASAR.apk"))
        assertNull(UpdateRules.hashFor("$hash  OTHER.apk", "QUASAR.apk"))
        assertTrue(UpdateRules.trusted(URL("https://release-assets.githubusercontent.com/file")))
        for (url in listOf("http://github.com", "https://github.com.bad.example", "https://github.com:8080", "https://name@github.com")) {
            assertFalse(UpdateRules.trusted(URL(url)), url)
        }
    }

    @Test fun supabaseUsesTheRightHeadersAndRejectsBadAddresses() {
        val project = "https://example.supabase.co"
        val old = SupabaseProvider(project, "eyJ-example").headers()
        assertEquals("Bearer eyJ-example", old["Authorization"])
        assertEquals("eyJ-example", old["apikey"])
        val current = SupabaseProvider(project, "sb_secret_example").headers()
        assertEquals("sb_secret_example", current["apikey"])
        assertFalse(current.containsKey("Authorization"))
        assertFailsWith<IllegalArgumentException> { SupabaseProvider("$project/path", "sb_secret_example") }
        assertFailsWith<IllegalArgumentException> { SupabaseProvider(project, "sb_publishable_example") }
    }

    @Test fun aiTextFits() {
        val long = "क".repeat(50_000) // three bytes each
        val cut = AiPrompts.fit(long)
        assertTrue(cut.toByteArray().size <= AiPrompts.MOST_BYTES && long.startsWith(cut) && cut.isNotEmpty())
        AiPrompts.full("Summarize", cut)
        assertFailsWith<IllegalArgumentException> { AiPrompts.full("Summarize", long) }
    }
}
