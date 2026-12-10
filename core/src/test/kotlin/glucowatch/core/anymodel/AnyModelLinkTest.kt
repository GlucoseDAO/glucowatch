package glucowatch.core.anymodel

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AnyModelLinkTest {
    @Test fun `an https link to an anymodel json on any host is a model source`() {
        val link = assertNotNull(AnyModelLink.parse(" https://models.example.org/food/v2/anymodel.json "))
        assertEquals(URI("https://models.example.org/food/v2/food_small.onnx"), AnyModelLink.fileUrl(link, "food_small.onnx"))
        assertEquals(URI("https://models.example.org/food/v2/my%20model.onnx"), AnyModelLink.fileUrl(link, "my model.onnx"))
    }

    @Test fun `anything else is not a link source`() {
        listOf(
            "owner/name", "http://models.example.org/anymodel.json", "https://models.example.org/model.onnx",
            "https://user:pw@models.example.org/anymodel.json", "https://models.example.org/anymodel.json?x=1",
            "https://models.example.org/a/../anymodel.json", "ftp://models.example.org/anymodel.json", "",
        ).forEach { assertNull(AnyModelLink.parse(it), it) }
    }

    @Test fun `a manifest may not name a file outside its folder`() {
        val link = AnyModelLink.parse("https://models.example.org/food/anymodel.json")!!
        listOf("../secret.onnx", "sub/model.onnx", "a\\b.onnx", "").forEach { assertFailsWith<IllegalArgumentException>(it) { AnyModelLink.fileUrl(link, it) } }
    }

    @Test fun `the form takes a hub id or a link, and says both when it gets neither`() {
        val base = AnyModel("m1", "Food", inputs = setOf(AnyInput.PHOTO), place = AnyPlace.PHONE)
        assertNull(base.copy(hub = "GlucoseDao/food-photo-nutrition-dinov2-small").problem())
        assertNull(base.copy(hub = "https://models.example.org/food/anymodel.json").problem())
        assertEquals("Give the Hugging Face repository as owner/name, or an https:// link to the model's anymodel.json",
            base.copy(hub = "https://models.example.org/food/model.onnx").problem())
    }
}
