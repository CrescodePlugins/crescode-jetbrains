package io.github.h0td0gd0g.crescode

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.impl.LoadTextUtil
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A function in the design and, if it was found, its place in the code. */
data class FunctionRow(val fn: DesignFunction, val file: DesignFile, val target: VirtualFile?, val position: CodePosition?)
data class FileRow(val file: DesignFile, val target: VirtualFile?, val functions: List<FunctionRow>)

sealed interface ViewState {
    data object Loading : ViewState
    data object Offline : ViewState
    data object BadAddress : ViewState
    data object SignedOut : ViewState
    data object ChooseProject : ViewState
    data class Ready(val design: Design, val files: List<FileRow>) : ViewState
}

/** Never 100% while something is unfinished, like in the app. */
fun progressText(functions: List<DesignFunction>): String {
    val done = functions.count { it.status == Status.DONE }
    if (functions.isEmpty()) return "0/0"
    val percent = (done * 100.0 / functions.size).roundToInt()
    return "$done/${functions.size}  ${if (done < functions.size) minOf(99, percent) else 100}%"
}

private const val PROJECT_KEY = "crescode.project"
private const val CHECK_EVERY = 3000L
private const val CODE_DELAY = 500L
private const val MAX_BYTES = 2_000_000L

/** Keeps the design of one IDE project in step with Crescode and with the code. */
@Service(Service.Level.PROJECT)
class DesignService(private val project: Project, private val scope: CoroutineScope) {
    private val client = Client({ CrescodeSettings.get().address }, Tokens::get)
    private val current = MutableStateFlow<ViewState>(ViewState.Loading)
    val state: StateFlow<ViewState> = current

    /** One refresh at a time, so that an old answer never replaces a newer one. */
    private val turn = Mutex()
    private var matching: Job? = null

    var projectId: String?
        get() = PropertiesComponent.getInstance(project).getValue(PROJECT_KEY)
        set(value) = PropertiesComponent.getInstance(project).setValue(PROJECT_KEY, value)

    fun refreshLater() {
        scope.launch { refresh(force = true) }
    }

    /** Runs until cancelled; the tool window calls it while it is visible. */
    suspend fun watch() {
        refresh(force = true)
        while (true) {
            delay(CHECK_EVERY)
            refresh()
        }
    }

    /** Reads the design again if it changed, or always when [force] is set. */
    suspend fun refresh(force: Boolean = false) = turn.withLock {
        val next = withContext(Dispatchers.IO) {
            try {
                read(force)
            } catch (e: CrescodeException) {
                when (e.code) {
                    "BAD_URL" -> ViewState.BadAddress
                    "NOT_SIGNED_IN" -> ViewState.SignedOut
                    "PROJECT_NOT_FOUND" -> ViewState.ChooseProject.also { projectId = null }
                    else -> ViewState.Offline
                }
            }
        }
        if (next != null) current.value = next
    }

    /** null when nothing changed. */
    private suspend fun read(force: Boolean): ViewState? {
        val id = projectId
        if (id == null) {
            client.list() // so that a server that is down is reported first
            return ViewState.ChooseProject
        }
        val shown = (current.value as? ViewState.Ready)?.design?.project
        if (!force && shown?.id == id && client.info(id) == shown) return null
        val design = client.get(id)
        return ViewState.Ready(design, match(design))
    }

    /** The code changed, so the same design has to be matched again. */
    fun codeChanged() {
        matching?.cancel()
        matching = scope.launch {
            delay(CODE_DELAY)
            turn.withLock {
                val shown = current.value as? ViewState.Ready ?: return@withLock
                current.value = shown.copy(files = match(shown.design))
            }
        }
    }

    private suspend fun match(design: Design): List<FileRow> = withContext(Dispatchers.Default) {
        design.files.map { file ->
            val (target, text) = readAction { findFile(file.name).let { it to it?.let(::textOf).orEmpty() } }
            val rows = design.functions.filter { it.fileId == file.id }.sortedWith(compareBy({ it.y }, { it.x })).map { fn ->
                FunctionRow(fn, file, target, target?.let { locate(text, it.name, fn.name) })
            }
            FileRow(file, target, rows)
        }
    }

    private fun textOf(file: VirtualFile): String {
        FileDocumentManager.getInstance().getCachedDocument(file)?.let { return it.text }
        return if (file.length > MAX_BYTES) "" else runCatching { LoadTextUtil.loadText(file).toString() }.getOrDefault("")
    }

    private fun findFile(name: String): VirtualFile? {
        val path = relativePath(name)
        if (path.isEmpty() || project.isDisposed) return null
        val roots = listOfNotNull(project.guessProjectDir()) + ProjectRootManager.getInstance(project).contentRoots
        roots.firstNotNullOfOrNull { root -> root.findFileByRelativePath(path)?.takeUnless { it.isDirectory } }?.let { return it }
        if (DumbService.isDumb(project)) return null // tried again when indexing ends

        // The design may start below the project folder, or leave the extension out.
        val last = path.substringAfterLast('/')
        val scope = GlobalSearchScope.projectScope(project)
        val names = if ('.' in last) listOf(last) else FilenameIndex.getAllFilenames(project).filter { it.startsWith("$last.") }
        val end = "/$path"
        return names.flatMap { FilenameIndex.getVirtualFilesByName(it, scope) }
            .filter { !it.isDirectory && (it.path.endsWith(end) || '.' !in last && it.path.substringBeforeLast('.').endsWith(end)) }
            .minWithOrNull(compareBy({ it.path.length }, { it.path }))
    }

    /** Where the function is now: the code may have moved since it was matched. */
    suspend fun positionOf(row: FunctionRow): CodePosition? =
        row.target?.let { file -> readAction { if (file.isValid) locate(textOf(file), file.name, row.fn.name) else null } }

    suspend fun projects(): List<ProjectSummary> = withContext(Dispatchers.IO) { client.list() }

    suspend fun choose(id: String) {
        projectId = id
        refresh(force = true)
    }

    suspend fun setStatus(fn: DesignFunction, status: Status) {
        val id = (current.value as? ViewState.Ready)?.design?.project?.id ?: return
        try {
            withContext(Dispatchers.IO) { client.setStatus(id, fn.id, status) }
        } finally {
            refresh(force = true)
        }
    }

    suspend fun login(password: String) {
        withContext(Dispatchers.IO) { Tokens.set(originOf(CrescodeSettings.get().address), client.login(password)) }
        refresh(force = true)
    }

    suspend fun logout() {
        withContext(Dispatchers.IO) {
            runCatching { client.logout() } // forgetting the token is enough to log out here
            runCatching { Tokens.set(originOf(CrescodeSettings.get().address), null) }
        }
        refresh(force = true)
    }
}
