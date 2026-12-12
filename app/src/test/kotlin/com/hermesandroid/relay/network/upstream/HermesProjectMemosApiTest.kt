package com.hermesandroid.relay.network.upstream

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesProjectMemosApiTest {
    @Test
    fun readsNestedRemarkItemsUsingTheConfiguredBaseBearerAndClient() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "ok":true,
                      "data":{"items":[
                        {
                          "id":"todo-1","type":"todo","title":"Task","body":"Long text",
                          "due_at":1797000000000,"done":false,"pinned":true,
                          "created_at":1796990000000,"updated_at":1796995000000,
                          "deleted_at":null,"rev":3
                        },
                        {
                          "id":"note-1","type":"note","title":"Note","body":"",
                          "due_at":null,"done":false,"pinned":false,"updated_at":null
                        }
                      ]}
                    }
                    """.trimIndent(),
                ),
            )
            val sharedClient = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("X-Test-Client", "shared").build())
            }.build()
            val api = HermesApiClient(server.url("/base/").toString(), "test-key", sharedClient)

            assertEquals(
                listOf(
                    ProjectMemo("todo-1", "todo", "Task", "Long text", 1797000000000L, false, true, 1796995000000L),
                    ProjectMemo("note-1", "note", "Note", "", null, false, false, null),
                ),
                api.getProjectMemos().getOrThrow(),
            )
            val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("GET", request.method)
            assertEquals("/base/remark/memos", request.path)
            assertEquals("Bearer test-key", request.getHeader("Authorization"))
            assertEquals("shared", request.getHeader("X-Test-Client"))
        }
    }

    @Test
    fun deletesAnEncodedMemoIdWithTheConfiguredBearer() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(204))
            val api = HermesApiClient(server.url("/base/").toString(), "test-key")

            api.deleteProjectMemo("memo/one").getOrThrow()

            val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("DELETE", request.method)
            assertEquals("/base/remark/memos/memo%2Fone", request.path)
            assertEquals("Bearer test-key", request.getHeader("Authorization"))
        }
    }

    @Test
    fun reportsRemarkAndHttpDeletionFailures() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            server.enqueue(MockResponse().setBody("""{"ok":false}"""))
            server.enqueue(MockResponse().setResponseCode(503))
            val api = HermesApiClient(server.url("/").toString(), "test-key")

            assertTrue(api.deleteProjectMemo("memo").isSuccess)
            assertTrue(api.deleteProjectMemo("memo").isFailure)
            assertTrue(api.deleteProjectMemo("memo").isFailure)
        }
    }

    @Test
    fun distinguishesAnEmptyListFromInvalidResponses() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{"items":[]}}"""))
            server.enqueue(MockResponse().setBody("""{"ok":false}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"data":{}}"""))
            server.enqueue(MockResponse().setResponseCode(503))
            val api = HermesApiClient(server.url("/").toString(), "test-key")

            assertTrue(api.getProjectMemos().getOrThrow().isEmpty())
            assertTrue(api.getProjectMemos().isFailure)
            assertTrue(api.getProjectMemos().isFailure)
            assertTrue(api.getProjectMemos().isFailure)
        }
    }
}
