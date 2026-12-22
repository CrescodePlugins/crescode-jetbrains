package io.github.h0td0gd0g.crescode

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

enum class Status(val code: String, val textKey: String) {
    TODO("todo", "status.todo"),
    IN_PROGRESS("in_progress", "status.inProgress"),
    DONE("done", "status.done"),
    ON_HOLD("on_hold", "status.onHold");

    companion object {
        fun of(code: String) = entries.first { it.code == code }
    }
}

data class ProjectInfo(val id: String, val name: String, val revision: Int)
data class ProjectSummary(val id: String, val name: String, val done: Int, val total: Int)
data class DesignFile(val id: String, val name: String)
data class DesignFunction(
    val id: String, val fileId: String, val name: String, val status: Status, val role: String, val x: Double, val y: Double,
)
data class Design(val project: ProjectInfo, val files: List<DesignFile>, val functions: List<DesignFunction>)

/** [code] is Crescode's own error code, or OFFLINE, or BAD_URL. */
class CrescodeException(val code: String) : Exception(code)

/** Designs stay on this computer, so any other host is refused. */
fun originOf(address: String): String {
    val uri = runCatching { URI(address.trim()) }.getOrNull()
    val local = uri?.host == "localhost" || uri?.host == "127.0.0.1"
    if (uri == null || uri.scheme != "http" || !local || uri.userInfo != null) throw CrescodeException("BAD_URL")
    return "http://${uri.host}" + if (uri.port == -1) "" else ":${uri.port}"
}

/** Every call blocks, so call it from a background thread. */
class Client(private val address: () -> String, private val token: (origin: String) -> String?) {
    private val http = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .proxy(HttpClient.Builder.NO_PROXY)
        .connectTimeout(TIMEOUT)
        .build()

    private fun request(path: String, method: String = "GET", body: JsonObject? = null): JsonElement {
        val origin = originOf(address())
        val builder = HttpRequest.newBuilder(URI("$origin/api$path")).timeout(TIMEOUT)
        token(origin)?.let { builder.header("Authorization", "Bearer $it") }
        if (body != null) builder.header("Content-Type", "application/json")
        val content = body?.let { HttpRequest.BodyPublishers.ofString(it.toString()) } ?: HttpRequest.BodyPublishers.noBody()
        val (status, json) = try {
            val response = http.send(builder.method(method, content).build(), HttpResponse.BodyHandlers.ofString())
            response.statusCode() to JsonParser.parseString(response.body())
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Exception) {
            throw CrescodeException("OFFLINE") // or something else is listening there
        }
        if (status in 200..299) return json
        throw CrescodeException(runCatching { json.asJsonObject["error"].asJsonObject["code"].asString }.getOrDefault("REQUEST_FAILED"))
    }

    /** The password is only sent, never kept; the token stands in for it afterwards. */
    fun login(password: String): String = read {
        val body = JsonObject().apply { addProperty("password", password); addProperty("token", true) }
        request("/auth/login", "POST", body).asJsonObject["token"].asString
    }

    fun logout() {
        request("/auth/logout", "POST", JsonObject())
    }

    fun list(): List<ProjectSummary> = read {
        request("/projects").asJsonArray.map { it.asJsonObject }.map { p ->
            val counts = p["counts"].asJsonObject
            ProjectSummary(p.text("id"), p.text("name"), counts["done"].asInt, Status.entries.sumOf { counts[it.code].asInt })
        }
    }

    fun info(id: String): ProjectInfo = read { project(request("/projects/$id/info").asJsonObject) }

    fun get(id: String): Design = read {
        val json = request("/projects/$id").asJsonObject
        val design = json["design"].asJsonObject
        Design(
            project(json["project"].asJsonObject),
            design["files"].asJsonArray.map { it.asJsonObject }.map { DesignFile(it.text("id"), it.text("name")) },
            design["functions"].asJsonArray.map { it.asJsonObject }.map {
                DesignFunction(
                    it.text("id"), it.text("fileId"), it.text("name"), Status.of(it.text("status")), it.text("role"),
                    it["x"].asDouble, it["y"].asDouble,
                )
            },
        )
    }

    fun setStatus(projectId: String, functionId: String, status: Status) {
        request("/projects/$projectId/functions/$functionId", "PATCH", JsonObject().apply { addProperty("status", status.code) })
    }

    private fun project(json: JsonObject) = ProjectInfo(json.text("id"), json.text("name"), json["revision"].asInt)
    private fun JsonObject.text(key: String): String = get(key).asString

    /** An answer in an unknown form is as good as none. */
    private fun <T> read(block: () -> T): T = try {
        block()
    } catch (e: CrescodeException) {
        throw e
    } catch (e: InterruptedException) {
        throw e
    } catch (_: RuntimeException) {
        throw CrescodeException("OFFLINE")
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
