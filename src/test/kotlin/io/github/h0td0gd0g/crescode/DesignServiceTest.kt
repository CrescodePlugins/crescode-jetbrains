package io.github.h0td0gd0g.crescode

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.openapi.components.service
import com.intellij.openapi.application.runWriteActionAndWait
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/** Runs inside the IDE platform, against a real Crescode. See test.sh. */
class DesignServiceTest : BasePlatformTestCase() {
    override fun runInDispatchThread() = false

    override fun tearDown() {
        // CLion changes this default itself, which the platform's own check then reports as damage.
        CodeInsightSettings.getInstance().AUTO_POPUP_JAVADOC_INFO = CodeInsightSettings().AUTO_POPUP_JAVADOC_INFO
        CrescodeSettings.get().address = DEFAULT_ADDRESS
        super.tearDown()
    }

    private val url = System.getenv("CRESCODE_URL").orEmpty()
    private val password = "correct horse"
    private var token = ""

    private fun api(method: String, path: String, body: String = ""): String {
        val request = HttpRequest.newBuilder(URI("$url/api$path")).header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token").method(method, HttpRequest.BodyPublishers.ofString(body)).build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        assertTrue("$method $path: ${response.statusCode()} ${response.body()}", response.statusCode() in 200..299)
        return response.body()
    }
    private fun value(json: String, key: String) = Regex("\"$key\":\"([^\"]+)\"").find(json)!!.groupValues[1]

    fun testWholeRoundTrip() {
        assumeTrue("CRESCODE_URL is not set", url.isNotEmpty())
        api("POST", "/auth/enable", """{"password":"$password"}""")
        token = value(api("POST", "/auth/login", """{"password":"$password","token":true}"""), "token")
        val files = listOf("api/auth.py", "src/../user.cpp", "missing.py").map { it to UUID.randomUUID() }
        fun fn(file: Int, name: String, status: String, y: Int) =
            """{"id":"${UUID.randomUUID()}","fileId":"${files[file].second}","name":"$name","status":"$status","x":12,"y":$y,"role":"keep","updatedAt":"2026-01-01T00:00:00Z"}"""
        val functions = listOf(fn(0, "logout", "done", 92), fn(0, "login", "todo", 48), fn(0, "refresh", "done", 136), fn(1, "User.save", "in_progress", 48), fn(2, "x", "on_hold", 48))
        val design = """{"files":[${files.joinToString { (n, id) -> """{"id":"$id","name":"$n","x":0,"y":0,"width":232,"height":96}""" }}],"functions":$functions,"calls":[]}"""
        val projectId = value(api("POST", "/projects/import", """{"name":"Auth service","design":$design}"""), "id")

        val auth = myFixture.addFileToProject("api/auth.py", "def login():\n    pass\n\n\ndef logout():\n    pass\n").virtualFile
        myFixture.addFileToProject("user.cpp", "#include \"user.h\"\n\nbool User::save() {\n}\n")
        val settings = CrescodeSettings.get()
        settings.address = url
        val service = project.service<DesignService>()
        service.projectId = projectId
        fun rows() = (service.state.value as ViewState.Ready).files.flatMap { it.functions }
        fun row(name: String) = rows().first { it.fn.name == name }

        runBlocking {
            // Locked until the right password is given.
            service.refresh(force = true)
            assertEquals(ViewState.SignedOut, service.state.value)
            val wrong = runCatching { service.login("wrong password") }.exceptionOrNull()
            assertEquals("WRONG_PASSWORD", (wrong as CrescodeException).code)
            service.login(password)

            // Rows: order, places in the code, and what is missing.
            assertEquals(listOf("login", "logout", "refresh", "User.save", "x"), rows().map { it.fn.name })
            assertEquals(listOf(0, 4, null, 2, null), rows().map { it.position?.line })
            assertNull(row("x").target)
            assertEquals("2/5  40%", progressText(rows().map { it.fn }))
            assertEquals(listOf("Auth service"), service.projects().map { it.name })

            // A status set here is saved, and nothing else changes.
            val before = api("GET", "/projects/$projectId")
            service.setStatus(row("login").fn, Status.ON_HOLD)
            assertEquals(Status.ON_HOLD, row("login").fn.status)
            val after = api("GET", "/projects/$projectId")
            val steady = { json: String -> json.replace(Regex("\"(updatedAt|revision)\":(\"[^\"]*\"|\\d+)"), "") }
            assertEquals(steady(before).replace("\"status\":\"todo\"", "\"status\":\"on_hold\""), steady(after))

            // Changes from the browser arrive, and so does new code.
            api("PATCH", "/projects/$projectId/functions/${row("User.save").fn.id}", """{"status":"done"}""")
            service.refresh()
            assertEquals(Status.DONE, row("User.save").fn.status)
            runWriteActionAndWait { VfsUtil.saveText(auth, "def refresh():\n    pass\n\n\ndef login():\n    pass\n") }
            assertEquals(4, service.positionOf(row("login"))?.line) // moved since the last match
            service.refresh(force = true)
            assertEquals(0, row("refresh").position?.line)

            // Logging out closes the view.
            service.logout()
            assertEquals(ViewState.SignedOut, service.state.value)
            assertNull(Tokens.get(url))
            service.login(password)

            // A deleted project, a server that is away, and a foreign address.
            api("DELETE", "/projects/$projectId")
            service.refresh()
            assertEquals(ViewState.ChooseProject, service.state.value)
            settings.address = "http://127.0.0.1:9"
            service.refresh()
            assertEquals(ViewState.Offline, service.state.value)
            settings.address = "https://example.com"
            service.refresh()
            assertEquals(ViewState.BadAddress, service.state.value)
        }
    }
}
