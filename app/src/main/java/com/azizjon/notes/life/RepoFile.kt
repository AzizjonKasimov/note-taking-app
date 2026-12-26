package com.azizjon.notes.life

/** What the phone's copy of the repo has at a path ([NoteFiles.itemAt]). */
enum class RepoItem { NOTE, PAGE, FILE, FOLDER, NOTHING }

/** A file of the repo that is no note or phone page, such as a PDF or a picture. */
data class RepoFile(val path: String, val size: Long, val changedAt: Long) {
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/', "")

    /** What it is, in a reader's words. */
    val kind: String get() = kindOf(name)

    companion object {
        private val KINDS = mapOf(
            "PDF" to setOf("pdf"),
            "Picture" to setOf("png", "jpg", "jpeg", "webp", "gif", "svg", "heic"),
            "Word document" to setOf("doc", "docx", "odt"),
            "Spreadsheet" to setOf("xls", "xlsx", "ods"),
            "Table" to setOf("csv", "tsv"),
            "Slides" to setOf("ppt", "pptx", "odp"),
            "Text" to setOf("txt"),
            "Web page" to setOf("html", "htm"),
            "Video" to setOf("mp4", "mov", "webm", "mkv"),
            "Sound" to setOf("mp3", "m4a", "wav", "ogg", "flac"),
        )

        fun kindOf(name: String): String {
            val type = name.substringAfterLast('.', "").lowercase()
            return KINDS.entries.firstOrNull { type in it.value }?.key ?: if (type.isEmpty()) "File" else "${type.uppercase()} file"
        }

        /**
         * The files among [files] whose path holds every word of [query], in any order: "language
         * certificate" finds `certificates/language-form.pdf`. Those with every word in their own name
         * come first, then the ones changed last.
         */
        fun search(files: List<RepoFile>, query: String): List<RepoFile> {
            val words = query.lowercase().split(' ', '\t', '\n').filter { it.isNotEmpty() }
            if (words.isEmpty()) return emptyList()
            fun holdsAll(text: String) = text.lowercase().let { lower -> words.all { it in lower } }
            return files.filter { holdsAll(it.path) }
                .sortedWith(compareBy<RepoFile> { !holdsAll(it.name) }.thenByDescending { it.changedAt }.thenBy { it.path })
        }
    }
}

/** What a folder of the repo holds: its subfolders by name, its notes (the README first) and other files. */
data class RepoFolder(val subfolders: List<String>, val notes: List<NoteEntry>, val files: List<RepoFile>) {
    val isEmpty: Boolean get() = subfolders.isEmpty() && notes.isEmpty() && files.isEmpty()

    companion object {
        /** The folder at [path] ("" is the repo's top), out of all the repo's notes and files. */
        fun of(path: String, notes: List<NoteEntry>, files: List<RepoFile>): RepoFolder {
            val prefix = if (path.isEmpty()) "" else "$path/"
            fun inside(file: String) = file.startsWith(prefix) && '/' !in file.substring(prefix.length)
            return RepoFolder(
                subfolders = (notes.asSequence().map { it.path } + files.asSequence().map { it.path })
                    .filter { it.startsWith(prefix) && '/' in it.substring(prefix.length) }
                    .map { it.substring(prefix.length).substringBefore('/') }
                    .distinct().sortedBy { it.lowercase() }.toList(),
                notes = notes.filter { inside(it.path) }
                    .sortedWith(compareBy<NoteEntry> { it.path != "${prefix}README.md" }.thenByDescending { it.changedAt }),
                files = files.filter { inside(it.path) }.sortedByDescending { it.changedAt },
            )
        }
    }
}
