package me.rerere.rikkahub.web

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.auth.authenticate
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.service.ConversationSession
import me.rerere.rikkahub.web.dto.ErrorResponse
import me.rerere.rikkahub.web.routes.selectMessageBranchRoute
import kotlin.uuid.Uuid
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL

class WebApiModuleRoutingTest {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    @After
    fun tearDown() {
        server?.stop(100, 200)
        server = null
    }

    @Test
    fun rootAndSpaFallbackLoadIndexHtmlWithoutJwt() {
        val baseUrl = startServer(jwtEnabled = false)

        val root = get("$baseUrl/")
        assertEquals(200, root.status)
        assertTrue(root.contentType.contains("text/html"))
        assertTrue(root.body.contains("<!DOCTYPE html>", ignoreCase = true))

        val spaRoute = get("$baseUrl/c/some-id")
        assertEquals(200, spaRoute.status)
        assertTrue(spaRoute.contentType.contains("text/html"))
        assertTrue(spaRoute.body.contains("<!DOCTYPE html>", ignoreCase = true))
    }

    @Test
    fun apiRoutesTakePriorityAndUnknownApiReturnsJson404() {
        val baseUrl = startServer(jwtEnabled = false)

        val api = get("$baseUrl/api/ping")
        assertEquals(200, api.status)
        assertEquals("pong", api.body)

        val unknown = get("$baseUrl/api/unknown")
        assertEquals(404, unknown.status)
        assertTrue(unknown.contentType.contains("application/json"))
        assertTrue(unknown.body.contains("Not Found"))
        assertFalse(unknown.body.contains("<!DOCTYPE html>", ignoreCase = true))
    }

    @Test
    fun jwtProtectsApiButStaticPageLoadsAnonymously() {
        val password = java.util.UUID.randomUUID().toString()
        val baseUrl = startServer(
            jwtEnabled = true,
            accessPassword = { password }
        )

        val root = get("$baseUrl/")
        assertEquals(200, root.status)
        assertTrue(root.body.contains("<!DOCTYPE html>", ignoreCase = true))

        val unauthorized = get("$baseUrl/api/protected")
        assertEquals(401, unauthorized.status)
        assertTrue(unauthorized.contentType.contains("application/json"))
        assertTrue(unauthorized.body.contains("Unauthorized"))

        val token = createWebJwt(password).first
        val authorized = get(
            "$baseUrl/api/protected",
            headers = mapOf(HttpHeaders.Authorization to "Bearer $token")
        )
        assertEquals(200, authorized.status)
        assertEquals("secret", authorized.body)
    }

    @Test
    fun branchSelectionRejectsStaleIdsAndSupportsIndexOnlyClients() {
        val conversation = Conversation.ofId(id = Uuid.random(), assistantId = Uuid.random())
        val first = UIMessage.assistant("first")
        val target = UIMessage.assistant("target")
        val other = UIMessage.assistant("other")
        val node = MessageNode(messages = listOf(first, target, other))
        // The first reply was removed after the client rendered its index list.
        val latest = node.copy(messages = listOf(target, other))
        val session = ConversationSession(
            conversation.id, conversation.copy(messageNodes = listOf(latest)),
            CoroutineScope(Dispatchers.Unconfined), onIdle = {},
        )
        var writes = 0
        val base = startServer(jwtEnabled = false, selectBranch = { id, nodeId, index, expected ->
            assertEquals(conversation.id, id)
            assertEquals(node.id, nodeId)
            if (expected == null) {
                val state = session.state.value
                session.updateConversation(state.copy(messageNodes = listOf(state.messageNodes.single().copy(selectIndex = index))))
            } else {
                session.selectExpectedBranch(nodeId, index, expected) { writes++ }
            }
        })
        val url = "$base/api/conversations/${conversation.id}/nodes/${node.id}/select"

        val moved = request(url, body = """{"selectIndex":1,"expectedMessageId":"${target.id}"}""")
        assertEquals(409, moved.status)
        assertTrue(moved.contentType.contains("application/json"))
        assertTrue(moved.body.contains("Message branch changed"))
        // Validate the ID even when the supplied index is already selected.
        assertEquals(409, request(url, body = """{"selectIndex":0,"expectedMessageId":"${other.id}"}""").status)
        assertEquals(409, request(url, body = """{"selectIndex":2,"expectedMessageId":"${other.id}"}""").status)
        assertEquals(400, request(url, body = """{"selectIndex":1,"expectedMessageId":"invalid"}""").status)
        assertEquals(0, writes)
        assertEquals(latest, session.state.value.messageNodes.single())
        assertEquals(202, request(url, body = """{"selectIndex":1,"expectedMessageId":"${other.id}"}""").status)
        assertEquals(1, writes)
        assertEquals(other.id, session.state.value.messageNodes.single().currentMessage.id)
        assertEquals(202, request(url, body = """{"selectIndex":0}""").status)
        assertEquals(target.id, session.state.value.messageNodes.single().currentMessage.id)
    }

    private fun startServer(
        jwtEnabled: Boolean,
        accessPassword: () -> String = { "" },
        selectBranch: (suspend (Uuid, Uuid, Int, Uuid?) -> Unit)? = null,
    ): String {
        val port = ServerSocket(0).use { it.localPort }
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            install(ContentNegotiation) {
                json()
            }
            install(StatusPages) {
                exception<ApiException> { call, cause ->
                    call.respond(cause.status, ErrorResponse(cause.message, cause.status.value))
                }
                status(HttpStatusCode.NotFound) { call, status ->
                    call.respond(status, ErrorResponse("Not Found", status.value))
                }
            }
            installWebApiAuthentication(
                jwtEnabled = jwtEnabled,
                accessPassword = accessPassword
            )
            routing {
                route("/api") {
                    get("/ping") { call.respondText("pong") }
                    if (jwtEnabled) {
                        authenticate("auth-jwt") {
                            get("/protected") { call.respondText("secret") }
                        }
                    } else {
                        get("/protected") { call.respondText("secret") }
                    }
                    if (selectBranch != null) {
                        route("/conversations") { selectMessageBranchRoute(selectBranch) }
                    }
                    webApiNotFoundFallback()
                }
                webStaticResourcesRoute()
            }
        }.start(wait = false)
        awaitPort(port)
        return "http://127.0.0.1:$port"
    }

    private fun awaitPort(port: Int) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            try {
                Socket("127.0.0.1", port).use { return }
            } catch (_: Exception) {
                Thread.sleep(50)
            }
        }
        error("Test server did not start on port $port")
    }

    private data class HttpResult(
        val status: Int,
        val contentType: String,
        val body: String
    )

    private fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResult = request(url, headers)

    private fun request(url: String, headers: Map<String, String> = emptyMap(), body: String? = null): HttpResult {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (body == null) "GET" else "POST"
            connectTimeout = 5_000
            readTimeout = 5_000
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
            if (body != null) {
                doOutput = true
                setRequestProperty(HttpHeaders.ContentType, "application/json")
            }
        }
        return try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            HttpResult(
                status = status,
                contentType = connection.contentType.orEmpty(),
                body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            )
        } finally {
            connection.disconnect()
        }
    }
}
