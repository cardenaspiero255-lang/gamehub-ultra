package com.cardenaspiero255.gamehubultra.store

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EpicOAuthBackendClientTest {
    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val responseBody: String
    ) : HttpURLConnection(url) {
        val requestBytes = ByteArrayOutputStream()
        val headers = mutableMapOf<String, String>()

        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getOutputStream() = requestBytes
        override fun getInputStream() = ByteArrayInputStream(responseBody.toByteArray())
        override fun getErrorStream() = ByteArrayInputStream(responseBody.toByteArray())
        override fun getResponseCode(): Int = status
        override fun setRequestProperty(key: String, value: String) {
            headers[key] = value
        }
    }

    private val accountId = "0123456789abcdef0123456789abcdef"
    private val backend = "https://backend.example.test/functions/v1/epic-oauth-exchange"

    @Test
    fun registerStatePostsOnlyBeginActionAndReturnsAcceptedState() {
        lateinit var connection: FakeConnection
        val client = EpicOAuthBackendClient(backend, connectionFactory = { url ->
            FakeConnection(url, 200, """{"state_accepted":true}""").also { connection = it }
        })

        assertTrue(client.registerState("a".repeat(64)))
        val request = org.json.JSONObject(connection.requestBytes.toString(Charsets.UTF_8))
        assertEquals("begin", request.getString("action"))
        assertEquals("a".repeat(64), request.getString("state"))
        assertEquals("POST", connection.requestMethod)
        assertEquals("application/json; charset=utf-8", connection.headers["Content-Type"])
        assertEquals("application/json", connection.headers["Accept"])
    }

    @Test
    fun registerStateReturnsFalseWhenBackendDoesNotAcceptState() {
        val client = EpicOAuthBackendClient(backend, connectionFactory = { url ->
            FakeConnection(url, 200, """{"state_accepted":false}""")
        })

        assertFalse(client.registerState("b".repeat(64)))
    }

    @Test
    fun exchangeCodePostsCodeAndStateAndReturnsOnlyPublicIdentity() {
        lateinit var connection: FakeConnection
        val client = EpicOAuthBackendClient(backend, connectionFactory = { url ->
            FakeConnection(
                url,
                200,
                """{"account_id":"$accountId","displayName":"Player One","access_token":"must-not-escape"}"""
            ).also { connection = it }
        })

        assertEquals(
            EpicAccountIdentity(accountId, "Player One"),
            client.exchangeCode("one-time-code", "c".repeat(64))
        )
        val request = org.json.JSONObject(connection.requestBytes.toString(Charsets.UTF_8))
        assertEquals("exchange", request.getString("action"))
        assertEquals("one-time-code", request.getString("code"))
        assertEquals("c".repeat(64), request.getString("state"))
    }

    @Test
    fun exchangeCodeUsesSafeFallbackForBlankDisplayName() {
        val client = EpicOAuthBackendClient(backend, connectionFactory = { url ->
            FakeConnection(url, 200, """{"account_id":"$accountId","displayName":"  "}""")
        })

        assertEquals(
            EpicAccountIdentity(accountId, "Epic Games"),
            client.exchangeCode("one-time-code", "d".repeat(64))
        )
    }

    @Test
    fun exchangeCodeRejectsMalformedProviderAccountIdentifier() {
        val client = EpicOAuthBackendClient(backend, connectionFactory = { url ->
            FakeConnection(url, 200, """{"account_id":"nickname","displayName":"Player"}""")
        })

        assertFailsWith<IllegalArgumentException> {
            client.exchangeCode("one-time-code", "e".repeat(64))
        }
    }

    @Test
    fun backendRejectsNonSuccessHttpResponseWithoutParsingErrorBodyAsIdentity() {
        val client = EpicOAuthBackendClient(backend, connectionFactory = { url ->
            FakeConnection(url, 403, """{"error":"invalid_state","account_id":"$accountId"}""")
        })

        assertFailsWith<IllegalStateException> {
            client.exchangeCode("one-time-code", "f".repeat(64))
        }
    }

    @Test
    fun backendRejectsMalformedJsonResponse() {
        val client = EpicOAuthBackendClient(backend, connectionFactory = { url ->
            FakeConnection(url, 200, """not-json""")
        })

        assertFailsWith<org.json.JSONException> {
            client.exchangeCode("one-time-code", "0".repeat(64))
        }
    }

    @Test
    fun backendUrlMustBeSecureBeforeOpeningConnection() {
        var opened = false
        val client = EpicOAuthBackendClient("http://backend.example.test/token", connectionFactory = { url ->
            opened = true
            FakeConnection(url, 200, """{"state_accepted":true}""")
        })

        assertFailsWith<IllegalArgumentException> {
            client.registerState("a".repeat(64))
        }
        assertFalse(opened)
    }
}
