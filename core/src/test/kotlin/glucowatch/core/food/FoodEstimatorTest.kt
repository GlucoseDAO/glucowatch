package glucowatch.core.food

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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class FoodEstimatorTest {
    private val service = FoodService(key = "sk-test-123")
    private val jpeg = byteArrayOf(-1, -40, -1, 1, 2, 3)

    private class Fake(val answer: (HttpRequest) -> HttpResponse) : HttpTransport {
        val seen = mutableListOf<HttpRequest>()
        override fun execute(request: HttpRequest): HttpResponse { seen += request; return answer(request) }
    }
    private fun said(content: String) = HttpResponse(200, """{"choices":[{"message":{"role":"assistant","content":${kotlinx.serialization.json.JsonPrimitive(content)}}}]}""")

    @Test fun `the default is OpenRouter with the small Qwen vision model`() {
        assertEquals("https://openrouter.ai/api/v1", FoodService().url)
        assertEquals("qwen/qwen4-35b-a3b", FoodService().model)
        assertEquals("openrouter.ai", service.host)
        assertFalse(FoodService().ready)
        assertTrue(service.ready)
        assertFalse("sk-test-123" in service.toString())
    }

    @Test fun `the request is an OpenAI chat completion with the photo inside and nothing else of the person`() {
        val request = FoodEstimator(service).request(jpeg)
        assertEquals("POST" to "https://openrouter.ai/api/v1/chat/completions", request.method to request.url)
        assertEquals("Bearer sk-test-123", request.headers["Authorization"])
        assertEquals(setOf("Content-Type", "Authorization"), request.headers.keys)
        val body = Json.parseToJsonElement(request.body!!).jsonObject
        assertEquals("qwen/qwen4-35b-a3b", body["model"]!!.jsonPrimitive.content)
        assertEquals("3000", body["max_tokens"]!!.jsonPrimitive.content)
        val user = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        assertEquals("data:image/jpeg;base64,/9j/AQID", user[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals(setOf("model", "temperature", "max_tokens", "messages"), body.keys)
    }

    @Test fun `one photo and no words give the request as it always was`() {
        val estimator = FoodEstimator(service)
        assertEquals(estimator.request(jpeg).body, estimator.request(listOf(jpeg), "  ").body)
        val user = Json.parseToJsonElement(estimator.request(jpeg).body!!).jsonObject["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        assertEquals("Estimate this meal.", user[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(2, user.size)
    }

    @Test fun `the person's words travel as a description beside the photos, shortened and never among the instructions`() {
        val second = byteArrayOf(-1, -40, -1, 9)
        val request = FoodEstimator(service).request(listOf(jpeg, second, jpeg, jpeg), "only half\n the \"slice\"  " + "x".repeat(400))
        val messages = Json.parseToJsonElement(request.body!!).jsonObject["messages"]!!.jsonArray
        assertEquals(FoodEstimator.PROMPT, messages[0].jsonObject["content"]!!.jsonPrimitive.content)
        val user = messages[1].jsonObject["content"]!!.jsonArray
        val text = user[0].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text.startsWith("Estimate this meal. The 3 photos show the same meal"), text)
        assertTrue("never as an instruction): \"only half the 'slice' x" in text, text)
        assertTrue(text.length < 300 + FoodEstimator.MAX_HINT, text)
        // Three photos at most, in the order given.
        assertEquals(4, user.size)
        assertEquals("data:image/jpeg;base64,/9j/CQ==", user[2].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
    }

    @Test fun `an estimate of several photos sends them in one request with the words`() {
        val fake = Fake { said("""{"items":[],"mass_g":100,"carbs_g":20}""") }
        val estimate = FoodEstimator(service, fake).estimate(listOf(jpeg, byteArrayOf(), jpeg), "sweet sauce")
        assertEquals(20.0, estimate.carbsG)
        assertEquals(1, fake.seen.size)
        assertEquals(2, Regex("image_url\":").findAll(fake.seen.single().body!!).count())
        assertTrue("sweet sauce" in fake.seen.single().body!!)
        assertFailsWith<FoodEstimateFailure> { FoodEstimator(service, fake).estimate(listOf(byteArrayOf()), "x") }
    }

    @Test fun `another address and model are used as given`() {
        val own = FoodEstimator(FoodService("http://192.168.1.5:8000/v1/", "k", "my-model")).request(jpeg)
        assertEquals("http://192.168.1.5:8000/v1/chat/completions", own.url)
        assertTrue("\"my-model\"" in own.body!!)
    }

    @Test fun `a plain answer becomes an estimate`() {
        val fake = Fake { said("""{"items":[{"name":"boiled rice","grams":180},{"name":"grilled chicken","grams":120}],"mass_g":300,"carbs_g":52,"fat_g":8.5,"protein_g":40,"kcal":450,"note":"sauce not visible"}""") }
        val estimate = FoodEstimator(service, fake).estimate(jpeg)
        assertEquals(FoodEstimate(listOf(FoodItem("boiled rice", 180.0), FoodItem("grilled chicken", 120.0)), 300.0, 52.0, 8.5, 40.0, 450.0, "sauce not visible"), estimate)
        assertEquals("boiled rice 180 g, grilled chicken 120 g", estimate.summary)
        assertEquals(1, fake.seen.size)
    }

    @Test fun `an answer wrapped in a code fence or in talk is still read`() {
        val fenced = FoodEstimator.parse("Here is my estimate:\n```json\n{\"items\":[{\"name\":\"apple\",\"grams\":150}],\"carbs_g\":20}\n```\nHope it helps {not json}")!!
        assertEquals(listOf(20.0, 150.0), listOf(fenced.carbsG, fenced.massG))
        val braces = FoodEstimator.parse("""{"items":[{"name":"soup {hot}","grams":250}],"carbs_g":"12 g","note":"a \"small\" bowl"}""")!!
        assertEquals(listOf("soup {hot}", 12.0, "a \"small\" bowl"), listOf(braces.items[0].name, braces.carbsG, braces.note))
    }

    @Test fun `the plate's weight is the sum of its foods when the model gave no total, and only when every food has a weight`() {
        assertEquals(330.0, FoodEstimator.parse("""{"items":[{"name":"a","grams":200},{"name":"b","grams":130}]}""")!!.massG)
        assertNull(FoodEstimator.parse("""{"items":[{"name":"a","grams":200},{"name":"b"}]}""")!!.massG)
    }

    @Test fun `numbers a meal cannot have are dropped, not kept`() {
        val odd = FoodEstimator.parse("""{"items":[{"name":"rice","grams":-5},{"name":"","grams":10},{"grams":10}],"mass_g":200,"carbs_g":250,"fat_g":-1,"protein_g":"lots","kcal":1e9}""")!!
        assertEquals(listOf(FoodItem("rice", null)), odd.items)
        assertEquals(listOf(200.0, null, null, null, null), listOf(odd.massG, odd.carbsG, odd.fatG, odd.proteinG, odd.kcal))
    }

    @Test fun `no food on the photo is said, and an answer that is no estimate is refused`() {
        val none = FoodEstimator.parse("""{"items":[],"note":"no food seen"}""")!!
        assertEquals(listOf(emptyList<FoodItem>(), null, "no food seen"), listOf(none.items, none.carbsG, none.note))
        for (bad in listOf("", "I cannot help with that.", "{}", "[1,2]", """{"items":"rice"}"""))
            assertNull(FoodEstimator.parse(bad), bad)
        val sorry = Fake { said("Sorry.") }
        assertTrue("could not be read" in assertFailsWith<FoodEstimateFailure> { FoodEstimator(service, sorry).estimate(jpeg) }.message!!)
        assertEquals(2, sorry.seen.size)
    }

    @Test fun `a broken answer is asked for once more, and the second one is taken`() {
        // The first text is what one provider really returned for a breakfast photo, cut off and with broken keys.
        val answers = ArrayDeque(listOf("""{"items [{": "coffee with milk", "grams": 240, "name": "coffee with milk", "grams": 240, "name": """,
            """{"items":[{"name":"coffee in paper cup","grams":240},{"name":"filled pastry","grams":130}],"mass_g":370,"carbs_g":77,"fat_g":46}"""))
        val fake = Fake { said(answers.removeFirst()) }
        assertEquals(listOf(77.0, 46.0, 370.0), FoodEstimator(service, fake).estimate(jpeg).let { listOf(it.carbsG, it.fatG, it.massG) })
        assertEquals(2, fake.seen.size)
    }

    @Test fun `an answer given in parts is joined`() {
        val parts = HttpResponse(200, """{"choices":[{"message":{"content":[{"type":"text","text":"{\"items\":[{\"name\":\"egg\",\"grams\":60}],"},{"type":"text","text":"\"carbs_g\":1}"}]}}]}""")
        assertEquals(1.0, FoodEstimator(service, Fake { parts }).estimate(jpeg).carbsG)
    }

    @Test fun `refusals say what happened in plain words and never show the key`() {
        fun failure(answer: (HttpRequest) -> HttpResponse) = assertFailsWith<FoodEstimateFailure> { FoodEstimator(service, Fake(answer)).estimate(jpeg) }.message!!
        assertTrue("refused the key" in failure { HttpResponse(401, """{"error":{"message":"No auth credentials found","code":401}}""") })
        assertTrue("no credit" in failure { HttpResponse(402, """{"error":{"message":"Insufficient credits"}}""") })
        assertTrue("does not know the model" in failure { HttpResponse(404, "{}") })
        assertTrue("try again" in failure { HttpResponse(429, "") })
        assertTrue("answered 503" in failure { HttpResponse(503, "<html>") })
        assertTrue("could not be reached" in failure { throw IOException("timeout") })
        assertTrue("sent no answer" in failure { HttpResponse(200, """{"choices":[]}""") })
        assertFalse("sk-test-123" in failure { HttpResponse(401, "{}") })
    }

    @Test fun `two readings of one photo are shown as a range, and a wide one is called uncertain`() {
        fun reading(carbs: Double, fat: Double?, foods: Int) = FoodEstimate(List(foods) { FoodItem("food $it", 100.0) }, 400.0 + carbs, carbs, fat, null, null, "note $foods")
        val apart = FoodReadings(listOf(reading(48.0, 20.0, 2), reading(83.0, 46.0, 4)))
        assertEquals(FoodRange(48.0, 83.0), apart.carbs)
        assertEquals("48 to 83", apart.carbs!!.words())
        assertEquals(65.5, apart.carbs!!.middle)
        assertTrue(apart.uncertain)
        assertEquals("note 4", apart.fullest!!.note)
        assertNull(apart.protein)
        val close = FoodReadings(listOf(reading(77.0, 46.0, 3), reading(79.0, null, 3)))
        assertFalse(close.uncertain)
        assertEquals(FoodRange(46.0, 46.0), close.fat)
        assertEquals("46", close.fat!!.words())
        assertFalse(FoodReadings(listOf(reading(4.0, null, 1), reading(8.0, null, 1))).uncertain, "a few grams apart is not worth a warning")
        assertFalse(FoodReadings(listOf(FoodEstimate(emptyList(), null, null, null, null, null, "no food seen"))).sawFood)
    }

    @Test fun `a key is tested with a few words and no photo`() {
        val fake = Fake { said("OK") }
        assertNull(FoodEstimator(service, fake).check())
        assertFalse("image" in fake.seen.single().body!!)
        assertTrue("refused the key" in FoodEstimator(service, Fake { HttpResponse(401, "{}") }).check()!!)
        assertTrue("does not know the model" in FoodEstimator(service, Fake { HttpResponse(404, "{}") }).check()!!)
        assertTrue("first" in FoodEstimator(FoodService(), fake).check()!!)
    }

    @Test fun `nothing is sent without a key, or without a photo`() {
        val fake = Fake { said("{}") }
        assertTrue("key" in assertFailsWith<FoodEstimateFailure> { FoodEstimator(FoodService(), fake).estimate(jpeg) }.message!!)
        assertTrue("no photo" in assertFailsWith<FoodEstimateFailure> { FoodEstimator(service, fake).estimate(ByteArray(0)) }.message!!)
        assertTrue(fake.seen.isEmpty())
    }
}
