package io.github.h0td0gd0g.crescode

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CustomShortcutSet
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.SimpleToolWindowPanel
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.PopupHandler
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.TreeUIHelper
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.dsl.listCellRenderer.textListCellRenderer
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.launchOnShow
import com.intellij.util.ui.tree.TreeUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

private val ICONS: Map<Status, Icon> = Status.entries.associateWith {
    IconLoader.getIcon("/icons/${it.code}.svg", CrescodeToolWindowFactory::class.java)
}

class CrescodeToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = CrescodePanel(project, toolWindow)
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(panel, null, false))
    }
}

class CrescodePanel(private val project: Project, private val toolWindow: ToolWindow) : SimpleToolWindowPanel(true, true) {
    private val service = project.service<DesignService>()
    private val root = DefaultMutableTreeNode()
    private val model = DefaultTreeModel(root)
    val tree = Tree(model)
    private lateinit var scope: CoroutineScope
    /** Everything starts expanded, so only what the user closed is remembered. */
    private val closed = mutableSetOf<String>()

    init {
        tree.isRootVisible = false
        tree.showsRootHandles = true
        tree.selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        tree.cellRenderer = Renderer()
        TreeUIHelper.getInstance().installTreeSpeedSearch(tree, { path -> nameOf(path) }, false)
        setContent(ScrollPaneFactory.createScrollPane(tree, true))

        val open = action("action.goToCode", AllIcons.Actions.EditSource, { selected() != null }) { goToCode() }
        open.registerCustomShortcutSet(CustomShortcutSet.fromString("ENTER"), tree)
        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean = (selected() != null).also { if (it) goToCode() }
        }.installOn(tree)

        val statuses = Status.entries.map { status ->
            action(status.textKey, ICONS.getValue(status), { selected()?.fn?.status.let { it != null && it != status } }) {
                selected()?.let { row -> act { service.setStatus(row.fn, status) } }
            }
        }
        val statusMenu = DefaultActionGroup(message("action.setStatus"), statuses).apply {
            isPopup = true
            templatePresentation.icon = AllIcons.Actions.Edit
        }
        PopupHandler.installPopupMenu(tree, DefaultActionGroup(listOf(open, Separator()) + statuses), "CrescodePopup")

        val signedIn = { service.state.value.let { it is ViewState.Ready || it is ViewState.ChooseProject } }
        val toolbar = ActionManager.getInstance().createActionToolbar(
            "CrescodeToolbar",
            DefaultActionGroup(
                statusMenu,
                action("action.selectProject", AllIcons.Actions.ProjectDirectory, signedIn) { selectProject() },
                action("action.openBrowser", AllIcons.General.Web) { openBrowser() },
                action("action.refresh", AllIcons.Actions.Refresh) { act { service.refresh(force = true) } },
                Separator(),
                action("action.logout", AllIcons.Actions.Exit, signedIn) { act { service.logout() } },
            ),
            true,
        )
        toolbar.targetComponent = tree
        setToolbar(toolbar.component)

