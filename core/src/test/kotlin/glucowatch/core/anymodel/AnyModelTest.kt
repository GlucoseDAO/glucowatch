package glucowatch.core.anymodel

import glucowatch.core.HttpRequest
import glucowatch.core.HttpResponse
import glucowatch.core.HttpTransport
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AnyModelTest {
    private val recipe = AnyModel.examples.first { it.id == "example-recipe" }
    private val jpeg = byteArrayOf(-1, -40, -1, 1, 2, 3)

    private class Fake(val answer: (HttpRequest) -> HttpResponse) : HttpTransport {
        val seen = mutableListOf<HttpRequest>()
        override fun execute(request: HttpRequest): HttpResponse { seen += request; return answer(request) }
    }
    private fun said(content: String) = HttpResponse(200, """{"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(content)}}}]}""")

    @Test fun `the examples are complete and use the default service`() {
        assertTrue(AnyModel.examples.size >= 3)
        AnyModel.examples.forEach { assertNull(it.problem(), it.name); assertEquals("openrouter.ai", it.host); assertTrue(it.instruction.isNotBlank()) }
        assertEquals(AnyModel.examples.size, AnyModel.examples.map { it.id }.toSet().size)
        assertEquals("Photo or text in, text out · openrouter.ai", recipe.line)
    }

    @Test fun `a description says what is missing in words`() {
        assertTrue("name" in AnyModel("a", "").problem()!!)
        assertTrue("Tick" in AnyModel("a", "x", inputs = emptySet()).problem()!!)
        assertTrue("Tick" in AnyModel("a", "x", inputs = setOf(AnyInput.AUDIO)).problem()!!, "a kind that is not built cannot be a model's only input")
        assertEquals("Make a recipe", recipe.action)
        assertTrue("https" in AnyModel("a", "x", url = "openrouter.ai").problem()!!)
        assertTrue("which model" in AnyModel("a", "x", model = " ").problem()!!)
        assertTrue("owner/name" in AnyModel("a", "x", place = AnyPlace.PHONE, hub = "dinov2").problem()!!)
        val phone = AnyModel("a", "x", place = AnyPlace.PHONE, hub = "GlucoseDao/food-photo-nutrition-dinov2")
        assertNull(phone.problem())
        assertEquals("", phone.host)
        assertEquals("Photo in, numbers out · on this phone", phone.line)
        assertEquals("main", phone.phoneRepository()?.revision)
        assertEquals("v1", phone.copy(hub = "${phone.hub}@v1").phoneRepository()?.revision)
        assertEquals("https://huggingface.co/${phone.hub}/resolve/v1/anymodel.json",
            phone.copy(hub = "${phone.hub}@v1").phoneRepository()?.artifactUrl("anymodel.json"))
        assertTrue("repository" in phone.copy(hub = "https://huggingface.co/a/b/resolve/main/model.onnx").problem()!!)
    }

    @Test fun `models are stored as JSON and read back, and a broken store reads as empty`() {
        val mine = recipe.copy(id = "m1", name = "My \"own\" one", inputs = setOf(AnyInput.PHOTO), place = AnyPlace.PHONE, hub = "a/b@v1")
        assertEquals(listOf(recipe, mine), AnyModel.listFromJson(AnyModel.listToJson(listOf(recipe, mine))))
        assertEquals(emptyList(), AnyModel.listFromJson("not json"))
        assertEquals(emptyList(), AnyModel.listFromJson("""[{"name":"no id"}]"""))
        assertFalse("key" in AnyModel.listToJson(listOf(recipe)), "a key is never part of a model's description")
        val old = AnyModel.listFromJson("""[{"id":"old","name":"Old","place":"PHONE","hub":"a/b","inputs":["TEXT"]}]""").single()
        assertEquals("main", old.phoneRepository()?.revision)
        assertEquals(mine.line, old.line)
    }

    @Test fun `the request carries the instruction, the conversation in order, and the photo inside`() {
        val turns = listOf(AnyTurn(true, "", jpeg), AnyTurn(false, "A cake."), AnyTurn(true, "For four people?"))
        val request = AnyModelChat(recipe, "sk-test-1").request(turns)
        assertEquals("POST" to "https://openrouter.ai/api/v1/chat/completions", request.method to request.url)
        assertEquals("Bearer sk-test-1", request.headers["Authorization"])
        assertEquals(setOf("Content-Type", "Authorization"), request.headers.keys)
        val body = Json.parseToJsonElement(request.body!!).jsonObject
        assertEquals(setOf("model", "max_tokens", "messages"), body.keys)
        val messages = body["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "user"), messages.map { it["role"]!!.jsonPrimitive.content })
        assertEquals(recipe.instruction, messages[0]["content"]!!.jsonPrimitive.content)
        val parts = messages[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals("Here is the photo.", parts[0]["text"]!!.jsonPrimitive.content)
        assertTrue(parts[1]["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,/9j/"))
        assertEquals("For four people?", messages[3]["content"]!!.jsonPrimitive.content)
    }

    @Test fun `the answer is the model's words, also when given in parts`() {
        val fake = Fake { said("  Flour 200 g\n1. Mix.  ") }
        assertEquals("Flour 200 g\n1. Mix.", AnyModelChat(recipe, "k", fake).ask(listOf(AnyTurn(true, "cake"))))
        assertEquals("ab", AnyModelChat.answer("""{"choices":[{"message":{"content":[{"type":"text","text":"a"},{"type":"text","text":"b"}]}}]}"""))
        assertNull(AnyModelChat.answer("""{"choices":[]}"""))
        assertNull(AnyModelChat.answer("<html>"))
    }

    @Test fun `a test of the service sends a few words and says why it failed`() {
        val fake = Fake { said("OK") }
        assertNull(AnyModelChat(recipe, "k", fake).check())
        assertFalse("image_url" in fake.seen.single().body!!)
        assertNull(AnyModelChat(recipe, "k", fake).check(jpeg))
        assertTrue("image_url" in fake.seen.last().body!!, "with a picture the test also shows whether the model takes photos")
        assertTrue("refused the key" in AnyModelChat(recipe, "k", Fake { HttpResponse(401, "{}") }).check()!!)
    }

    @Test fun `failures are said in words and nothing is sent without a key or a turn`() {
        val turn = listOf(AnyTurn(true, "hi"))
        val never = Fake { error("must not be called") }
        assertTrue("key" in assertFailsWith<AnyModelFailure> { AnyModelChat(recipe, " ", never).ask(turn) }.message!!)
        assertTrue("nothing to send" in assertFailsWith<AnyModelFailure> { AnyModelChat(recipe, "k", never).ask(emptyList()) }.message!!)
        assertTrue("on the phone" in assertFailsWith<AnyModelFailure> { AnyModelChat(recipe.copy(place = AnyPlace.PHONE), "k", never).ask(turn) }.message!!)
        assertTrue(never.seen.isEmpty())
        fun status(code: Int, body: String = "{}") = assertFailsWith<AnyModelFailure> { AnyModelChat(recipe, "k", Fake { HttpResponse(code, body) }).ask(turn) }.message!!
        assertTrue("refused the key" in status(401))
        assertTrue("no credit" in status(402))
        assertTrue("does not know the model" in status(404))
        assertTrue("busy" in status(429))
        assertTrue(status(500, """{"error":{"message":"upstream down"}}""").endsWith("answered 500: upstream down"))
        assertTrue("no text" in assertFailsWith<AnyModelFailure> { AnyModelChat(recipe, "k", Fake { said("  ") }).ask(turn) }.message!!)
        assertTrue("could not be reached" in assertFailsWith<AnyModelFailure> { AnyModelChat(recipe, "k", Fake { throw IOException("timeout") }).ask(turn) }.message!!)
    }
}
