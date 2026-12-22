package io.github.h0td0gd0g.crescode

/*
 * Finds where a function is defined, by reading the text. No language support is needed, so it works
 * the same in every IDE. The rules are those of crescode-vscode (src/locate.ts); change both together.
 */

data class CodePosition(val line: Int, val column: Int)

private const val WORD = "[\\p{L}\\p{N}_$]"
private fun word(name: String) = "(?<!$WORD)${Regex.escape(name)}(?!$WORD)"

/** Languages that announce a function with a keyword. NAME stands for the name. */
private val KEYWORD = mapOf(
    "py" to """^\s*(?:async\s+)?(?:def|class)\s+NAME""",
    "go" to """^func\s+(?:\([^)]*\)\s*)?NAME""",
    "rs" to """^[^/]*(?<!\w)fn\s+NAME""",
    "kt" to """^[^/]*(?<!\w)fun\s+(?:<[^>]*>\s*)?(?:[\w<>?]+\.)?NAME""",
    "rb" to """^\s*def\s+(?:self\.)?NAME""",
    "php" to """^[^/#]*(?<!\w)function\s+&?NAME""",
    "swift" to """^[^/]*(?<!\w)func\s+NAME""",
    "lua" to """^(?!\s*--).*(?<!\w)function\s+(?:\w+[.:])*NAME""",
    "sh" to """^\s*(?:function\s+NAME|NAME\s*\(\s*\))""",
)
private const val JS =
    """^\s*(?:export\s+)?(?:(?:const|let|var)\s+NAME\s*(?::[^=]+)?=|(?:(?:public|private|protected|static|readonly)\s+)*NAME\s*=\s*(?:async\s*)?(?:function|\(|\w+\s*=>))"""
private val JS_LIKE = setOf("js", "jsx", "mjs", "cjs", "ts", "tsx", "mts", "cts")
private val HEADERS = setOf("h", "hh", "hpp", "hxx")
private val BRACES = JS_LIKE + HEADERS + setOf("c", "cc", "cpp", "cxx", "ino", "java", "cs", "dart")
private val ALIASES = mapOf("pyw" to "py", "pyi" to "py", "kts" to "kt", "bash" to "sh", "zsh" to "sh")

private val COMMENT = Regex("""^\s*(?://|\*|/\*)""")
private val NOT_A_TYPE =
    Regex("""^\s*(?:return|else|throw|new|delete|case|goto|await|yield|typeof|co_await|co_return|if|while|for|switch|do)(?![\w$])""")
private val PREFIX = Regex("""^[\p{L}\p{N}_$\s:<>,*&~\[\]@#?]*+$""")
/** What may stand between the closing parenthesis and the body. */
private val BEFORE_BODY =
    Regex("""^\s*(?:\{|:|->|=>|(?:const|noexcept|override|final|volatile|throws|try|requires|async|sync)(?![\w$])|&{1,2}\s*\{)""")
private val BODY_OR_END = Regex("""[{;]|=>""")
private val INSIDE_BODY = Regex("""^\s*(?:[{})\]#]|//|/?\*|public:|private:|protected:)""")
private const val LOOK_AHEAD = 40

/** The text after the parenthesis that closes the one at [open]. */
private fun afterParentheses(text: String, open: Int): String? {
    var depth = 0
    for (i in open until text.length) {
        if (text[i] == '(') depth++
        if (text[i] == ')' && --depth == 0) return text.substring(i + 1)
    }
    return null
}

private fun indentOf(line: String) = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) line.length else it }

private class Finder(private val lines: List<String>, private val extension: String, private val own: String) {
    private val name = Regex(word(own))
    private val call = Regex("""${word(own)}\s*(?:<[^()]*>)?\s*\(""")
    private val pattern = (KEYWORD[extension] ?: JS.takeIf { extension in JS_LIKE })?.let { Regex(it.replace("NAME", word(own))) }