        val bus = project.messageBus.connect(toolWindow.disposable)
        bus.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) = service.codeChanged()
        })
        bus.subscribe(DumbService.DUMB_MODE, object : DumbService.DumbModeListener {
            override fun exitDumbMode() = service.codeChanged()
        })
        show(service.state.value)
        // Talks to Crescode only while someone can see the result.
        launchOnShow("Crescode") {
            scope = this
            launch { service.watch() }
            service.state.collect { show(it) }
        }
    }

    private fun action(key: String, icon: Icon, enabled: () -> Boolean = { true }, run: () -> Unit) =
        object : DumbAwareAction(message(key), null, icon) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled() }
            override fun actionPerformed(e: AnActionEvent) = run()
        }

    private fun act(block: suspend () -> Unit) {
        scope.launch(Dispatchers.EDT) {
            try {
                block()
            } catch (e: CrescodeException) {
                notify(errorText(e.code), NotificationType.ERROR)
            }
        }
    }

    private fun notify(content: String, type: NotificationType) =
        NotificationGroupManager.getInstance().getNotificationGroup("Crescode").createNotification(content, type).notify(project)

    private fun item(path: TreePath?) = (path?.lastPathComponent as? DefaultMutableTreeNode)?.userObject
    private fun selected() = item(tree.selectionPath) as? FunctionRow
    private fun nameOf(path: TreePath) = when (val it = item(path)) {
        is FileRow -> it.file.name
        is FunctionRow -> it.fn.name
        else -> ""
    }
    private fun idOf(node: Any?) = when (val it = (node as? DefaultMutableTreeNode)?.userObject) {
        is FileRow -> it.file.id
        is FunctionRow -> it.fn.id
        else -> null
    }

    private fun show(state: ViewState) {
        val files = (state as? ViewState.Ready)?.files.orEmpty()
        val chosen = idOf(tree.selectionPath?.lastPathComponent)
        for (node in root.children().toList()) {
            val id = idOf(node) ?: continue
            if (tree.isExpanded(TreeUtil.getPathFromRoot(node))) closed -= id else closed += id
        }
        root.removeAllChildren()
        for (file in files) {
            val node = DefaultMutableTreeNode(file)
            file.functions.forEach { node.add(DefaultMutableTreeNode(it)) }
            root.add(node)
        }
        model.reload()
        for (node in root.children()) if (idOf(node) !in closed) tree.expandPath(TreeUtil.getPathFromRoot(node))
        TreeUtil.treeNodeTraverser(root).find { chosen != null && idOf(it) == chosen }?.let { tree.selectionPath = TreeUtil.getPathFromRoot(it) }
        toolWindow.title = (state as? ViewState.Ready)?.design?.let { "${it.project.name}  ${progressText(it.functions)}" }.orEmpty()
        explain(state)
    }

    /** What to do when there is nothing to list. */
    private fun explain(state: ViewState) {
        val empty = tree.emptyText.clear()
        fun line(key: String) = empty.appendLine(message(key))
        fun link(key: String, run: () -> Unit) = empty.appendLine(message(key), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { run() }
        when (state) {
            ViewState.Loading -> line("empty.loading")
            ViewState.Offline -> {
                line("empty.offline")
                link("empty.retry") { act { service.refresh(force = true) } }
                link("empty.address") { openSettings() }
            }
            ViewState.BadAddress -> {
                line("empty.badAddress")
                link("empty.address") { openSettings() }
            }
            ViewState.SignedOut -> {
                line("empty.signedOut")
                link("action.login") { logIn() }
            }
            ViewState.ChooseProject -> {
                line("empty.choose")
                link("action.selectProject") { selectProject() }
            }
            is ViewState.Ready -> {
                line("empty.noFiles")
                link("action.openBrowser") { openBrowser() }
            }
        }
    }

    private fun openSettings() = ShowSettingsUtil.getInstance().showSettingsDialog(project, CrescodeConfigurable::class.java)

    private fun openBrowser() = act { BrowserUtil.browse(originOf(CrescodeSettings.get().address)) }

    private fun logIn() {
        val password = Messages.showPasswordDialog(project, message("login.prompt"), message("action.login"), null)
        if (!password.isNullOrEmpty()) act { service.login(password) }
    }

    private fun selectProject() = act {
        val projects = service.projects()
        if (projects.isEmpty()) return@act notify(message("empty.noProjects"), NotificationType.INFORMATION).let { }
        JBPopupFactory.getInstance().createPopupChooserBuilder(projects)
            .setTitle(message("empty.choose"))
            .setRenderer(textListCellRenderer<ProjectSummary> { "${it?.name}  ${it?.done}/${it?.total}" })
            .setNamerForFiltering { it.name }
            .setItemChosenCallback { act { service.choose(it.id) } }
            .createPopup()
            .showInCenterOf(this)
    }

    private fun goToCode() {
        val row = selected() ?: return
        act {
            val file = row.target?.takeIf { it.isValid }
                ?: return@act notify(message("missing.file", row.file.name), NotificationType.INFORMATION)
            val position = service.positionOf(row)
            if (position == null) notify(message("missing.function", row.fn.name, row.file.name), NotificationType.INFORMATION)
            OpenFileDescriptor(project, file, position?.line ?: -1, position?.column ?: -1).navigate(true)
        }
    }
}

fun errorText(code: String): String = when (code) {
    "OFFLINE", "BAD_URL" -> message("error.offline")
    "NOT_SIGNED_IN" -> message("empty.signedOut")
    "WRONG_PASSWORD" -> message("error.wrongPassword")
    "TOO_MANY_ATTEMPTS" -> message("error.tooManyAttempts")
    "PASSWORD_NOT_SET" -> message("error.passwordNotSet")
    "NOT_FOUND" -> message("error.oldServer")
    else -> message("error.status")
}

private class Renderer : ColoredTreeCellRenderer() {
    override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
        when (val item = (value as? DefaultMutableTreeNode)?.userObject) {
            is FileRow -> {
                icon = AllIcons.FileTypes.Text
                append(item.file.name)
                gray(progressText(item.functions.map { it.fn }))
                if (item.target == null) gray(message("missing.fileShort"))
            }
            is FunctionRow -> {
                // Marked as done, but there is nothing to show for it.
                val suspicious = item.fn.status == Status.DONE && item.position == null
                icon = if (suspicious) AllIcons.General.Warning else ICONS[item.fn.status]
                append(item.fn.name)
                gray(message(item.fn.status.textKey))
                if (item.position == null) gray(message("missing.functionShort"))
                toolTipText = item.fn.role.takeIf { it.isNotBlank() }
            }
        }
    }

    private fun gray(text: String) = append("  $text", SimpleTextAttributes.GRAYED_ATTRIBUTES)
}
