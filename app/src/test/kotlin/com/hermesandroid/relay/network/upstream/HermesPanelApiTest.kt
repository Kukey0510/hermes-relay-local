package com.hermesandroid.relay.network.upstream

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesPanelApiTest {
    @Test
    fun panelReadsUseTheConfiguredBaseBearerAndHttpClient() = runTest {
        MockWebServer().use { server ->
            val window = """{"used_percent":12.6,"reset_at":"2026-12-12T12:00:00Z"}"""
            server.enqueue(MockResponse().setBody(
                """
                {
                  "ocg":{"5h":$window,"weekly":$window,"monthly":$window},
                  "codex":{"5h":$window,"weekly":$window,"plan":"pro"}
                }
                """.trimIndent(),
            ))
            server.enqueue(MockResponse().setBody(
                """{"ideas":[{"id":7,"title":"Notes","status":"open"}]}""",
            ))
            server.enqueue(MockResponse().setBody("""[{"name":"android","count":3}]"""))
            val sharedClient = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("X-Test-Client", "shared").build())
            }.build()
            val api = HermesApiClient(server.url("/base/").toString(), "test-key", sharedClient)

            val quota = api.getPanelQuota().getOrThrow()
            assertEquals(87, quota.ocg.monthly.remainingPercent)
            assertEquals("2026-12-12T12:00:00Z", quota.codex.weekly.resetAt)
            assertEquals("pro", quota.codex.plan)
            val idea = api.getPanelIdeas().getOrThrow().single()
            assertEquals("7", idea.id.content)
            assertEquals("Notes", idea.title)
            assertEquals("open", idea.status)
            assertEquals(PanelTag("android", 3), api.getPanelTags().getOrThrow().single())

            for (name in listOf("quota", "ideas", "tags")) {
                val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("GET", request.method)
                assertEquals("/base/panel/$name", request.path)
                assertEquals("Bearer test-key", request.getHeader("Authorization"))
                assertEquals("shared", request.getHeader("X-Test-Client"))
            }
        }
    }

    @Test
    fun panelReadsDistinguishMissingDataAndHttpErrorsFromEmptyLists() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"ocg":null,"codex":null}"""))
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""{"tags":[]}"""))
            val api = HermesApiClient(server.url("/").toString(), "test-key")

            assertTrue(api.getPanelQuota().isFailure)
            assertTrue(api.getPanelIdeas().isFailure)
            assertTrue(api.getPanelTags().getOrThrow().isEmpty())
        }
    }
}
