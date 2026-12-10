package io.github.antonkulaga.glucowatch.phone

import android.content.Context
import glucowatch.core.anymodel.AnyModel

/**
 * The models a person added to the "Any model" screen, and the keys of the services they run at. Both stay
 * in the app's private storage. A key is kept per service host, not per model, so one key serves every model
 * at that service; for the host the food estimates use, the key set there is used when none is set here.
 */
class AnyModelStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("anymodels", Context.MODE_PRIVATE)

    fun all(): List<AnyModel> = AnyModel.listFromJson(prefs.getString("models", "[]")!!)

    fun save(model: AnyModel) {
        val rest = all().filter { it.id != model.id }
        prefs.edit().putString("models", AnyModel.listToJson(rest + model)).apply()
    }

    fun remove(id: String) = prefs.edit().putString("models", AnyModel.listToJson(all().filter { it.id != id })).apply()

    fun key(host: String): String {
        prefs.getString("key.$host", "")!!.takeIf { it.isNotBlank() }?.let { return it }
        val food = PhoneSettingsStore(app).load().foodService
        return if (food.host == host) food.key else ""
    }

    fun setKey(host: String, key: String) = prefs.edit().putString("key.$host", key.trim()).apply()

    /** Whether the person agreed to send what they give a model to this host. Asked once per host. */
    fun agreed(host: String) = host in prefs.getStringSet("agreed", emptySet())!!
    fun agree(host: String) = prefs.edit().putStringSet("agreed", prefs.getStringSet("agreed", emptySet())!! + host).apply()

    fun newId() = "m" + System.currentTimeMillis().toString(36)
}
