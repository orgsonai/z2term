package com.zerotoship.z2term.automation

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Shared across Linux environments. Validate before atomically replacing a named definition. */
internal class ActionStore(private val root: File) {
    private fun file(name: String): File {
        require(name.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "Macro names use 1..64 letters, digits, _ or -" }
        val file = File(root, "$name.actions")
        require(!Files.isSymbolicLink(file.toPath())) { "Macro files cannot be symbolic links" }
        return file
    }
    /**
     * In the order the user arranged them ([ORDER_FILE], one name per line). Names the file does not
     * list yet (new, renamed, saved from the CLI) follow in name order; names it lists that no longer
     * exist are skipped, so a deleted macro needs no cleanup here.
     */
    fun names(): List<String> = synchronized(lock) {
        val saved = root.listFiles().orEmpty().filter { it.isFile && it.extension == "actions" && !Files.isSymbolicLink(it.toPath()) }
            .map { it.nameWithoutExtension }.sorted()
        val arranged = readOrder().filter { it in saved }.distinct()
        arranged + saved.filter { it !in arranged }
    }

    /** Saves the list order. [order] holds every name in its new place; unknown names are dropped. */
    fun reorder(order: List<String>) = synchronized(lock) {
        val saved = names()
        val arranged = order.filter { it in saved }.distinct()
        writeNames(ORDER_FILE, arranged + saved.filter { it !in arranged })
    }

    private fun readOrder(): List<String> = readNames(ORDER_FILE)

    /**
     * アーカイブにしまったマクロ (1.2.182)。名前を [ARCHIVE_FILE] に並べるだけで、定義のファイルは動かさない。
     * だから `call`・タイル・エッジパネル・`z2-action` からは、しまったあとも同じ名前で動く。
     */
    fun archived(): Set<String> = synchronized(lock) { readNames(ARCHIVE_FILE).toSet().let { kept -> names().filter { it in kept }.toSet() } }

    /** [name] をアーカイブへしまう / 出す。並び ([ORDER_FILE]) は変えないので、出すと元の位置に戻る。 */
    fun setArchived(name: String, value: Boolean) = synchronized(lock) {
        require(file(name).isFile) { "No action macro: $name" }
        val before = archived()
        val after = if (value) before + name else before - name
        if (after != before) writeNames(ARCHIVE_FILE, after.toList())
    }

