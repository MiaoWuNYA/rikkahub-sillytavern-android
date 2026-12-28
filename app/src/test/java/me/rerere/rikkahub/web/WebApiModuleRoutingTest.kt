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
import me.rerere.rikkahub.web.dto.ErrorResponse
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
        val password = "secret-password"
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

    private fun startServer(
        jwtEnabled: Boolean,
        accessPassword: () -> String = { "" }
    ): String {
        val port = ServerSocket(0).use { it.localPort }
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            install(ContentNegotiation) {
                json()
            }
            install(StatusPages) {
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

    private fun get(url: String, headers: Map<String, String> = emptyMap()): HttpResult {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        return try {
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