    /** In languages like C, only what surrounds the name tells a definition from a call. */
    private fun inBraces(row: Int, declarations: Boolean, owner: Regex?): Int? {
        val line = lines[row]
        val match = call.find(line) ?: return null
        val prefix = line.substring(0, match.range.first)
        if (COMMENT.containsMatchIn(line) || !PREFIX.matches(prefix) || NOT_A_TYPE.containsMatchIn(prefix)) return null
        if (owner != null && !owner.containsMatchIn(prefix)) return null
        val ahead = lines.subList(row, minOf(lines.size, row + LOOK_AHEAD)).joinToString("\n")
        val rest = afterParentheses(ahead, match.range.last) ?: return null
        val end = BODY_OR_END.find(rest)?.value ?: return null
        if (end != ";" && BEFORE_BODY.containsMatchIn(rest)) return match.range.first
        return match.range.first.takeIf { declarations && prefix.isNotBlank() && end == ";" }
    }

    fun search(rows: IntRange, declarations: Boolean, owner: Regex? = null): CodePosition? {
        for (row in rows) {
            if (owner == null) {
                val head = pattern?.find(lines[row])
                if (head != null) return CodePosition(row, head.range.first + name.find(head.value)!!.range.first)
            }
            if (extension in BRACES) inBraces(row, declarations, owner)?.let { return CodePosition(row, it) }
        }
        return null
    }

    fun firstMention(): CodePosition? = firstLine(name, name)

    fun goMethod(owner: String): CodePosition? =
        firstLine(Regex("""^func\s+\([^)]*${word(owner)}[^)]*\)\s*${word(own)}"""), Regex("""${word(own)}\s*[(\[]"""))

    private fun firstLine(line: Regex, column: Regex): CodePosition? {
        val row = lines.indexOfFirst { line.containsMatchIn(it) }
        return if (row < 0) null else CodePosition(row, column.find(lines[row])!!.range.first)
    }

    /** The line ranges that belong to a class, struct, or similar. */
    fun bodies(owner: String): List<IntRange> {
        val start = Regex("""^[^/#*]*(?<!\w)(?:class|struct|interface|object|impl|trait|enum|record|extension|module)\s+(?:.*\s)?${word(owner)}""")
        return lines.indices.filter { start.containsMatchIn(lines[it]) && !lines[it].trimEnd().endsWith(";") }.map { row ->
            val indent = indentOf(lines[row])
            val end = (row + 1 until lines.size).firstOrNull {
                lines[it].isNotBlank() && indentOf(lines[it]) <= indent && !INSIDE_BODY.containsMatchIn(lines[it])
            }
            row + 1 until (end ?: lines.size)
        }
    }
}

/** [fileName] picks the language. [name] may be qualified, as in "User.save" or "User::save". */
fun locate(text: String, fileName: String, name: String): CodePosition? {
    val parts = name.substringBefore('(').split(".", "::", "#").map { it.trim() }.filter { it.isNotEmpty() }
    val own = parts.lastOrNull() ?: return null
    val owner = parts.getOrNull(parts.size - 2)
    val written = fileName.substringAfterLast('/').substringAfterLast('.', "").lowercase()
    val extension = ALIASES[written] ?: written
    val lines = text.split("\r\n", "\n", "\r")
    val finder = Finder(lines, extension, own)

    if (extension !in KEYWORD && extension !in BRACES) return finder.firstMention()
    for (declarations in if (extension in HEADERS) listOf(false, true) else listOf(false)) {
        if (owner == null) {
            finder.search(lines.indices, declarations)?.let { return it }
            continue
        }
        if (extension == "go") return finder.goMethod(owner)
        finder.search(lines.indices, declarations, Regex("""${word(owner)}(?:<[^>]*>)?::~?$"""))?.let { return it }
        finder.bodies(owner).firstNotNullOfOrNull { finder.search(it, declarations) }?.let { return it }
    }
    return null
}

/** A design's file name as a relative path that never leaves the folder. */
fun relativePath(name: String): String {
    val path = ArrayDeque<String>()
    for (part in name.split('/', '\\').map { it.trim() }) {
        if (part == "..") path.removeLastOrNull()
        else if (part.any { it != '.' } && !Regex("[A-Za-z]:").matches(part)) path.addLast(part)
    }
    return path.joinToString("/")
}
