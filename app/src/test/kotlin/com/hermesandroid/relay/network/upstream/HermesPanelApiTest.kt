package com.hermesandroid.relay.network.upstream

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesPanelApiTest {
    @Test
    fun panelReadsUseTheConfiguredBaseBearerAndHttpClient() = runTest {
        MockWebServer().use { server ->
            // Shape copied from the live relay-gateway /panel/quota response.
            val window = """{"used_percent":12.6,"resets_at":"12-12 12:00","limit_usd":40}"""
            server.enqueue(MockResponse().setBody(
                """
                {
                  "ocg":{"rolling":$window,"weekly":$window,"monthly":$window},
                  "codex":{
                    "five_hour":{"used_percent":0,"resets_at":"12-12 12:02","next_reset":"12-12 17:02"},
                    "weekly":{"used_percent":14,"resets_at":"12-17 15:39","plan":"plus"}
                  },
                  "generated_at":"2026-12-12T08:00:00+08:00"
                }
                """.trimIndent(),
            ))
            server.enqueue(MockResponse().setBody(
                """{"updated":"2026-12-10","items":[{"id":"IDEA-022","title":"Board game","status":"active","created":"2026-12-10"}]}""",
            ))
            server.enqueue(MockResponse().setBody(
                """{"updated_at":"2026-12-07 11:22:35","tags":[{"name":"android","note":null,"count":3,"updated_at":null}]}""",
            ))
            server.enqueue(MockResponse().setBody(
                """
                {
                  "updated_at":"2026-12-07 11:22:35",
                  "tags":[{
                    "name":"Relay CUA 优化",
                    "note":"relay computer use 优化",
                    "updated_at":"2026-11-26 12:36:25",
                    "sessions":[{
                      "session_id":"20261126_115110_57f2c187",
                      "title":"Example",
                      "platform":"qqbot"
                    }]
                  }]
                }
                """.trimIndent(),
            ))
            val sharedClient = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("X-Test-Client", "shared").build())
            }.build()
            val api = HermesApiClient(server.url("/base/").toString(), "test-key", sharedClient)

            val quota = api.getPanelQuota().getOrThrow()
            assertEquals(87, quota.ocg.monthly?.remainingPercent)
            assertEquals("12-12 12:00", quota.ocg.weekly?.resetsAt)
            assertEquals("12-12 17:02", quota.codex.fiveHours?.nextReset)
            assertEquals("12-17 15:39", quota.codex.weekly?.resetsAt)
            assertEquals("plus", quota.codex.plan)

            val idea = api.getPanelIdeas().getOrThrow().single()
            assertEquals("IDEA-022", idea.id.content)
            assertEquals("Board game", idea.title)
            assertEquals("active", idea.status)
            assertEquals(PanelTag("android", 3), api.getPanelTags().getOrThrow().single())

            assertEquals(
                SessionTag(
                    name = "Relay CUA 优化",
                    note = "relay computer use 优化",
                    sessions = listOf(TagSession("20261126_115110_57f2c187", "Example", "qqbot")),
                ),
                api.getSessionTags().getOrThrow().single(),
            )

            for (name in listOf("quota", "ideas", "tags", "session-tags")) {
                val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("GET", request.method)
                assertEquals("/base/panel/$name", request.path)
                assertEquals("Bearer test-key", request.getHeader("Authorization"))
                assertEquals("shared", request.getHeader("X-Test-Client"))
            }
        }
    }

    @Test
    fun ideaDetailUsesAnEncodedIdSegmentAndPreservesMarkdown() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"id":"group/idea?","code":"p5-jc","title":"Example","status":"active","description":"Notes","artifacts":[{"name":"spec.md","content":"# Spec\n\n````md\n```\ncode\n```\n````"}]}""",
            ))
            server.enqueue(MockResponse().setBody(
                """{"id":"empty","code":"p6","title":"Empty","status":"active","description":"","artifacts":[]}""",
            ))
            val api = HermesApiClient(server.url("/base/").toString(), "test-key")

            val detail = api.getPanelIdeaDetail("group/idea?").getOrThrow()
            assertEquals("group/idea?", detail.id)
            assertEquals("p5-jc", detail.code)
            assertEquals("Notes", detail.description)
            assertEquals(PanelIdeaArtifact("spec.md", "# Spec\n\n````md\n```\ncode\n```\n````"), detail.artifacts.single())
            val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("GET", request.method)
            assertEquals("/base/panel/ideas/group%2Fidea%3F", request.path)
            assertEquals("Bearer test-key", request.getHeader("Authorization"))
            assertTrue(api.getPanelIdeaDetail("empty").getOrThrow().artifacts.isEmpty())
        }
    }

    @Test
    fun panelReadsDistinguishMissingSlicesAndHttpErrorsFromEmptyLists() = runTest {
        MockWebServer().use { server ->
            // A provider whose usage script failed: the gateway keeps 200 and nulls the slice.
            server.enqueue(MockResponse().setBody(
                """
                {
                  "ocg":{"rolling":null,"weekly":null,"monthly":null,"error":"could not parse rolling"},
                  "codex":{"five_hour":null,"weekly":null,"error":"usage script failed"}
                }
                """.trimIndent(),
            ))
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("""{"tags":[]}"""))
            server.enqueue(MockResponse().setBody("""{"tags":[]}"""))
            server.enqueue(MockResponse().setResponseCode(404))
            val api = HermesApiClient(server.url("/").toString(), "test-key")

            val quota = api.getPanelQuota().getOrThrow()
            assertNull(quota.ocg.monthly)
            assertNull(quota.codex.plan)
            assertTrue(api.getPanelIdeas().isFailure)
            assertTrue(api.getPanelTags().getOrThrow().isEmpty())
            assertTrue(api.getSessionTags().getOrThrow().isEmpty())
            assertTrue(api.getSessionTags().isFailure)
        }
    }
}