    private fun readNames(name: String): List<String> {
        val file = File(root, name)
        if (!file.isFile || Files.isSymbolicLink(file.toPath()) || file.length() > 64 * 1024) return emptyList()
        return runCatching { file.readLines() }.getOrDefault(emptyList()).map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun writeNames(name: String, lines: List<String>) {
        check(root.isDirectory || root.mkdirs()) { "Cannot create action macro directory" }
        val target = File(root, name)
        require(!Files.isSymbolicLink(target.toPath())) { "Macro files cannot be symbolic links" }
        val temp = Files.createTempFile(root.toPath(), "$name-", ".tmp")
        try {
            temp.toFile().writeText(lines.joinToString("") { "$it\n" })
            Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
    }
    fun snapshot(name: String, args: List<String> = emptyList()): ActionProgram = synchronized(lock) { ActionProgram.load(name, args, ::read) }

    fun read(name: String): ActionDefinition = ActionDefinition.parse(readText(name))
    /**
     * 呼び出し専用のマクロ (見出し `routine=on`、1.0.203)。見出しだけを読むので、本文が壊れていても
     * 一覧から消えない (読めないものは普通のマクロとして扱う)。
     */
    fun routines(): Set<String> = synchronized(lock) {
        names().filter { runCatching { ActionEditorDocument(readText(it)).header("routine") == "on" }.getOrDefault(false) }.toSet()
    }
    /**
     * 各マクロが `call` / `watch … call` で呼ぶマクロの名前 (書いた順、重複なし。1.0.206)。一覧でルーチンを
     * 呼ぶマクロの下に並べるために使う。本文を行ごとに読むだけなので、検査に通らない定義でも拾える。
     * `$1` などで名前を決める呼び出しは拾わない。
     */
    fun calls(): Map<String, List<String>> = synchronized(lock) {
        val call = Regex("^call\\s+([A-Za-z0-9_-]{1,64})(\\s|$)")
        val watch = Regex("^watch\\s.*\\scall\\s+([A-Za-z0-9_-]{1,64})$")
        names().associateWith { name ->
            runCatching {
                readText(name).lines().mapNotNull { line ->
                    val code = ActionDefinition.code(line)
                    (call.find(code) ?: watch.find(code))?.groupValues?.get(1)
                }.distinct()
            }.getOrDefault(emptyList())
        }
    }
    /** 実行の帯・エッジパネル・タイルの選択肢に出すもの (ルーチンを除く)。アーカイブにしまったものは後ろ (1.2.182)。 */
    fun runnableNames(): List<String> = synchronized(lock) {
        val routines = routines(); val archived = archived()
        names().filter { it !in routines }.partition { it !in archived }.let { (shown, stored) -> shown + stored }
    }

    /** The editor must also be able to repair a definition that no longer parses. */
    fun readText(name: String): String = synchronized(lock) {
        val file = file(name)
        require(file.isFile) { "No action macro: $name" }
        val text = file.inputStream().use { input ->
            val bytes = ByteArray(ActionDefinition.MAX_BYTES + 1)
            var size = 0
            while (size < bytes.size) {
                val count = input.read(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            require(size <= ActionDefinition.MAX_BYTES) { "Definition exceeds 64 KiB" }
            String(bytes, 0, size, Charsets.UTF_8)
        }
        text
    }

    /** Null means a new name. Check and replace under the same lock as CLI saves. */
    fun saveEdited(name: String, raw: String, screen: ActionDefinition.Screen, expected: String?): ActionDefinition = synchronized(lock) {
        checkUnchanged(name, expected)
        save(name, raw, screen)
    }

    fun deleteEdited(name: String, expected: String) = synchronized(lock) {
        checkUnchanged(name, expected)
        delete(name)
    }

    private fun checkUnchanged(name: String, expected: String?) {
        val actual = if (file(name).exists()) readText(name) else null
        if (actual != expected) throw EditConflict()
    }

    class EditConflict : IllegalStateException("The saved macro changed. Reopen it or save under another name.")

    fun save(name: String, raw: String, screen: ActionDefinition.Screen): ActionDefinition = synchronized(lock) {
        val file = file(name)
        val definition = ActionDefinition.parse(raw, screen)
        require(file.exists() || names().size < MAX_MACROS) { "At most $MAX_MACROS action macros" }
        check(root.isDirectory || root.mkdirs()) { "Cannot create action macro directory" }
        val temp = Files.createTempFile(root.toPath(), ".save-", ".tmp")
        try {
            temp.toFile().writeText(definition.text)
            // A name left behind by a file removed outside the app must not hide the new macro.
            if (!file.exists() && name in readNames(ARCHIVE_FILE)) writeNames(ARCHIVE_FILE, readNames(ARCHIVE_FILE) - name)
            Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(temp) }
        definition
    }
    fun delete(name: String) = synchronized(lock) {
        val file = file(name)
        require(file.isFile) { "No action macro: $name" }
        check(file.delete()) { "Cannot delete action macro: $name" }
        if (name in readNames(ARCHIVE_FILE)) writeNames(ARCHIVE_FILE, readNames(ARCHIVE_FILE) - name)
    }
    companion object {
        private val lock = Any()
        /** 保存できる数 (アーカイブも含む)。1.2.182 までは 64。 */
        const val MAX_MACROS = 256
        /** Next to the definitions, so it travels with them; not an `.actions` file, so never a macro. */
        const val ORDER_FILE = ".order"
        const val ARCHIVE_FILE = ".archive"
    }
}
