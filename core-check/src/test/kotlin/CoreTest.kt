import dev.localnotes.core.content.*
import dev.localnotes.core.model.*
import dev.localnotes.core.sync.*
import dev.localnotes.core.ai.AiPrompts
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CoreTest {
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
}
